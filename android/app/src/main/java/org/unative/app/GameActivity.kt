package org.unative.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import org.unative.app.display.GamePadDisplayPresentation
import org.unative.app.input.ControllerManager
import org.unative.app.model.AppThemeMode
import org.unative.app.model.OverlayVisibilityMode
import org.unative.app.model.ScreenMode
import org.unative.app.nativebridge.UNativeBridge
import org.unative.app.ui.components.ConsolePrimaryButton
import org.unative.app.ui.components.ConsoleSecondaryButton
import org.unative.app.ui.components.GamePadOverlay
import org.unative.app.ui.components.InGameMenuCommand
import org.unative.app.ui.components.InGameMenuCommandEvent
import org.unative.app.ui.components.InGameRightDrawerHost
import org.unative.app.ui.components.ProvideCursorBreath
import org.unative.app.ui.state.FrameGenMode
import org.unative.app.ui.state.PlaytimeStore
import org.unative.app.ui.theme.UNativeCyan
import org.unative.app.ui.theme.UNativeTheme
import org.unative.app.util.LogShareHelper

class GameActivity : ComponentActivity(), SensorEventListener {

    private var touchButtonMask = 0
    private var touchLeftX = 0f
    private var touchLeftY = 0f
    private var touchRightX = 0f
    private var touchRightY = 0f
    private var drcTouchActive = false
    private var drcTouchX = 0
    private var drcTouchY = 0
    private var gyroX = 0f
    private var gyroY = 0f
    private var gyroZ = 0f

    private var sensorManager: SensorManager? = null
    private lateinit var controllerManager: ControllerManager
    private var dualPresentation: GamePadDisplayPresentation? = null

    private var controllerConnectedState = mutableStateOf(false)
    private var controllerNameState = mutableStateOf<String?>(null)
    private var drawerOpenState = mutableStateOf(false)
    private var drawerCommandState = mutableStateOf<InGameMenuCommandEvent?>(null)
    private var gyroEnabledState = mutableStateOf(true)
    private var sessionSecondsState = mutableLongStateOf(0L)

    private var activeTitleId: String = ""
    private var activeTitleName: String = "U Native"
    private var launchLogCaptured: Boolean = false
    private var resumeElapsedMs: Long = 0L
    private var persistedSecondsThisLaunch: Long = 0L
    private var drawerCommandSeq: Long = 0L
    private var lastDrawerStickCmd: InGameMenuCommand? = null
    private var lastDrawerStickMs: Long = 0L
    private var drawerStickRepeating: Boolean = false
    private var sessionStarted: Boolean = false
    private var exitingToLibrary: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enterImmersiveMode()

        val titleName = intent.getStringExtra("title_name") ?: "U Native"
        val titleId = intent.getStringExtra("title_id") ?: "session"
        activeTitleId = titleId
        activeTitleName = titleName

        val themeMode = AppThemeMode.entries.firstOrNull {
            it.id == intent.getIntExtra("theme_mode", AppThemeMode.DARK.id)
        } ?: AppThemeMode.DARK
        val showControllerHints = intent.getBooleanExtra("show_controller_hints", false)
        val resScale = intent.getFloatExtra("res_scale", 1.0f)
        val vsync = intent.getBooleanExtra("vsync", true)
        val initialScreenMode = ScreenMode.entries.firstOrNull {
            it.nativeValue == intent.getIntExtra("screen_mode", ScreenMode.TV_ONLY.nativeValue)
        } ?: ScreenMode.TV_ONLY
        val initialOverlayMode = OverlayVisibilityMode.entries.firstOrNull {
            it.id == intent.getIntExtra("overlay_mode", OverlayVisibilityMode.AUTO_HIDE_ON_CONTROLLER.id)
        } ?: OverlayVisibilityMode.AUTO_HIDE_ON_CONTROLLER
        val overlayOpacity = intent.getFloatExtra("overlay_opacity", 0.65f)
        val overlayScale = intent.getFloatExtra("overlay_scale", 1.0f)
        val haptics = intent.getBooleanExtra("haptics", true)
        val swapFace = intent.getBooleanExtra("swap_face", true)
        val deadzone = intent.getFloatExtra("deadzone", 0.12f)
        val initialPerfHud = intent.getBooleanExtra("show_perf_hud", false)
        val driverDir = intent.getStringExtra("driver_dir") ?: ""
        val driverLib = intent.getStringExtra("driver_lib") ?: ""
        val cacheDir = intent.getStringExtra("cache_dir") ?: ""
        val patchBcn = intent.getBooleanExtra("patch_bcn", true)
        val frameGenMode = FrameGenMode.entries.firstOrNull {
            it.id == intent.getIntExtra("frame_gen_mode", FrameGenMode.OFF.id)
        } ?: FrameGenMode.OFF
        val frameGenTargetFps = intent.getIntExtra("frame_gen_target_fps", frameGenMode.targetFps)
        val fpsCap = intent.getIntExtra("fps_cap", 0)
        val asyncShaders = intent.getBooleanExtra("async_shaders", true)
        val usingCustomProfile = intent.getBooleanExtra("using_custom_profile", false)
        val hookLibDir = applicationInfo.nativeLibraryDir ?: ""
        val requestedSaveDir = intent.getStringExtra("game_save_dir") ?: ""
        val safeSaveId = titleId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "default" }
        val resolvedSaveDir = if (requestedSaveDir.isNotBlank() && !requestedSaveDir.startsWith("content://")) {
            java.io.File(requestedSaveDir).apply { mkdirs() }.absolutePath
        } else {
            java.io.File(getExternalFilesDir(null) ?: filesDir, "saves/$safeSaveId").apply { mkdirs() }.absolutePath
        }
        gyroEnabledState.value = intent.getBooleanExtra("gyro", true)

        val priorPlaytimeSeconds = PlaytimeStore.getForTitle(this, titleId).totalSeconds

        controllerManager = ControllerManager(
            context = this,
            swapNintendoFaceButtons = swapFace,
            deadzone = deadzone,
            onControllerPresenceChanged = { connected, name ->
                controllerConnectedState.value = connected
                controllerNameState.value = name
            },
            onStateUpdated = { pushInput() }
        )
        controllerManager.register()

        if (initialScreenMode == ScreenMode.DUAL_SCREEN) {
            tryAttachSecondaryDisplay(titleName)
        }

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        updateGyroListener(gyroEnabledState.value)

        // Pressing Back (or Controller Back arrow) opens/closes the right-side in-game quick menu
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val nextOpen = !drawerOpenState.value
                if (nextOpen) controllerManager.clearState()
                drawerOpenState.value = nextOpen
            }
        })

        setContent {
            var overlayMode by remember { mutableStateOf(initialOverlayMode) }
            var screenMode by remember { mutableStateOf(initialScreenMode) }
            var showPerfHud by remember { mutableStateOf(initialPerfHud) }
            val isDrawerOpen by drawerOpenState
            val gyroOn by gyroEnabledState
            val controllerConnected by controllerConnectedState
            val controllerName by controllerNameState
            val sessionSeconds by sessionSecondsState
            var runtimeStatus by remember { mutableStateOf(UNativeBridge.RuntimeStatus()) }

            // Live 1-second session playtime clock while playing
            LaunchedEffect(Unit) {
                while (true) {
                    delay(1000L)
                    if (resumeElapsedMs > 0L) {
                        val activeRunSec = (SystemClock.elapsedRealtime() - resumeElapsedMs) / 1000L
                        sessionSecondsState.longValue = persistedSecondsThisLaunch + activeRunSec
                    }
                }
            }

            // Poll native C++20 AOT runtime telemetry every 250ms so the user never stares at a silent black screen
            LaunchedEffect(Unit) {
                while (true) {
                    runtimeStatus = UNativeBridge.getRuntimeStatus()
                    delay(250L)
                }
            }

            // Smart auto-hide: completely hides on-screen touch controls whenever a controller is connected
            val shouldShowTouchOverlay = when (overlayMode) {
                OverlayVisibilityMode.ALWAYS_HIDE -> false
                OverlayVisibilityMode.ALWAYS_SHOW -> true
                OverlayVisibilityMode.AUTO_HIDE_ON_CONTROLLER -> !controllerConnected
            }

            UNativeTheme(themeMode = themeMode) {
                ProvideCursorBreath {
                // Pure unobstructed full-window game canvas + invisible right-edge pull-out quick menu
                Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            SurfaceView(ctx).apply {
                                holder.addCallback(object : SurfaceHolder.Callback {
                                    override fun surfaceCreated(holder: SurfaceHolder) {
                                        if (exitingToLibrary || sessionStarted) return
                                        val surf = holder.surface
                                        if (surf == null || !surf.isValid) return
                                        sessionStarted = true
                                        UNativeBridge.nativeSetSaveDir(resolvedSaveDir)
                                        UNativeBridge.nativeStartWithSurface(
                                            surf,
                                            width.coerceAtLeast(1280),
                                            height.coerceAtLeast(720),
                                            resScale,
                                            vsync,
                                            screenMode.nativeValue,
                                            driverDir,
                                            driverLib,
                                            hookLibDir,
                                            cacheDir,
                                            patchBcn,
                                            frameGenMode.id,
                                            frameGenTargetFps,
                                            fpsCap,
                                            asyncShaders
                                        )
                                    }

                                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {}

                                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                                        UNativeBridge.nativeRequestStop()
                                        Thread {
                                            try {
                                                UNativeBridge.nativeStopGame()
                                            } catch (_: Throwable) {}
                                        }.apply { isDaemon = true }.start()
                                    }
                                })
                            }
                        }
                    )

                    // Clean, minimal console boot screen while waiting for the first Vulkan frame
                    if (runtimeStatus.gx2Frames == 0L && !isDrawerOpen) {
                        val stoppedEarly = !runtimeStatus.running && (runtimeStatus.halted || runtimeStatus.instructions > 0L)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF0C1018))
                                .displayCutoutPadding()
                                .padding(horizontal = 36.dp, vertical = 28.dp)
                        ) {
                            // Centered minimal title & status
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .widthIn(max = 520.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.ic_launcher_art),
                                    contentDescription = "U Native",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                                )
                                Text(
                                    text = titleName,
                                    color = Color(0xFFF1F5F9),
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (stoppedEarly) {
                                        runtimeStatus.status.ifBlank { "Stopped before first frame" }
                                    } else {
                                        "Starting..."
                                    },
                                    color = if (stoppedEarly) Color(0xFFF5A524) else Color(0xFF8FA0B8),
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )

                                if (stoppedEarly) {
                                    Spacer(Modifier.height(6.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        ConsolePrimaryButton(
                                            text = "Share Log",
                                            onClick = {
                                                LogShareHelper.shareDiagnosticsLog(
                                                    this@GameActivity,
                                                    titleTag = titleName
                                                )
                                            }
                                        )
                                        ConsoleSecondaryButton(
                                            text = "Back to Library",
                                            onClick = { exitToLibrary() }
                                        )
                                    }
                                }
                            }

                            // Clean bottom progress bar + single quiet stats strip
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .widthIn(max = 560.dp)
                                    .fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (!stoppedEarly) {
                                    LinearProgressIndicator(
                                        color = UNativeCyan,
                                        trackColor = Color(0xFF1F293B),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(3.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                    )
                                }

                                val statParts = buildList {
                                    if (runtimeStatus.gpu.isNotBlank()) add(runtimeStatus.gpu)
                                    if (runtimeStatus.instructions > 0L) add("${formatCompactCount(runtimeStatus.instructions)} ops")
                                    if (runtimeStatus.hleCalls > 0L) add("${formatCompactCount(runtimeStatus.hleCalls)} calls")
                                    if (runtimeStatus.fsReads > 0L) add("${runtimeStatus.fsReads} files")
                                }
                                if (statParts.isNotEmpty()) {
                                    Text(
                                        text = statParts.joinToString("  •  "),
                                        color = Color(0xFF6B7D96),
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    if (shouldShowTouchOverlay && !isDrawerOpen && runtimeStatus.gx2Frames > 0L) {
                        GamePadOverlay(
                            opacity = overlayOpacity,
                            scale = overlayScale,
                            hapticsEnabled = haptics,
                            onButtonChanged = { bit, pressed ->
                                touchButtonMask = if (pressed) touchButtonMask or bit else touchButtonMask and bit.inv()
                                pushInput()
                            },
                            onLeftStickChanged = { x, y ->
                                touchLeftX = x
                                touchLeftY = y
                                pushInput()
                            },
                            onRightStickChanged = { x, y ->
                                touchRightX = x
                                touchRightY = y
                                pushInput()
                            }
                        )
                    }

                    // Right-side pull-out drawer with ZERO visible edge icon when closed
                    InGameRightDrawerHost(
                        isOpen = isDrawerOpen,
                        commandEvent = drawerCommandState.value,
                        titleName = titleName,
                        sessionSeconds = sessionSeconds,
                        priorTotalPlaytimeSeconds = priorPlaytimeSeconds,
                        controllerConnected = controllerConnected,
                        controllerName = controllerName,
                        showControllerHints = showControllerHints,
                        screenMode = screenMode,
                        overlayMode = overlayMode,
                        gyroEnabled = gyroOn,
                        showPerfHud = showPerfHud,
                        resScale = resScale,
                        liveFps = runtimeStatus.fps,
                        frameGenMode = frameGenMode,
                        usingCustomProfile = usingCustomProfile,
                        onOpen = {
                            controllerManager.clearState()
                            drawerCommandState.value = null
                            drawerOpenState.value = true
                        },
                        onClose = {
                            drawerCommandState.value = null
                            drawerOpenState.value = false
                        },
                        onScreenModeSelected = { m ->
                            screenMode = m
                            if (m == ScreenMode.DUAL_SCREEN) {
                                tryAttachSecondaryDisplay(titleName)
                            } else {
                                dismissSecondaryDisplay()
                            }
                        },
                        onOverlayModeSelected = { om -> overlayMode = om },
                        onGyroToggled = { enabled ->
                            gyroEnabledState.value = enabled
                            updateGyroListener(enabled)
                        },
                        onPerfHudToggled = { show -> showPerfHud = show },
                        onShareLogsClick = {
                            LogShareHelper.shareDiagnosticsLog(this@GameActivity, titleTag = titleName)
                        },
                        onExitToLibraryClick = { exitToLibrary() }
                    )
                }
                }
            }
        }
    }

    private fun enterImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onResume() {
        super.onResume()
        enterImmersiveMode()
        resumeElapsedMs = SystemClock.elapsedRealtime()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }

    override fun onPause() {
        super.onPause()
        controllerManager.clearState()
        flushPlaytime()
    }

    private fun flushPlaytime() {
        if (resumeElapsedMs <= 0L) return
        val deltaSec = ((SystemClock.elapsedRealtime() - resumeElapsedMs) / 1000L).coerceAtLeast(0L)
        resumeElapsedMs = 0L
        if (deltaSec > 0L) {
            persistedSecondsThisLaunch += deltaSec
            sessionSecondsState.longValue = persistedSecondsThisLaunch
            PlaytimeStore.recordSession(this, activeTitleId, deltaSec)
        }
    }

    private fun tryAttachSecondaryDisplay(titleName: String) {
        if (dualPresentation != null) return
        val secondary = GamePadDisplayPresentation.findSecondaryDisplay(this) ?: return
        dualPresentation = GamePadDisplayPresentation(this, secondary, titleName) { active, x, y ->
            drcTouchActive = active
            drcTouchX = x
            drcTouchY = y
            pushInput()
        }.also { it.show() }
    }

    private fun dismissSecondaryDisplay() {
        dualPresentation?.dismiss()
        dualPresentation = null
    }

    private fun updateGyroListener(enabled: Boolean) {
        sensorManager?.unregisterListener(this)
        if (enabled) {
            sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sensor ->
                sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
            }
        }
    }

    private fun captureLaunchLogOnce(reason: String) {
        if (launchLogCaptured || !sessionStarted) return
        launchLogCaptured = true
        val appCtx = applicationContext
        val tid = activeTitleId
        val tname = activeTitleName
        val sec = persistedSecondsThisLaunch
        try {
            LogShareHelper.captureLaunchLog(
                context = appCtx,
                titleId = tid,
                titleName = tname,
                extraNotes = "Exit reason: $reason | Session duration: ${sec}s"
            )
        } catch (_: Throwable) {}
    }

    private fun exitToLibrary() {
        if (exitingToLibrary) return
        exitingToLibrary = true
        drawerOpenState.value = false
        flushPlaytime()
        // Signal the native CPU/Vulkan loop to halt, capture the per-game launch log while diagnostics are intact, then stop
        try {
            UNativeBridge.nativeRequestStop()
        } catch (_: Throwable) {}
        captureLaunchLogOnce("Returned to Library")
        Thread {
            try {
                UNativeBridge.nativeStopGame()
            } catch (_: Throwable) {}
        }.apply { isDaemon = true }.start()
        if (!isFinishing && !isDestroyed) {
            finish()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        exitingToLibrary = true
        flushPlaytime()
        controllerManager.unregister()
        dismissSecondaryDisplay()
        sensorManager?.unregisterListener(this)
        try {
            UNativeBridge.nativeRequestStop()
        } catch (_: Throwable) {}
        captureLaunchLogOnce("Session Closed")
        Thread {
            try {
                UNativeBridge.nativeStopGame()
            } catch (_: Throwable) {}
        }.apply { isDaemon = true }.start()
    }

    private fun emitDrawerCommand(cmd: InGameMenuCommand) {
        drawerCommandSeq += 1L
        drawerCommandState.value = InGameMenuCommandEvent(cmd, drawerCommandSeq)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val isDown = event.action == KeyEvent.ACTION_DOWN

        // Guide/Home button toggles the right-side quick menu anytime
        if (code == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (isDown && event.repeatCount == 0) {
                val nextOpen = !drawerOpenState.value
                if (nextOpen) controllerManager.clearState()
                drawerOpenState.value = nextOpen
                lastDrawerStickCmd = null
            }
            return true
        }

        // Deterministic, buttery-smooth controller routing whenever the in-game menu is open
        if (drawerOpenState.value) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (isDown) emitDrawerCommand(InGameMenuCommand.UP)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (isDown) emitDrawerCommand(InGameMenuCommand.DOWN)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (isDown) emitDrawerCommand(InGameMenuCommand.LEFT)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (isDown) emitDrawerCommand(InGameMenuCommand.RIGHT)
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_SPACE -> {
                    if (isDown && event.repeatCount == 0) emitDrawerCommand(InGameMenuCommand.CONFIRM)
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_B,
                KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_ESCAPE -> {
                    if (isDown && event.repeatCount == 0) {
                        drawerCommandState.value = null
                        drawerOpenState.value = false
                        lastDrawerStickCmd = null
                    }
                    return true
                }
                // Consume remaining gamepad buttons while menu is open so nothing leaks into the game
                KeyEvent.KEYCODE_BUTTON_X,
                KeyEvent.KEYCODE_BUTTON_Y,
                KeyEvent.KEYCODE_BUTTON_L1,
                KeyEvent.KEYCODE_BUTTON_R1,
                KeyEvent.KEYCODE_BUTTON_L2,
                KeyEvent.KEYCODE_BUTTON_R2,
                KeyEvent.KEYCODE_BUTTON_START,
                KeyEvent.KEYCODE_BUTTON_SELECT,
                KeyEvent.KEYCODE_BUTTON_THUMBL,
                KeyEvent.KEYCODE_BUTTON_THUMBR -> return true
            }
            return super.dispatchKeyEvent(event)
        }

        // In-game: route gamepad buttons directly to the Wii U VPAD BEFORE Compose's focus tree can swallow D-Pad / A / B!
        if ((event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) &&
            code != KeyEvent.KEYCODE_BACK && code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN
        ) {
            if (event.repeatCount == 0 || !isDown) {
                if (controllerManager.handleKeyEvent(code, isDown, event.device)) {
                    return true
                }
            } else if (controllerManager.isMappedKeyCode(code)) {
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun formatCompactCount(n: Long): String = when {
        n >= 1_000_000L -> "${"%.1f".format(n / 1_000_000.0)}M"
        n >= 1_000L -> "${"%.1f".format(n / 1_000.0)}K"
        else -> "$n"
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (drawerOpenState.value) {
            val src = event.source
            val isGamepad = (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
                (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (src and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD ||
                (src and InputDevice.SOURCE_CLASS_JOYSTICK) != 0
            if (isGamepad && event.action == MotionEvent.ACTION_MOVE) {
                val axisX = event.getAxisValue(MotionEvent.AXIS_X)
                val axisY = event.getAxisValue(MotionEvent.AXIS_Y)
                val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
                val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)

                val x = if (kotlin.math.abs(hatX) > kotlin.math.abs(axisX)) hatX else axisX
                val y = if (kotlin.math.abs(hatY) > kotlin.math.abs(axisY)) hatY else axisY
                val maxAxis = maxOf(kotlin.math.abs(x), kotlin.math.abs(y))

                if (maxAxis < 0.25f) {
                    lastDrawerStickCmd = null
                    drawerStickRepeating = false
                    return true
                }
                if (maxAxis < 0.55f && lastDrawerStickCmd == null) {
                    return true
                }

                val cmd = when {
                    kotlin.math.abs(y) >= kotlin.math.abs(x) && y < -0.55f -> InGameMenuCommand.UP
                    kotlin.math.abs(y) >= kotlin.math.abs(x) && y > 0.55f -> InGameMenuCommand.DOWN
                    x < -0.55f -> InGameMenuCommand.LEFT
                    x > 0.55f -> InGameMenuCommand.RIGHT
                    else -> null
                }

                if (cmd != null) {
                    val now = SystemClock.uptimeMillis()
                    val elapsed = now - lastDrawerStickMs
                    val shouldFire = when {
                        cmd != lastDrawerStickCmd -> {
                            drawerStickRepeating = false
                            true
                        }
                        !drawerStickRepeating && elapsed >= 300L -> {
                            drawerStickRepeating = true
                            true
                        }
                        drawerStickRepeating && elapsed >= 135L -> true
                        else -> false
                    }
                    if (shouldFire) {
                        lastDrawerStickCmd = cmd
                        lastDrawerStickMs = now
                        emitDrawerCommand(cmd)
                    }
                }
                return true
            }
        } else if (controllerManager.handleMotionEvent(event)) {
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (drawerOpenState.value) return true
        if (controllerManager.handleKeyEvent(keyCode, true, event?.device)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (drawerOpenState.value) return true
        if (controllerManager.handleKeyEvent(keyCode, false, event?.device)) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (drawerOpenState.value) return true
        if (controllerManager.handleMotionEvent(event)) return true
        return super.onGenericMotionEvent(event)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_GYROSCOPE && gyroEnabledState.value) {
            val nx = event.values[0]
            val ny = event.values[1]
            val nz = event.values[2]
            if (kotlin.math.abs(nx - gyroX) > 0.005f ||
                kotlin.math.abs(ny - gyroY) > 0.005f ||
                kotlin.math.abs(nz - gyroZ) > 0.005f
            ) {
                gyroX = nx
                gyroY = ny
                gyroZ = nz
                pushInput()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun pushInput() {
        val mergedButtons = controllerManager.combinedButtons(touchButtonMask)
        val lx = (controllerManager.leftX + touchLeftX).coerceIn(-1f, 1f)
        val ly = (controllerManager.leftY + touchLeftY).coerceIn(-1f, 1f)
        val rx = (controllerManager.rightX + touchRightX).coerceIn(-1f, 1f)
        val ry = (controllerManager.rightY + touchRightY).coerceIn(-1f, 1f)
        UNativeBridge.nativeUpdateInput(
            mergedButtons, lx, ly, rx, ry,
            drcTouchActive, drcTouchX, drcTouchY,
            gyroX, gyroY, gyroZ
        )
    }
}
