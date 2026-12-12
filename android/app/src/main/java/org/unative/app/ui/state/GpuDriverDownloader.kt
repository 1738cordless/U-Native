package org.unative.app.ui.state

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.unative.app.gpu.GpuDriverManager
import org.unative.app.gpu.InstalledGpuDriver
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class DriverRepoSource(
    val id: String,
    val label: String,
    val subtitle: String,
    val owner: String,
    val repo: String
)

data class RemoteDriverRelease(
    val releaseName: String,
    val tagName: String,
    val publishedDate: String,
    val assetName: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

/**
 * Clean-room in-app GPU driver catalog & downloader for open-source Adreno / Mesa Turnip
 * GitHub release packages (.zip). Downloads directly to cache and installs via GpuDriverManager.
 */
object GpuDriverDownloader {

    val defaultSources = listOf(
        DriverRepoSource(
            id = "k11mch1",
            label = "Mesa Turnip (K11MCH1)",
            subtitle = "AdrenoToolsDrivers",
            owner = "K11MCH1",
            repo = "AdrenoToolsDrivers"
        ),
        DriverRepoSource(
            id = "mrpurple",
            label = "Purple Turnip",
            subtitle = "MrPurple666/purple-turnip",
            owner = "MrPurple666",
            repo = "purple-turnip"
        ),
        DriverRepoSource(
            id = "weabchan",
            label = "Turnip CI",
            subtitle = "Weab-chan/freedreno_turnip-CI",
            owner = "Weab-chan",
            repo = "freedreno_turnip-CI"
        )
    )

    suspend fun fetchReleases(source: DriverRepoSource): Result<List<RemoteDriverRelease>> =
        withContext(Dispatchers.IO) {
            try {
                val apiUrl = "https://api.github.com/repos/${source.owner}/${source.repo}/releases?per_page=15"
                val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12_000
                    readTimeout = 15_000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "UNative-Android")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.readText()?.take(180).orEmpty()
                    conn.disconnect()
                    return@withContext Result.failure(
                        IOException("GitHub returned HTTP $code${if (err.isNotBlank()) ": $err" else ""}")
                    )
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val arr = JSONArray(body)
                val out = mutableListOf<RemoteDriverRelease>()
                for (i in 0 until arr.length()) {
                    val rel = arr.optJSONObject(i) ?: continue
                    val relName = rel.optString("name", "").ifBlank { rel.optString("tag_name", "Release") }
                    val tag = rel.optString("tag_name", "")
                    val published = rel.optString("published_at", "").take(10)
                    val assets = rel.optJSONArray("assets") ?: continue
                    for (j in 0 until assets.length()) {
                        val asset = assets.optJSONObject(j) ?: continue
                        val assetName = asset.optString("name", "")
                        if (!assetName.endsWith(".zip", ignoreCase = true)) continue
                        val dlUrl = asset.optString("browser_download_url", "")
                        if (dlUrl.isBlank()) continue
                        out.add(
                            RemoteDriverRelease(
                                releaseName = relName,
                                tagName = tag,
                                publishedDate = published,
                                assetName = assetName,
                                downloadUrl = dlUrl,
                                sizeBytes = asset.optLong("size", 0L)
                            )
                        )
                    }
                }
                Result.success(out)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun downloadAndInstall(
        context: Context,
        release: RemoteDriverRelease,
        onProgress: (Float) -> Unit
    ): Result<InstalledGpuDriver> = withContext(Dispatchers.IO) {
        val dlDir = File(context.cacheDir, "driver_downloads").apply { mkdirs() }
        val tmpZip = File(dlDir, "dl_${System.currentTimeMillis()}.zip")
        try {
            val conn = (URL(release.downloadUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "UNative-Android")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return@withContext Result.failure(IOException("Download failed (HTTP $code)"))
            }
            val expectedBytes = conn.contentLengthLong.takeIf { it > 0L } ?: release.sizeBytes
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(tmpZip).use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        if (expectedBytes > 0L) {
                            onProgress((downloaded.toFloat() / expectedBytes.toFloat()).coerceIn(0f, 0.96f))
                        }
                    }
                }
            }
            conn.disconnect()
            onProgress(0.98f)
            val res = GpuDriverManager.installDriverZip(
                context = context,
                resolver = context.contentResolver,
                uri = Uri.fromFile(tmpZip),
                fallbackName = release.assetName
            )
            onProgress(1f)
            res
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            tmpZip.delete()
        }
    }
}
