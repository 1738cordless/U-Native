package org.unative.app.nativebridge

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.view.Surface
import org.json.JSONObject
import org.unative.app.model.BuildResultInfo
import org.unative.app.model.WuaGameEntry
import java.nio.ByteBuffer

object UNativeBridge {
    init {
        System.loadLibrary("unative_jni")
    }

    external fun nativeInspectWua(path: String): String
    external fun nativeInspectWuaFd(fd: Int, displayName: String): String
    external fun nativeLoadWuaIconRgba(path: String, outDims: IntArray): ByteArray?
    external fun nativeLoadWuaIconRgbaFd(fd: Int, displayName: String, outDims: IntArray): ByteArray?
    external fun nativeBuildGame(path: String): String
    external fun nativeBuildGameFd(fd: Int, displayName: String): String
    external fun nativeBuildWuaToDirFd(fd: Int, displayName: String, outDir: String): String
    external fun nativeLoadBuiltDir(dirPath: String): String
    external fun nativeInspectBuiltDir(dirPath: String): String
    external fun nativeLoadBuiltDirIconRgba(dirPath: String, outDims: IntArray): ByteArray?
    external fun nativeGetBuildProgressJson(): String
    external fun nativeStartWithSurface(
        surface: Surface?,
        width: Int,
        height: Int,
        resScale: Float,
        vsync: Boolean,
        screenMode: Int,
        customDriverDir: String,
        customDriverLib: String,
        hookLibDir: String,
        cacheDir: String,
        patchBcn: Boolean,
        frameGenMode: Int,
        frameGenTargetFps: Int,
        fpsCap: Int,
        asyncShaders: Boolean
    ): Boolean

    external fun nativeSetSaveDir(saveDir: String)
    external fun nativeRequestStop()
    external fun nativeStopGame()

    external fun nativeUpdateInput(
        buttons: Int,
        lx: Float,
        ly: Float,
        rx: Float,
        ry: Float,
        touchActive: Boolean,
        touchX: Int,
        touchY: Int,
        gx: Float,
        gy: Float,
        gz: Float
    )

    external fun nativeGetDiagnosticsReport(): String
    external fun nativeGetRuntimeStatusJson(): String

    data class RuntimeStatus(
        val running: Boolean = false,
        val halted: Boolean = false,
        val status: String = "Initializing...",
        val instructions: Long = 0L,
        val hleCalls: Long = 0L,
        val gx2Frames: Long = 0L,
        val gx2Draws: Long = 0L,
        val shaders: Long = 0L,
        val fsReads: Long = 0L,
        val fps: Float = 0f,
        val generatedFrames: Long = 0L,
        val gpu: String = "",
        val lastReport: String = ""
    )

    fun getRuntimeStatus(): RuntimeStatus {
        return try {
            val js = JSONObject(nativeGetRuntimeStatusJson())
            RuntimeStatus(
                running = js.optBoolean("running", false),
                halted = js.optBoolean("halted", false),
                status = js.optString("status", ""),
                instructions = js.optLong("instructions", 0L),
                hleCalls = js.optLong("hleCalls", 0L),
                gx2Frames = js.optLong("gx2Frames", 0L),
                gx2Draws = js.optLong("gx2Draws", 0L),
                shaders = js.optLong("shaders", 0L),
                fsReads = js.optLong("fsReads", 0L),
                fps = js.optDouble("fps", 0.0).toFloat(),
                generatedFrames = js.optLong("generatedFrames", 0L),
                gpu = js.optString("gpu", ""),
                lastReport = js.optString("lastReport", "")
            )
        } catch (_: Exception) {
            RuntimeStatus()
        }
    }

    // Zero-copy inspection directly from an Android SAF content:// URI (even on microSD!)
    fun inspectWuaUri(resolver: ContentResolver, uri: Uri, displayName: String): WuaGameEntry? {
        val jsonStr = resolver.openFileDescriptor(uri, "r")?.use { pfd ->
            nativeInspectWuaFd(pfd.detachFd(), displayName)
        } ?: return null

        val json = JSONObject(jsonStr)
        if (!json.optBoolean("ok", false)) return null

        val dims = IntArray(2)
        val rgba = resolver.openFileDescriptor(uri, "r")?.use { pfd ->
            nativeLoadWuaIconRgbaFd(pfd.detachFd(), displayName, dims)
        }
        val iconBitmap = if (rgba != null && dims[0] > 0 && dims[1] > 0) {
            Bitmap.createBitmap(dims[0], dims[1], Bitmap.Config.ARGB_8888).apply {
                copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
            }
        } else null

        return WuaGameEntry(
            filePath = uri.toString(),
            titleId = json.optString("titleId", "UNKNOWN"),
            titleName = json.optString("titleName", displayName),
            shortName = json.optString("shortName", displayName),
            publisher = json.optString("publisher", ""),
            productCode = json.optString("productCode", ""),
            version = json.optInt("version", 0),
            hasUpdate = json.optBoolean("hasUpdate", false),
            hasDlc = json.optBoolean("hasDlc", false),
            mainRpx = json.optString("mainRpx", ""),
            icon = iconBitmap
        )
    }

    data class BuildProgressSnapshot(
        val stageIndex: Int = 0,
        val progress: Float = 0f,
        val filesDone: Long = 0L,
        val filesTotal: Long = 0L,
        val bytesDone: Long = 0L,
        val bytesTotal: Long = 0L,
        val detail: String = ""
    )

    fun getBuildProgress(): BuildProgressSnapshot {
        return try {
            val js = JSONObject(nativeGetBuildProgressJson())
            BuildProgressSnapshot(
                stageIndex = js.optInt("stageIndex", 0),
                progress = js.optDouble("progress", 0.0).toFloat(),
                filesDone = js.optLong("filesDone", 0L),
                filesTotal = js.optLong("filesTotal", 0L),
                bytesDone = js.optLong("bytesDone", 0L),
                bytesTotal = js.optLong("bytesTotal", 0L),
                detail = js.optString("detail", "")
            )
        } catch (_: Exception) {
            BuildProgressSnapshot()
        }
    }

    private fun parseBuildResultJson(jsonStr: String): BuildResultInfo {
        val json = JSONObject(jsonStr)
        return if (json.optBoolean("ok", false)) {
            BuildResultInfo(
                success = true,
                titleName = json.optString("titleName"),
                titleId = json.optString("titleId"),
                functions = json.optInt("functions"),
                instructions = json.optInt("instructions"),
                decodedInstructions = json.optInt("decodedInstructions"),
                nativeArm64Blocks = json.optInt("nativeArm64Blocks"),
                imports = json.optInt("imports"),
                compileTimeMs = json.optDouble("compileMs"),
                errorMessage = null
            )
        } else {
            BuildResultInfo(
                success = false,
                errorMessage = json.optString("error", "Unknown build error")
            )
        }
    }

    // Standalone build: unpacks overlaid Base+Update+DLC from .wua URI into outDir and builds it.
    fun buildWuaToDirectoryUri(
        resolver: ContentResolver,
        uri: Uri,
        displayName: String,
        outDir: String
    ): BuildResultInfo {
        val jsonStr = resolver.openFileDescriptor(uri, "r")?.use { pfd ->
            nativeBuildWuaToDirFd(pfd.detachFd(), displayName, outDir)
        } ?: return BuildResultInfo(
            success = false,
            errorMessage = "Could not open file descriptor for $displayName (check storage permissions)"
        )
        return parseBuildResultJson(jsonStr)
    }

    // Fast standalone load directly from an unpacked build directory (works even if original .wua was deleted!).
    fun loadBuiltDirectory(dirPath: String): BuildResultInfo {
        return parseBuildResultJson(nativeLoadBuiltDir(dirPath))
    }

    // Inspects a standalone built game directory so built games remain in the Library without the original .wua.
    fun inspectBuiltDirectory(dirPath: String): WuaGameEntry? {
        val jsonStr = nativeInspectBuiltDir(dirPath)
        val json = JSONObject(jsonStr)
        if (!json.optBoolean("ok", false)) return null

        val dims = IntArray(2)
        val rgba = nativeLoadBuiltDirIconRgba(dirPath, dims)
        val iconBitmap = if (rgba != null && dims[0] > 0 && dims[1] > 0) {
            Bitmap.createBitmap(dims[0], dims[1], Bitmap.Config.ARGB_8888).apply {
                copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
            }
        } else null

        return WuaGameEntry(
            filePath = dirPath,
            titleId = json.optString("titleId", "UNKNOWN"),
            titleName = json.optString("titleName", dirPath.substringAfterLast('/')),
            shortName = json.optString("shortName", dirPath.substringAfterLast('/')),
            publisher = json.optString("publisher", ""),
            productCode = json.optString("productCode", ""),
            version = json.optInt("version", 0),
            hasUpdate = json.optBoolean("hasUpdate", false),
            hasDlc = json.optBoolean("hasDlc", false),
            mainRpx = json.optString("mainRpx", ""),
            icon = iconBitmap,
            isBuilt = true
        )
    }

    // Zero-copy AOT build directly from an Android SAF content:// URI
    fun buildGameUri(resolver: ContentResolver, uri: Uri, displayName: String): BuildResultInfo {
        val jsonStr = resolver.openFileDescriptor(uri, "r")?.use { pfd ->
            nativeBuildGameFd(pfd.detachFd(), displayName)
        } ?: return BuildResultInfo(
            success = false,
            errorMessage = "Could not open file descriptor for $displayName (check storage permissions)"
        )
        return parseBuildResultJson(jsonStr)
    }
}
