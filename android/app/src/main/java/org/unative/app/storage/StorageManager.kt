package org.unative.app.storage

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import java.io.File

data class StorageVolumeOption(
    val id: String,
    val label: String,
    val rootPath: String,
    val isRemovableSdCard: Boolean,
    val freeBytes: Long
)

data class DiscoveredWuaFile(
    val uri: Uri,
    val displayName: String
)

// Storage & Directory manager focused on keeping internal storage usage minimal.
// Supports:
//  1. Switching app data/build-cache/saves root between Internal Storage & Removable SD Card
//     via Android's zero-permission getExternalFilesDirs() (native POSIX speed on SD cards!).
//  2. Scanning multiple user-picked .wua Game Folders (Internal or SD Card) via SAF DocumentTree.
object StorageManager {

    fun availableDataVolumes(context: Context): List<StorageVolumeOption> {
        val dirs = context.getExternalFilesDirs(null)?.filterNotNull().orEmpty()
        val out = mutableListOf<StorageVolumeOption>()
        dirs.forEachIndexed { idx, dir ->
            val removable = try {
                Environment.isExternalStorageRemovable(dir)
            } catch (_: Exception) {
                idx > 0
            }
            val label = if (removable) {
                "SD Card (Recommended for Low Internal Usage)"
            } else {
                "Internal Storage"
            }
            out.add(
                StorageVolumeOption(
                    id = if (removable) "sdcard_$idx" else "internal",
                    label = label,
                    rootPath = dir.absolutePath,
                    isRemovableSdCard = removable,
                    freeBytes = dir.usableSpace
                )
            )
        }
        if (out.isEmpty()) {
            val fallback = context.filesDir
            out.add(
                StorageVolumeOption(
                    id = "internal",
                    label = "Internal App Storage",
                    rootPath = fallback.absolutePath,
                    isRemovableSdCard = false,
                    freeBytes = fallback.usableSpace
                )
            )
        }
        return out
    }

    fun activeDataRoot(context: Context, selectedVolumeId: String): File {
        val vols = availableDataVolumes(context)
        val chosen = vols.firstOrNull { it.id == selectedVolumeId }
            ?: vols.firstOrNull { it.isRemovableSdCard } // Prefer SD Card automatically if present!
            ?: vols.first()
        return File(chosen.rootPath).apply { mkdirs() }
    }

    fun savesDir(context: Context, selectedVolumeId: String): File =
        File(activeDataRoot(context, selectedVolumeId), "saves").apply { mkdirs() }

    fun cacheDir(context: Context, selectedVolumeId: String): File =
        File(activeDataRoot(context, selectedVolumeId), "aot_cache").apply { mkdirs() }

    fun shaderCacheDir(context: Context, selectedVolumeId: String): File =
        File(activeDataRoot(context, selectedVolumeId), "shader_cache").apply { mkdirs() }

    fun directorySizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun clearCaches(context: Context, selectedVolumeId: String): Long {
        val aot = cacheDir(context, selectedVolumeId)
        val shaders = shaderCacheDir(context, selectedVolumeId)
        val freed = directorySizeBytes(aot) + directorySizeBytes(shaders)
        aot.deleteRecursively()
        shaders.deleteRecursively()
        aot.mkdirs()
        shaders.mkdirs()
        return freed
    }

    fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) "${"%.2f".format(mb / 1024.0)} GB" else "${"%.1f".format(mb)} MB"
    }

    // Recursively discovers all .wua files inside a SAF DocumentTree folder (up to depth 4)
    fun scanWuaFolder(context: Context, treeUri: Uri, maxDepth: Int = 4): List<DiscoveredWuaFile> {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return emptyList()
        val found = mutableListOf<DiscoveredWuaFile>()
        walkTree(root, 0, maxDepth, found)
        return found
    }

    private fun walkTree(node: DocumentFile, depth: Int, maxDepth: Int, out: MutableList<DiscoveredWuaFile>) {
        if (depth > maxDepth) return
        val children = node.listFiles()
        for (child in children) {
            if (child.isDirectory) {
                walkTree(child, depth + 1, maxDepth, out)
            } else if (child.isFile) {
                val name = child.name ?: continue
                if (name.endsWith(".wua", ignoreCase = true)) {
                    out.add(DiscoveredWuaFile(child.uri, name))
                }
            }
        }
    }
}
