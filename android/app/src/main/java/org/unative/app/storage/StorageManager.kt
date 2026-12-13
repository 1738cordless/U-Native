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
//  1. Switching Builds and Saves directories together (same parent folder) or independently
//     between Internal Storage, Removable SD Card, or user-chosen SAF folders (OpenDocumentTree).
//  2. Human-readable game-named folders (e.g. "Affordable Space Adventures/") inside both Builds
//     and Saves so users immediately recognize every folder with zero cryptic hex IDs, while staying
//     backward-compatible with legacy Title ID build directories.
//  3. Scanning multiple user-picked .wua Game Folders (Internal or SD Card) via SAF DocumentTree.
object StorageManager {

    /**
     * Converts a game title into a clean, filesystem-safe folder name (FAT32/exFAT/ext4 safe).
     * Falls back to titleId only when titleName is blank.
     */
    fun sanitizeGameFolderName(titleName: String?, fallbackTitleId: String = ""): String {
        val raw = titleName?.trim().orEmpty()
        if (raw.isBlank()) {
            return fallbackTitleId.trim().ifBlank { "Unknown_Game" }
        }
        val cleaned = raw
            .replace(Regex("[<>:\"/\\\\|?*\\p{Cntrl}]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.', ' ')
            .take(80)
            .trimEnd('.', ' ')
        return cleaned.ifBlank { fallbackTitleId.trim().ifBlank { "Unknown_Game" } }
    }

    /**
     * Formats an Android SAF DocumentTree URI into a concise human-readable display path.
     */
    fun formatTreeUriDisplay(treeUri: String?): String {
        if (treeUri.isNullOrBlank()) return ""
        val decoded = Uri.decode(treeUri)
        val afterTree = decoded.substringAfter("/tree/", decoded)
        return when {
            afterTree.startsWith("primary:") -> {
                val rel = afterTree.removePrefix("primary:").trimStart('/')
                if (rel.isBlank()) "Internal Storage" else "Internal / $rel"
            }
            afterTree.contains(':') -> {
                val vol = afterTree.substringBefore(':')
                val rel = afterTree.substringAfter(':').trimStart('/')
                if (rel.isBlank()) "SD Card ($vol)" else "SD Card / $rel"
            }
            else -> afterTree
        }
    }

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
                "SD Card (Recommended)"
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
            ?: vols.firstOrNull { it.isRemovableSdCard } // Prefer SD Card automatically if present
            ?: vols.first()
        return File(chosen.rootPath).apply { mkdirs() }
    }

    fun savesDir(context: Context, selectedVolumeId: String): File =
        File(activeDataRoot(context, selectedVolumeId), "saves").apply { mkdirs() }

    fun buildsRootDir(context: Context, selectedVolumeId: String): File =
        File(activeDataRoot(context, selectedVolumeId), "builds").apply { mkdirs() }

    /**
     * Returns the native per-game build directory, named after the readable game title.
     * Falls back to legacy Title ID directory if a pre-existing legacy build manifest is present.
     */
    fun gameBuildDir(
        context: Context,
        selectedVolumeId: String,
        titleId: String,
        titleName: String = ""
    ): File {
        val root = buildsRootDir(context, selectedVolumeId)
        val folderName = sanitizeGameFolderName(titleName, titleId)
        val namedDir = File(root, folderName)
        if (File(namedDir, "build_manifest.json").isFile) {
            return namedDir.apply { mkdirs() }
        }
        if (titleId.isNotBlank() && folderName != titleId) {
            val legacyDir = File(root, titleId)
            if (File(legacyDir, "build_manifest.json").isFile) {
                return legacyDir
            }
        }
        return namedDir.apply { mkdirs() }
    }

    // Backward-compatible 3-arg overload
    fun gameBuildDir(context: Context, selectedVolumeId: String, titleId: String): File =
        gameBuildDir(context, selectedVolumeId, titleId, "")

    /**
     * Returns the native per-game saves directory, named after the readable game title.
     */
    fun gameSaveDir(
        context: Context,
        savesVolumeId: String,
        titleId: String,
        titleName: String = ""
    ): File {
        val folderName = sanitizeGameFolderName(titleName, titleId)
        return File(savesDir(context, savesVolumeId), folderName).apply { mkdirs() }
    }

    fun isGameBuilt(
        context: Context,
        selectedVolumeId: String,
        titleId: String,
        titleName: String = "",
        customBuildsTreeUri: String = "",
        sameBuildsAndSaves: Boolean = true
    ): Boolean {
        val root = buildsRootDir(context, selectedVolumeId)
        val folderName = sanitizeGameFolderName(titleName, titleId)
        if (folderName.isNotBlank() && File(File(root, folderName), "build_manifest.json").isFile) {
            return true
        }
        if (titleId.isNotBlank() && File(File(root, titleId), "build_manifest.json").isFile) {
            return true
        }
        if (customBuildsTreeUri.isNotBlank()) {
            try {
                val baseTree = DocumentFile.fromTreeUri(context, Uri.parse(customBuildsTreeUri))
                val container = if (sameBuildsAndSaves) baseTree?.findFile("Builds") ?: baseTree else baseTree
                val gameDoc = container?.findFile(folderName)
                if (gameDoc != null && gameDoc.findFile("build_manifest.json") != null) {
                    return true
                }
            } catch (_: Exception) {
            }
        }
        return false
    }

    // Backward-compatible 3-arg overload
    fun isGameBuilt(context: Context, selectedVolumeId: String, titleId: String): Boolean =
        isGameBuilt(context, selectedVolumeId, titleId, "", "", true)

    /**
     * Saves the compiled build pack and initializes the game-named saves folder.
     * - Native POSIX storage: `<BuildsVolume>/builds/<Game Name>/` and `<SavesVolume>/saves/<Game Name>/`
     * - If custom user-picked SAF folders are configured:
     *   - Same folder mode: `<ChosenFolder>/Builds/<Game Name>/` and `<ChosenFolder>/Saves/<Game Name>/`
     *   - Separate folder mode: `<ChosenBuildsFolder>/<Game Name>/` and `<ChosenSavesFolder>/<Game Name>/`
     */
    fun saveBuildPack(
        context: Context,
        buildsVolumeId: String,
        savesVolumeId: String,
        titleId: String,
        titleName: String,
        manifestJson: String,
        diagnosticsReport: String,
        customBuildsTreeUri: String = "",
        customSavesTreeUri: String = "",
        sameBuildsAndSaves: Boolean = true
    ): File {
        val folderName = sanitizeGameFolderName(titleName, titleId)
        val buildRoot = buildsRootDir(context, buildsVolumeId)
        val dir = File(buildRoot, folderName).apply { mkdirs() }
        File(dir, "build_manifest.json").writeText(manifestJson)
        File(dir, "diagnostics.txt").writeText(diagnosticsReport)
        File(dir, "shaders").mkdirs()

        // Ensure the game-named Saves directory exists as well
        gameSaveDir(context, savesVolumeId, titleId, titleName)

        // Mirror human-readable <Game Name>/ folder into user-picked Builds folder (SAF)
        if (customBuildsTreeUri.isNotBlank()) {
            try {
                val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(customBuildsTreeUri))
                if (rootDoc != null && rootDoc.canWrite()) {
                    val parentDoc = if (sameBuildsAndSaves) {
                        findOrCreateSubdir(rootDoc, "Builds") ?: rootDoc
                    } else {
                        rootDoc
                    }
                    val gameDoc = findOrCreateSubdir(parentDoc, folderName)
                    if (gameDoc != null) {
                        writeDocumentText(context, gameDoc, "build_manifest.json", "application/json", manifestJson)
                        writeDocumentText(context, gameDoc, "diagnostics.txt", "text/plain", diagnosticsReport)
                        findOrCreateSubdir(gameDoc, "shaders")
                    }
                }
            } catch (_: Exception) {
            }
        }

        // Create human-readable <Game Name>/ folder inside user-picked Saves folder (SAF)
        val effectiveSavesUri = if (sameBuildsAndSaves) customBuildsTreeUri else customSavesTreeUri
        if (effectiveSavesUri.isNotBlank()) {
            try {
                val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(effectiveSavesUri))
                if (rootDoc != null && rootDoc.canWrite()) {
                    val parentDoc = if (sameBuildsAndSaves) {
                        findOrCreateSubdir(rootDoc, "Saves") ?: rootDoc
                    } else {
                        rootDoc
                    }
                    findOrCreateSubdir(parentDoc, folderName)
                }
            } catch (_: Exception) {
            }
        }

        return dir
    }

    // Backward-compatible 5-arg overload
    fun saveBuildPack(
        context: Context,
        selectedVolumeId: String,
        titleId: String,
        manifestJson: String,
        diagnosticsReport: String
    ): File = saveBuildPack(
        context = context,
        buildsVolumeId = selectedVolumeId,
        savesVolumeId = selectedVolumeId,
        titleId = titleId,
        titleName = titleId,
        manifestJson = manifestJson,
        diagnosticsReport = diagnosticsReport
    )

    private fun findOrCreateSubdir(parent: DocumentFile, name: String): DocumentFile? {
        parent.findFile(name)?.let { existing ->
            if (existing.isDirectory) return existing
        }
        return parent.createDirectory(name)
    }

    private fun writeDocumentText(
        context: Context,
        dir: DocumentFile,
        fileName: String,
        mimeType: String,
        text: String
    ) {
        val existing = dir.findFile(fileName)
        val target = existing ?: dir.createFile(mimeType, fileName) ?: return
        context.contentResolver.openOutputStream(target.uri, "wt")?.use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
        }
    }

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
