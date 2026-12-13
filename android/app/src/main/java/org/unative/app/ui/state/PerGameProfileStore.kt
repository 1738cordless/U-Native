package org.unative.app.ui.state

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import org.json.JSONObject
import org.unative.app.model.OverlayVisibilityMode
import org.unative.app.model.ScreenMode
import org.unative.app.model.UNativeSettings
import kotlin.math.abs

enum class FrameGenMode(
    val id: Int,
    val shortLabel: String,
    val label: String,
    val description: String,
    val targetFps: Int
) {
    OFF(0, "Off", "Off (Native)", "Standard native frame presentation", 0),
    X2(1, "2x", "2x Frame Gen", "Synthesizes an intermediate frame between rendered frames", 60),
    ADAPTIVE_60(2, "60 Adaptive", "Adaptive 60 FPS", "Dynamically interpolates to hold 60 FPS on handhelds", 60),
    ADAPTIVE_120(3, "120 Adaptive", "Adaptive 120 FPS", "Targets high-refresh 120 Hz displays", 120)
}

enum class FpsCapMode(
    val value: Int,
    val shortLabel: String,
    val label: String
) {
    NATIVE(0, "Native", "Native (Game Default)"),
    FPS_30(30, "30 FPS", "30 FPS (Battery Saver)"),
    FPS_60(60, "60 FPS", "60 FPS"),
    UNLOCKED(999, "Unlocked", "Unlocked")
}

data class PerGameProfile(
    val titleId: String,
    val enabled: Boolean = false,
    // When true, pressing A / tapping this game in the Library launches it directly from .wua without opening the Game Menu
    val playDirect: Boolean = false,
    // null = Follow Global; "" = System Vulkan; non-empty = custom driver folder
    val driverOverride: String? = null,
    val resolutionScale: Float? = null,
    val frameGenMode: FrameGenMode = FrameGenMode.OFF,
    val fpsCap: FpsCapMode = FpsCapMode.NATIVE,
    val vsyncEnabled: Boolean? = null,
    val screenMode: ScreenMode? = null,
    val patchBcnTextures: Boolean? = null,
    val asyncShaderCompile: Boolean = true,
    val overlayMode: OverlayVisibilityMode? = null,
    val gyroEnabled: Boolean? = null,
    val swapNintendoFaceButtons: Boolean? = null,
    val stickDeadzone: Float? = null,
    val showPerfHud: Boolean? = null
)

data class ResolvedLaunchConfig(
    val driverFolder: String,
    val resolutionScale: Float,
    val vsyncEnabled: Boolean,
    val screenMode: ScreenMode,
    val overlayMode: OverlayVisibilityMode,
    val overlayOpacity: Float,
    val overlayScale: Float,
    val hapticFeedback: Boolean,
    val swapNintendoFaceButtons: Boolean,
    val stickDeadzone: Float,
    val gyroEnabled: Boolean,
    val showPerfHud: Boolean,
    val patchBcnTextures: Boolean,
    val frameGenMode: FrameGenMode,
    val fpsCap: FpsCapMode,
    val asyncShaderCompile: Boolean,
    val usingCustomProfile: Boolean
)

/**
 * Persistent per-game configuration store keyed by Title ID.
 * Allows each built title to override GPU drivers, resolution, Frame Generation, FPS cap,
 * screen layout, shader compilation, and controls independently from global settings.
 */
object PerGameProfileStore {
    private const val PREFS_NAME = "unative_per_game_profiles_v1"
    private const val KEY_MAP = "profiles"
    private const val KEY_GLOBAL_FRAME_GEN = "global_frame_gen_mode"
    private const val KEY_GLOBAL_ASYNC_SHADERS = "global_async_shaders"

    fun getGlobalFrameGen(context: Context): FrameGenMode {
        val id = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_GLOBAL_FRAME_GEN, FrameGenMode.OFF.id)
        return FrameGenMode.entries.firstOrNull { it.id == id } ?: FrameGenMode.OFF
    }

    fun setGlobalFrameGen(context: Context, mode: FrameGenMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_GLOBAL_FRAME_GEN, mode.id)
            .apply()
    }

    fun getGlobalAsyncShaders(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_GLOBAL_ASYNC_SHADERS, true)

    fun setGlobalAsyncShaders(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_GLOBAL_ASYNC_SHADERS, enabled)
            .apply()
    }

    fun getAll(context: Context): Map<String, PerGameProfile> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_MAP, null) ?: return emptyMap()
        val out = linkedMapOf<String, PerGameProfile>()
        try {
            val root = JSONObject(raw)
            val keys = root.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val o = root.optJSONObject(id) ?: continue
                out[id] = fromJson(id, o)
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun getForTitle(context: Context, titleId: String): PerGameProfile {
        if (titleId.isBlank()) return PerGameProfile("")
        return getAll(context)[titleId] ?: PerGameProfile(titleId)
    }

    fun save(context: Context, profile: PerGameProfile): Map<String, PerGameProfile> {
        if (profile.titleId.isBlank()) return getAll(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val root = try {
            JSONObject(prefs.getString(KEY_MAP, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        root.put(profile.titleId, toJson(profile))
        prefs.edit().putString(KEY_MAP, root.toString()).apply()
        return getAll(context)
    }

    fun reset(context: Context, titleId: String): Map<String, PerGameProfile> {
        if (titleId.isBlank()) return getAll(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val root = try {
            JSONObject(prefs.getString(KEY_MAP, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        root.remove(titleId)
        prefs.edit().putString(KEY_MAP, root.toString()).apply()
        return getAll(context)
    }

    fun resolveLaunchConfig(
        context: Context,
        global: UNativeSettings,
        titleId: String
    ): ResolvedLaunchConfig {
        val globalFg = getGlobalFrameGen(context)
        val globalAsync = getGlobalAsyncShaders(context)
        val p = getForTitle(context, titleId)
        if (!p.enabled) {
            return ResolvedLaunchConfig(
                driverFolder = global.selectedDriverFolder,
                resolutionScale = global.resolutionScale,
                vsyncEnabled = global.vsyncEnabled,
                screenMode = global.screenMode,
                overlayMode = global.overlayMode,
                overlayOpacity = global.overlayOpacity,
                overlayScale = global.overlayScale,
                hapticFeedback = global.hapticFeedback,
                swapNintendoFaceButtons = global.swapNintendoFaceButtons,
                stickDeadzone = global.stickDeadzone,
                gyroEnabled = global.gyroEnabled,
                showPerfHud = global.showPerfHud,
                patchBcnTextures = global.patchBcnTextures,
                frameGenMode = globalFg,
                fpsCap = FpsCapMode.NATIVE,
                asyncShaderCompile = globalAsync,
                usingCustomProfile = false
            )
        }
        return ResolvedLaunchConfig(
            driverFolder = p.driverOverride ?: global.selectedDriverFolder,
            resolutionScale = p.resolutionScale ?: global.resolutionScale,
            vsyncEnabled = p.vsyncEnabled ?: global.vsyncEnabled,
            screenMode = p.screenMode ?: global.screenMode,
            overlayMode = p.overlayMode ?: global.overlayMode,
            overlayOpacity = global.overlayOpacity,
            overlayScale = global.overlayScale,
            hapticFeedback = global.hapticFeedback,
            swapNintendoFaceButtons = p.swapNintendoFaceButtons ?: global.swapNintendoFaceButtons,
            stickDeadzone = p.stickDeadzone ?: global.stickDeadzone,
            gyroEnabled = p.gyroEnabled ?: global.gyroEnabled,
            showPerfHud = p.showPerfHud ?: global.showPerfHud,
            patchBcnTextures = p.patchBcnTextures ?: global.patchBcnTextures,
            frameGenMode = p.frameGenMode,
            fpsCap = p.fpsCap,
            asyncShaderCompile = p.asyncShaderCompile,
            usingCustomProfile = true
        )
    }

    /**
     * Fast, zero-allocation ambient banner color extractor for the Wii/Wii U-style Game Page.
     * Samples the game's embedded icon pixels to create a bespoke, clean harmonic banner gradient.
     */
    fun extractBannerAccent(icon: Bitmap?, titleName: String, isDark: Boolean): Pair<Color, Color> {
        if (icon != null && icon.width >= 4 && icon.height >= 4) {
            try {
                var rSum = 0L
                var gSum = 0L
                var bSum = 0L
                var count = 0L
                val stepX = (icon.width / 8).coerceAtLeast(1)
                val stepY = (icon.height / 8).coerceAtLeast(1)
                var y = stepY / 2
                while (y < icon.height) {
                    var x = stepX / 2
                    while (x < icon.width) {
                        val px = icon.getPixel(x, y)
                        val r = (px shr 16) and 0xFF
                        val g = (px shr 8) and 0xFF
                        val b = px and 0xFF
                        val sat = maxOf(r, g, b) - minOf(r, g, b)
                        val weight = if (sat > 28) 3L else 1L
                        rSum += r * weight
                        gSum += g * weight
                        bSum += b * weight
                        count += weight
                        x += stepX
                    }
                    y += stepY
                }
                if (count > 0L) {
                    val r = (rSum / count).toInt().coerceIn(0, 255)
                    val g = (gSum / count).toInt().coerceIn(0, 255)
                    val b = (bSum / count).toInt().coerceIn(0, 255)
                    return if (isDark) {
                        Color(
                            red = (r * 0.42f + 14f) / 255f,
                            green = (g * 0.42f + 18f) / 255f,
                            blue = (b * 0.42f + 26f) / 255f
                        ) to Color(0xFF131924)
                    } else {
                        Color(
                            red = (r * 0.24f + 190f) / 255f,
                            green = (g * 0.24f + 194f) / 255f,
                            blue = (b * 0.24f + 200f) / 255f
                        ) to Color(0xFFF6F8FB)
                    }
                }
            } catch (_: Exception) {
            }
        }
        val fallbackLight = listOf(
            Color(0xFFDCEEFB) to Color(0xFFF6F8FB),
            Color(0xFFD8F3EA) to Color(0xFFF6F8FB),
            Color(0xFFE3E4FB) to Color(0xFFF6F8FB),
            Color(0xFFFBEBD6) to Color(0xFFF6F8FB)
        )
        val fallbackDark = listOf(
            Color(0xFF15293E) to Color(0xFF131924),
            Color(0xFF122C25) to Color(0xFF131924),
            Color(0xFF1C1F3B) to Color(0xFF131924),
            Color(0xFF2D2216) to Color(0xFF131924)
        )
        val pool = if (isDark) fallbackDark else fallbackLight
        return pool[abs(titleName.hashCode()) % pool.size]
    }

    private fun fromJson(titleId: String, o: JSONObject): PerGameProfile = PerGameProfile(
        titleId = titleId,
        enabled = o.optBoolean("enabled", false),
        playDirect = o.optBoolean("playDirect", false),
        driverOverride = if (o.has("driverOverride") && !o.isNull("driverOverride")) o.optString("driverOverride") else null,
        resolutionScale = if (o.has("resolutionScale") && !o.isNull("resolutionScale")) o.optDouble("resolutionScale").toFloat() else null,
        frameGenMode = FrameGenMode.entries.firstOrNull { it.id == o.optInt("frameGenMode", FrameGenMode.OFF.id) } ?: FrameGenMode.OFF,
        fpsCap = FpsCapMode.entries.firstOrNull { it.value == o.optInt("fpsCap", FpsCapMode.NATIVE.value) } ?: FpsCapMode.NATIVE,
        vsyncEnabled = if (o.has("vsyncEnabled") && !o.isNull("vsyncEnabled")) o.optBoolean("vsyncEnabled") else null,
        screenMode = if (o.has("screenMode") && !o.isNull("screenMode")) {
            ScreenMode.entries.firstOrNull { it.nativeValue == o.optInt("screenMode") }
        } else null,
        patchBcnTextures = if (o.has("patchBcnTextures") && !o.isNull("patchBcnTextures")) o.optBoolean("patchBcnTextures") else null,
        asyncShaderCompile = o.optBoolean("asyncShaderCompile", true),
        overlayMode = if (o.has("overlayMode") && !o.isNull("overlayMode")) {
            OverlayVisibilityMode.entries.firstOrNull { it.id == o.optInt("overlayMode") }
        } else null,
        gyroEnabled = if (o.has("gyroEnabled") && !o.isNull("gyroEnabled")) o.optBoolean("gyroEnabled") else null,
        swapNintendoFaceButtons = if (o.has("swapNintendoFaceButtons") && !o.isNull("swapNintendoFaceButtons")) o.optBoolean("swapNintendoFaceButtons") else null,
        stickDeadzone = if (o.has("stickDeadzone") && !o.isNull("stickDeadzone")) o.optDouble("stickDeadzone").toFloat() else null,
        showPerfHud = if (o.has("showPerfHud") && !o.isNull("showPerfHud")) o.optBoolean("showPerfHud") else null
    )

    private fun toJson(p: PerGameProfile): JSONObject = JSONObject().apply {
        put("enabled", p.enabled)
        put("playDirect", p.playDirect)
        if (p.driverOverride != null) put("driverOverride", p.driverOverride)
        if (p.resolutionScale != null) put("resolutionScale", p.resolutionScale.toDouble())
        put("frameGenMode", p.frameGenMode.id)
        put("fpsCap", p.fpsCap.value)
        if (p.vsyncEnabled != null) put("vsyncEnabled", p.vsyncEnabled)
        if (p.screenMode != null) put("screenMode", p.screenMode.nativeValue)
        if (p.patchBcnTextures != null) put("patchBcnTextures", p.patchBcnTextures)
        put("asyncShaderCompile", p.asyncShaderCompile)
        if (p.overlayMode != null) put("overlayMode", p.overlayMode.id)
        if (p.gyroEnabled != null) put("gyroEnabled", p.gyroEnabled)
        if (p.swapNintendoFaceButtons != null) put("swapNintendoFaceButtons", p.swapNintendoFaceButtons)
        if (p.stickDeadzone != null) put("stickDeadzone", p.stickDeadzone.toDouble())
        if (p.showPerfHud != null) put("showPerfHud", p.showPerfHud)
    }
}
