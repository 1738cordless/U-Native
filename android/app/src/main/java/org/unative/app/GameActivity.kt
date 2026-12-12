package org.unative.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import org.unative.app.ui.components.GamePadOverlay
import org.unative.app.ui.components.InGameRightDrawerHost
import org.unative.app.ui.state.PlaytimeStore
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
    private var gyroEnabledState = mutableStateOf(true)
    private var sessionSecondsState = mutableLongStateOf(0L)

    private var activeTitleId: String = ""
    private var resumeElapsedMs: Long = 0L
    private var persistedSecondsThisLaunch: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enterImmersiveMode()

        val titleName = intent.getStringExtra("title_name") ?: "U Native"
        val titleId = intent.getStringExtra("title_id") ?: "session"
        activeTitleId = titleId

        val themeMode = AppThemeMode.entries.firstOrNull {
            it.id == intent.getIntExtra("theme_mode", AppThemeMode.DARK.id)
        } ?: AppThemeMode.DARK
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
        val hookLibDir = applicationInfo.nativeLibraryDir ?: ""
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
                drawerOpenState.value = !drawerOpenState.value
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

            // Smart auto-hide: completely hides on-screen touch controls whenever a controller is connected
            val shouldShowTouchOverlay = when (overlayMode) {
                OverlayVisibilityMode.ALWAYS_HIDE -> false
                OverlayVisibilityMode.ALWAYS_SHOW -> true
                OverlayVisibilityMode.AUTO_HIDE_ON_CONTROLLER -> !controllerConnected
            }

            UNativeTheme(themeMode = themeMode) {
                // Pure unobstructed full-window game canvas + invisible right-edge pull-out quick menu
                Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            SurfaceView(ctx).apply {
                                holder.addCallback(object : SurfaceHolder.Callback {
                                    override fun surfaceCreated(holder: SurfaceHolder) {
                                        UNativeBridge.nativeStartWithSurface(
                                            holder.surface,
                                            width.coerceAtLeast(1280),
                                            height.coerceAtLeast(720),
                                            resScale,
                                            vsync,
                                            screenMode.nativeValue,
                                            driverDir,
                                            driverLib,
                                            hookLibDir,
                                            cacheDir,
                                            patchBcn
                                        )
                                    }

                                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {}

                                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                                        UNativeBridge.nativeStopGame()
                                    }
                                })
                            }
                        }
                    )

                    if (shouldShowTouchOverlay && !isDrawerOpen) {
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
                        titleName = titleName,
                        sessionSeconds = sessionSeconds,
                        priorTotalPlaytimeSeconds = priorPlaytimeSeconds,
                        controllerConnected = controllerConnected,
                        controllerName = controllerName,
                        screenMode = screenMode,
                        overlayMode = overlayMode,
                        gyroEnabled = gyroOn,
                        showPerfHud = showPerfHud,
                        resScale = resScale,
                        onOpen = { drawerOpenState.value = true },
                        onClose = { drawerOpenState.value = false },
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
                            LogShareHelper.shareDiagnosticsLog(this@GameActivity, titleTag = titleId)
                        },
                        onExitToLibraryClick = {
                            flushPlaytime()
                            finish()
                        }
                    )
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

    override fun onDestroy() {
        super.onDestroy()
        flushPlaytime()
        controllerManager.unregister()
        dismissSecondaryDisplay()
        sensorManager?.unregisterListener(this)
        UNativeBridge.nativeStopGame()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // Controller Guide/Home button toggles the right-side quick menu cleanly
        if (keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {
            drawerOpenState.value = !drawerOpenState.value
            return true
        }
        // While the right-side quick menu is open, route D-Pad/A/B to Compose UI navigation!
        if (drawerOpenState.value) {
            if (keyCode == KeyEvent.KEYCODE_BUTTON_B || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                drawerOpenState.value = false
                return true
            }
            return super.onKeyDown(keyCode, event)
        }
        if (controllerManager.handleKeyEvent(keyCode, true)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_MODE) return true
        if (drawerOpenState.value) {
            if (keyCode == KeyEvent.KEYCODE_BUTTON_B || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                return true
            }
            return super.onKeyUp(keyCode, event)
        }
        if (controllerManager.handleKeyEvent(keyCode, false)) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (drawerOpenState.value) {
            return super.onGenericMotionEvent(event)
        }
        if (controllerManager.handleMotionEvent(event)) return true
        return super.onGenericMotionEvent(event)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
            gyroX = event.values[0]
            gyroY = event.values[1]
            gyroZ = event.values[2]
            pushInput()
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
