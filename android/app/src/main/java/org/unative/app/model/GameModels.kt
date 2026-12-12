package org.unative.app.model

import android.graphics.Bitmap

data class WuaGameEntry(
    val filePath: String,
    val titleId: String,
    val titleName: String,
    val shortName: String,
    val publisher: String,
    val productCode: String,
    val version: Int,
    val hasUpdate: Boolean,
    val hasDlc: Boolean,
    val mainRpx: String,
    val icon: Bitmap? = null,
    val isBuilt: Boolean = false
)

data class BuildResultInfo(
    val success: Boolean,
    val titleName: String = "",
    val titleId: String = "",
    val functions: Int = 0,
    val instructions: Int = 0,
    val decodedInstructions: Int = 0,
    val nativeArm64Blocks: Int = 0,
    val imports: Int = 0,
    val compileTimeMs: Double = 0.0,
    val errorMessage: String? = null
)

enum class ScreenMode(val nativeValue: Int, val label: String, val shortLabel: String) {
    TV_ONLY(0, "TV Only (16:9)", "TV"),
    GAMEPAD_ONLY(1, "GamePad Only (DRC)", "GamePad"),
    PIP(2, "Picture-in-Picture", "PiP"),
    DUAL_SCREEN(3, "Dual-Screen (Secondary Display)", "Dual")
}

enum class AppThemeMode(val id: Int, val label: String) {
    DARK(0, "Dark (Horizon)"),
    LIGHT(1, "Light (Classic)"),
    SYSTEM(2, "Follow System")
}

enum class OverlayVisibilityMode(val id: Int, val label: String, val shortLabel: String) {
    AUTO_HIDE_ON_CONTROLLER(0, "Auto-Hide When Controller Connected", "Auto"),
    ALWAYS_SHOW(1, "Always Show On-Screen Controls", "Show"),
    ALWAYS_HIDE(2, "Completely Hide On-Screen Controls", "Hide")
}

data class UNativeSettings(
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val resolutionScale: Float = 1.0f,
    val vsyncEnabled: Boolean = true,
    val screenMode: ScreenMode = ScreenMode.TV_ONLY,
    val overlayMode: OverlayVisibilityMode = OverlayVisibilityMode.AUTO_HIDE_ON_CONTROLLER,
    val overlayOpacity: Float = 0.65f,
    val overlayScale: Float = 1.0f,
    val hapticFeedback: Boolean = true,
    val swapNintendoFaceButtons: Boolean = true,
    val stickDeadzone: Float = 0.12f,
    val gyroEnabled: Boolean = true,
    val showPerfHud: Boolean = false,
    val selectedDriverFolder: String = "",   // Blank = System Vulkan; else folder under gpu_drivers/
    val patchBcnTextures: Boolean = true,    // libadrenotools BCn hardware texture patch (Adreno 6xx/7xx)
    val dataStorageVolumeId: String = ""     // Auto-prefers SD card if present, switchable Internal <-> SD
)

object VpadButtons {
    const val A = 0x8000
    const val B = 0x4000
    const val X = 0x2000
    const val Y = 0x1000
    const val LEFT = 0x0800
    const val RIGHT = 0x0400
    const val UP = 0x0200
    const val DOWN = 0x0100
    const val ZL = 0x0080
    const val ZR = 0x0040
    const val L = 0x0020
    const val R = 0x0010
    const val PLUS = 0x0008
    const val MINUS = 0x0004
    const val HOME = 0x0002
    const val STICK_R = 0x00020000
    const val STICK_L = 0x00040000
}
