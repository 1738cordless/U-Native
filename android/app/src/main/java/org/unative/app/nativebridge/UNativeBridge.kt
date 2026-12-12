package org.unative.app.nativebridge

import android.graphics.Bitmap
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
    external fun nativeLoadWuaIconRgba(path: String, outDims: IntArray): ByteArray?
    external fun nativeBuildGame(path: String): String
    external fun nativeStartWithSurface(
        surface: Surface?,
        width: Int,
        height: Int,
        resScale: Float,
        vsync: Boolean,
        screenMode: Int,
        customDriverPath: String
    ): Boolean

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

    fun inspectWua(path: String): WuaGameEntry? {
        val json = JSONObject(nativeInspectWua(path))
        if (!json.optBoolean("ok", false)) return null

        val dims = IntArray(2)
        val rgba = nativeLoadWuaIconRgba(path, dims)
        val iconBitmap = if (rgba != null && dims[0] > 0 && dims[1] > 0) {
            Bitmap.createBitmap(dims[0], dims[1], Bitmap.Config.ARGB_8888).apply {
                copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
            }
        } else null

        return WuaGameEntry(
            filePath = path,
            titleId = json.optString("titleId", "UNKNOWN"),
            titleName = json.optString("titleName", "Unknown Wii U Title"),
            shortName = json.optString("shortName", "Wii U Game"),
            publisher = json.optString("publisher", ""),
            productCode = json.optString("productCode", ""),
            version = json.optInt("version", 0),
            hasUpdate = json.optBoolean("hasUpdate", false),
            hasDlc = json.optBoolean("hasDlc", false),
            mainRpx = json.optString("mainRpx", ""),
            icon = iconBitmap
        )
    }

    fun buildGame(path: String): BuildResultInfo {
        val json = JSONObject(nativeBuildGame(path))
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
}
