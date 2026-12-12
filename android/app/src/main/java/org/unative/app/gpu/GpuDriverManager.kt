package org.unative.app.gpu

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

data class InstalledGpuDriver(
    val folderName: String,
    val dirPath: String,
    val libraryName: String,
    val displayName: String,
    val version: String,
    val vendor: String,
    val description: String
) {
    val label: String
        get() = if (version.isNotBlank()) "$displayName ($version)" else displayName
}

// Clean-room Turnip / Adreno .zip GPU driver manager (compatible with standard meta.json driver zips
// used across Android Vulkan apps & libadrenotools). Unpacks safely into private executable app storage.
object GpuDriverManager {

    private const val MAX_FILES = 128
    private const val MAX_TOTAL_BYTES = 256L * 1024L * 1024L

    fun driversRoot(context: Context): File =
        File(context.filesDir, "gpu_drivers").apply { mkdirs() }

    fun listInstalledDrivers(context: Context): List<InstalledGpuDriver> {
        val root = driversRoot(context)
        val dirs = root.listFiles { f -> f.isDirectory && !f.name.startsWith(".") } ?: return emptyList()
        return dirs.sortedBy { it.name.lowercase() }.mapNotNull { dir ->
            val metaFile = File(dir, "meta.json")
            if (!metaFile.isFile) return@mapNotNull null
            try {
                val meta = JSONObject(metaFile.readText())
                val libName = meta.optString("libraryName", "")
                if (libName.isBlank() || libName.contains("/") || libName.contains("\\")) return@mapNotNull null
                if (!File(dir, libName).isFile) return@mapNotNull null
                InstalledGpuDriver(
                    folderName = dir.name,
                    dirPath = dir.absolutePath,
                    libraryName = libName,
                    displayName = meta.optString("name", dir.name).ifBlank { dir.name },
                    version = meta.optString("driverVersion", ""),
                    vendor = meta.optString("vendor", ""),
                    description = meta.optString("description", "")
                )
            } catch (_: Exception) {
                null
            }
        }
    }

    fun findDriverByFolder(context: Context, folderName: String): InstalledGpuDriver? {
        if (folderName.isBlank()) return null
        return listInstalledDrivers(context).firstOrNull { it.folderName == folderName }
    }

    fun deleteDriver(context: Context, folderName: String): Boolean {
        val dir = File(driversRoot(context), folderName)
        return dir.exists() && dir.deleteRecursively()
    }

    fun installDriverZip(
        context: Context,
        resolver: ContentResolver,
        uri: Uri,
        fallbackName: String
    ): Result<InstalledGpuDriver> {
        val root = driversRoot(context)
        val tmpDir = File(root, ".installing_${System.currentTimeMillis()}")
        return try {
            if (!tmpDir.mkdirs()) throw IOException("Could not create temporary driver staging directory")

            var fileCount = 0
            var totalBytes = 0L
            resolver.openInputStream(uri)?.use { rawIn ->
                ZipInputStream(rawIn).use { zin ->
                    val buffer = ByteArray(64 * 1024)
                    var entry = zin.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            // Flatten paths to prevent zip-slip traversal
                            val flatName = File(entry.name.replace('\\', '/')).name
                            if (flatName.isNotBlank() && !flatName.startsWith(".")) {
                                if (++fileCount > MAX_FILES) {
                                    throw IOException("Archive contains too many files (> $MAX_FILES); not a valid driver zip")
                                }
                                val outFile = File(tmpDir, flatName)
                                FileOutputStream(outFile).use { fos ->
                                    while (true) {
                                        val read = zin.read(buffer)
                                        if (read <= 0) break
                                        totalBytes += read
                                        if (totalBytes > MAX_TOTAL_BYTES) {
                                            throw IOException("Driver zip exceeds 256 MB unpacked limit")
                                        }
                                        fos.write(buffer, 0, read)
                                    }
                                }
                            }
                        }
                        zin.closeEntry()
                        entry = zin.nextEntry
                    }
                }
            } ?: throw IOException("Unable to open selected driver zip file")

            val metaFile = File(tmpDir, "meta.json")
            if (!metaFile.isFile) {
                throw IOException("Missing meta.json — select a valid Adreno/Turnip driver .zip package")
            }
            val meta = JSONObject(metaFile.readText())
            val libName = meta.optString("libraryName", "")
            if (libName.isBlank() || libName.contains("/") || libName.contains("\\") || !File(tmpDir, libName).isFile) {
                throw IOException("meta.json references missing driver library '$libName'")
            }

            val rawName = meta.optString("name", "").ifBlank { fallbackName.removeSuffix(".zip") }
            val safeFolder = sanitizeFolderName(rawName).ifBlank { "turnip_driver" }
            val targetDir = File(root, safeFolder)
            if (targetDir.exists()) targetDir.deleteRecursively()
            if (!tmpDir.renameTo(targetDir)) {
                tmpDir.copyRecursively(targetDir, overwrite = true)
                tmpDir.deleteRecursively()
            }

            val installed = findDriverByFolder(context, safeFolder)
                ?: throw IOException("Driver installed but failed metadata verification")
            Result.success(installed)
        } catch (e: Exception) {
            tmpDir.deleteRecursively()
            Result.failure(e)
        }
    }

    private fun sanitizeFolderName(input: String): String =
        input.replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trimStart('.', '_')
            .take(64)
}
