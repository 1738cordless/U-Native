package org.unative.app.ui.state

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.unative.app.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val tagName: String,
    val displayVersion: String,
    val releaseTitle: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkFileName: String,
    val apkSizeBytes: Long
)

data class AppUpdateDownloadState(
    val isDownloading: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedApkPath: String? = null,
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Clean-room GitHub Releases update checker & in-app APK downloader for U Native.
 * Checks https://api.github.com/repos/1738cordless/U-Native/releases for any newer version
 * (including alpha/beta releases), downloads the APK into cacheDir/updates/, and hands off
 * installation to Android's native PackageInstaller via FileProvider.
 */
object AppUpdateChecker {
    private const val RELEASES_API_URL =
        "https://api.github.com/repos/1738cordless/U-Native/releases?per_page=8"
    private const val PREFS_NAME = "unative_update_prefs"
    private const val KEY_DISMISSED_TAG = "dismissed_update_tag"

    fun currentVersionName(): String = BuildConfig.VERSION_NAME

    fun isDismissed(context: Context, tagName: String): Boolean {
        val dismissed = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DISMISSED_TAG, null)
        return dismissed == tagName
    }

    fun markDismissed(context: Context, tagName: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISMISSED_TAG, tagName)
            .apply()
    }

    /**
     * Parses numeric segments from a version string such as "v0.16.0-alpha", "0.15", or "v1.0.2".
     */
    internal fun parseVersionTuple(raw: String): List<Int> {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore(' ')
        if (cleaned.isBlank()) return listOf(0)
        return cleaned.split('.').mapNotNull { seg ->
            seg.filter { it.isDigit() }.toIntOrNull()
        }.ifEmpty { listOf(0) }
    }

    internal fun isRemoteNewer(currentRaw: String, remoteRaw: String): Boolean {
        val cur = parseVersionTuple(currentRaw)
        val rem = parseVersionTuple(remoteRaw)
        val len = maxOf(cur.size, rem.size)
        for (i in 0 until len) {
            val c = cur.getOrElse(i) { 0 }
            val r = rem.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    private fun formatDisplayVersion(tagName: String): String {
        val parts = parseVersionTuple(tagName)
        val major = parts.getOrElse(0) { 0 }
        val minor = parts.getOrElse(1) { 0 }
        val patch = parts.getOrElse(2) { 0 }
        val base = if (patch > 0) "v$major.$minor.$patch" else "v$major.$minor"
        val lower = tagName.lowercase()
        return when {
            lower.contains("alpha") -> "$base Alpha"
            lower.contains("beta") -> "$base Beta"
            else -> base
        }
    }

    suspend fun checkForUpdate(): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(RELEASES_API_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "U-Native/${BuildConfig.VERSION_NAME}")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return@withContext Result.failure(IllegalStateException("GitHub API HTTP $code"))
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONArray(body)
                var bestRelease: AppUpdateInfo? = null
                var bestTag = currentVersionName()

                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    if (obj.optBoolean("draft", false)) continue
                    val tag = obj.optString("tag_name").trim()
                    if (tag.isBlank()) continue
                    if (!isRemoteNewer(bestTag, tag)) continue

                    var apkUrl: String? = null
                    var apkName = "U Native.apk"
                    var apkSize = 0L
                    val assets = obj.optJSONArray("assets")
                    if (assets != null) {
                        for (a in 0 until assets.length()) {
                            val asset = assets.optJSONObject(a) ?: continue
                            val name = asset.optString("name")
                            if (name.endsWith(".apk", ignoreCase = true)) {
                                apkUrl = asset.optString("browser_download_url").takeIf { it.isNotBlank() }
                                apkName = name
                                apkSize = asset.optLong("size", 0L)
                                break
                            }
                        }
                    }

                    bestTag = tag
                    bestRelease = AppUpdateInfo(
                        tagName = tag,
                        displayVersion = formatDisplayVersion(tag),
                        releaseTitle = obj.optString("name").ifBlank { formatDisplayVersion(tag) },
                        releaseNotes = obj.optString("body").trim(),
                        htmlUrl = obj.optString("html_url")
                            .ifBlank { "https://github.com/1738cordless/U-Native/releases/tag/$tag" },
                        apkDownloadUrl = apkUrl,
                        apkFileName = apkName,
                        apkSizeBytes = apkSize
                    )
                }
                Result.success(bestRelease)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun downloadApk(
        context: Context,
        update: AppUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val urlStr = update.apkDownloadUrl
            ?: return@withContext Result.failure(IllegalStateException("No APK attached to this release yet."))
        try {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            // Clean older cached APKs so we don't waste internal storage
            updatesDir.listFiles()?.forEach { old ->
                if (old.isFile && old.name != update.apkFileName) old.delete()
            }
            val safeName = update.apkFileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val destFile = File(updatesDir, safeName)
            val tmpFile = File(updatesDir, "$safeName.part")
            if (tmpFile.exists()) tmpFile.delete()

            // Explicitly follow cross-domain GitHub Releases -> objects.githubusercontent.com redirects
            // (Android's HttpURLConnection can drop/refuse cross-host redirects or strip Content-Length with gzip!)
            var currentUrl = urlStr
            var conn: HttpURLConnection? = null
            var redirects = 0
            while (redirects < 8) {
                val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 45_000
                    setRequestProperty("User-Agent", "U-Native/${BuildConfig.VERSION_NAME}")
                    setRequestProperty("Accept", "*/*")
                    setRequestProperty("Accept-Encoding", "identity")
                }
                val code = c.responseCode
                if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                    code == HttpURLConnection.HTTP_MOVED_TEMP ||
                    code == HttpURLConnection.HTTP_SEE_OTHER ||
                    code == 307 || code == 308
                ) {
                    val loc = c.getHeaderField("Location")
                    c.disconnect()
                    if (loc.isNullOrBlank()) {
                        return@withContext Result.failure(IllegalStateException("Empty redirect during APK download (HTTP $code)"))
                    }
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                    continue
                }
                conn = c
                break
            }
            if (conn == null) {
                return@withContext Result.failure(IllegalStateException("Too many redirects while downloading APK"))
            }

            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return@withContext Result.failure(IllegalStateException("Download failed (HTTP $code)"))
                }
                val total = conn.contentLengthLong.takeIf { it > 0L } ?: update.apkSizeBytes
                var downloaded = 0L
                var lastReportMs = 0L
                onProgress(0L, total)
                conn.inputStream.use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 75L || (total > 0L && downloaded >= total)) {
                                lastReportMs = now
                                onProgress(downloaded, total)
                            }
                        }
                        output.flush()
                    }
                }
                // Verify we actually received a valid ZIP/APK archive (>= 1 MiB, starts with PK\x03\x04)
                val magic = ByteArray(4)
                val magicRead = tmpFile.inputStream().use { it.read(magic) }
                val isValidZip = magicRead == 4 &&
                    magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte() &&
                    magic[2] == 0x03.toByte() && magic[3] == 0x04.toByte()
                if (!isValidZip || tmpFile.length() < 1_000_000L) {
                    tmpFile.delete()
                    return@withContext Result.failure(
                        IllegalStateException("Downloaded file was incomplete or invalid. Tap Retry or Open GitHub.")
                    )
                }
                if (destFile.exists()) destFile.delete()
                if (!tmpFile.renameTo(destFile)) {
                    tmpFile.copyTo(destFile, overwrite = true)
                    tmpFile.delete()
                }
                onProgress(downloaded, total.coerceAtLeast(downloaded))
                Result.success(destFile)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    enum class InstallLaunchResult {
        LAUNCHED,
        NEEDS_PERMISSION,
        FAILED
    }

    /**
     * Launches Android's native PackageInstaller for the downloaded APK.
     * On Android 8+, prompts the user to allow installs from U Native if not yet granted.
     */
    fun launchApkInstaller(context: Context, apkFile: File): InstallLaunchResult {
        return try {
            if (!apkFile.exists() || apkFile.length() < 1_000_000L) {
                return InstallLaunchResult.FAILED
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(permIntent)
                return InstallLaunchResult.NEEDS_PERMISSION
            }
            val apkUri = FileProvider.getUriForFile(
                context,
                "${BuildConfig.APPLICATION_ID}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            context.startActivity(installIntent)
            InstallLaunchResult.LAUNCHED
        } catch (_: Exception) {
            InstallLaunchResult.FAILED
        }
    }

    fun formatSizeMb(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return String.format("%.1f MB", mb)
    }
}
