package org.unative.app.ui.state

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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
import java.security.MessageDigest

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
    val isStagingInstall: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedApkPath: String? = null,
    val signatureMismatch: Boolean = false,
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

    sealed class InstallLaunchResult {
        data object SessionCommitted : InstallLaunchResult()
        data object NeedsPermission : InstallLaunchResult()
        data class SignatureMismatch(val installedKeyShort: String, val apkKeyShort: String, val message: String) : InstallLaunchResult()
        data class Failed(val reason: String) : InstallLaunchResult()
    }

    private fun extractCertSha256Set(pkgInfo: PackageInfo?): Set<String> {
        if (pkgInfo == null) return emptySet()
        val signingInfo = pkgInfo.signingInfo ?: return emptySet()
        val allSigs = buildList {
            signingInfo.apkContentsSigners?.let { addAll(it) }
            signingInfo.signingCertificateHistory?.let { addAll(it) }
        }
        if (allSigs.isEmpty()) return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return allSigs.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    @Suppress("DEPRECATION")
    private fun getInstalledPkgInfo(context: Context): PackageInfo? {
        val pm = context.packageManager
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun getArchivePkgInfo(context: Context, apkFile: File): PackageInfo? {
        val pm = context.packageManager
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        }.getOrNull()
    }

    /**
     * Stages and commits the update APK using Android's official [PackageInstaller.Session] API.
     *
     * Why this fixes "package conflicts with an existing package" during self-update:
     * 1. Streams the entire APK into Android system_server's own staging area BEFORE showing the
     *    update dialog — no dependency on U Native's FileProvider process staying open while Android
     *    stops & replaces the running app.
     * 2. Pre-verifies package ID, versionCode, and SHA-256 signing certificate so any real key
     *    mismatch (e.g. upgrading from a pre-v0.19 local debug key) is caught with a clear message.
     * 3. Abandons any stale PackageInstaller sessions left over from cancelled installs.
     */
    suspend fun stageAndCommitApkInstall(
        context: Context,
        apkFile: File,
        apkDisplayName: String = apkFile.name
    ): InstallLaunchResult = withContext(Dispatchers.IO) {
        if (!apkFile.exists() || apkFile.length() < 1_000_000L) {
            return@withContext InstallLaunchResult.Failed("Downloaded APK is missing or incomplete. Tap Retry Download.")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            withContext(Dispatchers.Main) {
                runCatching { context.startActivity(permIntent) }
            }
            return@withContext InstallLaunchResult.NeedsPermission
        }

        // Pre-flight verification against the currently installed U Native package
        val installedInfo = getInstalledPkgInfo(context)
        val archiveInfo = getArchivePkgInfo(context, apkFile)
        if (archiveInfo == null) {
            return@withContext InstallLaunchResult.Failed(
                "Android could not parse the downloaded APK. Tap Retry Download or Open GitHub."
            )
        }
        if (installedInfo != null) {
            if (archiveInfo.packageName != installedInfo.packageName) {
                return@withContext InstallLaunchResult.Failed(
                    "Package ID mismatch (installed '${installedInfo.packageName}' vs update '${archiveInfo.packageName}')."
                )
            }
            if (archiveInfo.longVersionCode < installedInfo.longVersionCode) {
                return@withContext InstallLaunchResult.Failed(
                    "Update versionCode (${archiveInfo.longVersionCode}) is older than installed (${installedInfo.longVersionCode})."
                )
            }
            val installedCerts = extractCertSha256Set(installedInfo)
            val archiveCerts = extractCertSha256Set(archiveInfo)
            if (installedCerts.isNotEmpty() && archiveCerts.isNotEmpty() &&
                installedCerts.none { it in archiveCerts }
            ) {
                // Save a copy into the public Downloads folder so the user can uninstall once and tap it directly!
                val savedNote = saveApkToPublicDownloads(context, apkFile, apkDisplayName).getOrNull()
                val instShort = installedCerts.first().take(8)
                val apkShort = archiveCerts.first().take(8)
                val tail = if (savedNote != null) " Saved copy to Downloads/$savedNote." else ""
                return@withContext InstallLaunchResult.SignatureMismatch(
                    installedKeyShort = instShort,
                    apkKeyShort = apkShort,
                    message = "Your currently installed U Native uses an older signing key ($instShort vs $apkShort). Uninstall this older build once (your games, builds & saves stay safe), then install the new APK — all future in-app updates will work automatically.$tail"
                )
            }
        }

        val packageInstaller = context.packageManager.packageInstaller

        // Abandon any stale incomplete sessions from prior cancelled attempts
        runCatching {
            packageInstaller.mySessions.forEach { info ->
                runCatching { packageInstaller.abandonSession(info.sessionId) }
            }
        }

        var sessionId = -1
        try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(archiveInfo.packageName ?: context.packageName)
                setSize(apkFile.length())
                setInstallReason(PackageManager.INSTALL_REASON_USER)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    setRequestUpdateOwnership(false)
                }
            }
            sessionId = packageInstaller.createSession(params)
            packageInstaller.openSession(sessionId).use { session ->
                session.openWrite("base.apk", 0L, apkFile.length()).use { out ->
                    apkFile.inputStream().use { inp ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                    }
                    session.fsync(out)
                }
                // Explicit BroadcastReceiver intent required for FLAG_MUTABLE on Android 14/15 (targetSdk 35)
                val callbackIntent = Intent(context, AppUpdateInstallReceiver::class.java).apply {
                    action = AppUpdateInstallReceiver.ACTION_INSTALL_STATUS
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pendingIntent = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)
                session.commit(pendingIntent.intentSender)
            }
            InstallLaunchResult.SessionCommitted
        } catch (e: Exception) {
            if (sessionId >= 0) {
                runCatching { packageInstaller.abandonSession(sessionId) }
            }
            // Fallback to legacy FileProvider ACTION_VIEW if a custom ROM blocks PackageInstaller sessions
            val fallbackOk = withContext(Dispatchers.Main) { launchApkInstallerLegacy(context, apkFile) }
            if (fallbackOk) {
                InstallLaunchResult.SessionCommitted
            } else {
                InstallLaunchResult.Failed(e.message ?: "Could not launch Android PackageInstaller.")
            }
        }
    }

    private fun launchApkInstallerLegacy(context: Context, apkFile: File): Boolean {
        return try {
            val apkUri = FileProvider.getUriForFile(
                context,
                "${BuildConfig.APPLICATION_ID}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun saveApkToPublicDownloads(context: Context, apkFile: File, displayName: String): Result<String> {
        return runCatching {
            val cleanName = displayName.ifBlank { "U Native Update.apk" }.replace(Regex("[/\\\\:*?\"<>|]"), "_")
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
                put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create Downloads entry")
            resolver.openOutputStream(uri)?.use { out ->
                apkFile.inputStream().use { inp -> inp.copyTo(out, 128 * 1024) }
            } ?: error("Could not open Downloads stream")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            cleanName
        }
    }

    fun formatSizeMb(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return String.format("%.1f MB", mb)
    }
}
