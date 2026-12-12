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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
import org.unative.app.ui.components.GamePadOverlay
import org.unative.app.ui.components.InGameMenuCommand
import org.unative.app.ui.components.InGameMenuCommandEvent
import org.unative.app.ui.components.InGameRightDrawerHost
import org.unative.app.ui.components.ProvideCursorBreath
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
    private var drawerCommandState = mutableStateOf<InGameMenuCommandEvent?>(null)
    private var gyroEnabledState = mutableStateOf(true)
    private var sessionSecondsState = mutableLongStateOf(0L)

    private var activeTitleId: String = ""
    private var resumeElapsedMs: Long = 0L
    private var persistedSecondsThisLaunch: Long = 0L
    private var drawerCommandSeq: Long = 0L
    private var lastDrawerStickCmd: InGameMenuCommand? = null
    private var lastDrawerStickMs: Long = 0L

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

                    // Live Boot Console Overlay: stays visible only until the game swaps its first real GX2 frame.
                    // Prevents a silent black screen while booting or if a title halts early in Alpha!
                    if (runtimeStatus.gx2Frames == 0L && !isDrawerOpen) {
                        val stoppedEarly = !runtimeStatus.running && (runtimeStatus.halted || runtimeStatus.instructions > 0L)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xD9070D19))
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                modifier = Modifier
                                    .widthIn(max = 520.dp)
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(Color(0xEE0F192E))
                                    .border(1.dp, Color(0x5538BDF8), RoundedCornerShape(22.dp))
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    if (!stoppedEarly) {
                                        CircularProgressIndicator(
                                            color = Color(0xFF38BDF8),
                                            strokeWidth = 3.dp,
                                            modifier = Modifier.height(22.dp).widthIn(max = 22.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = titleName,
                                            color = Color.White,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (stoppedEarly) "Alpha Boot Stopped Before First Frame" else "Booting Native Game...",
                                            color = if (stoppedEarly) Color(0xFFFBBF24) else Color(0xFF38BDF8),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }

                                if (runtimeStatus.gpu.isNotBlank()) {
                                    Text(
                                        text = "GPU: ${runtimeStatus.gpu}",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("PPC Insns: ${runtimeStatus.instructions}", color = Color(0xFFE2E8F0), fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                                    Text("Cafe OS: ${runtimeStatus.hleCalls}", color = Color(0xFFE2E8F0), fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                                    Text("WUA Files: ${runtimeStatus.fsReads}", color = Color(0xFFE2E8F0), fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                                }

                                val detailLine = when {
                                    stoppedEarly && runtimeStatus.status.isNotBlank() -> runtimeStatus.status
                                    runtimeStatus.lastReport.isNotBlank() -> "> ${runtimeStatus.lastReport}"
                                    else -> runtimeStatus.status.ifBlank { "Waiting for GX2SwapScanBuffers..." }
                                }
                                Text(
                                    text = detailLine,
                                    color = if (stoppedEarly) Color(0xFFFCA5A5) else Color(0xFFCBD5E1),
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0x88050A14))
                                        .padding(10.dp)
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            LogShareHelper.shareDiagnosticsLog(this@GameActivity, titleTag = titleId)
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9)),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Share Logs", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            flushPlaytime()
                                            finish()
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Back to Library", color = Color.White, fontSize = 12.5.sp)
                                    }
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
                drawerOpenState.value = !drawerOpenState.value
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
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (drawerOpenState.value) {
            val isGamepad = (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
                (event.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
            if (isGamepad && event.action == MotionEvent.ACTION_MOVE) {
                val axisX = event.getAxisValue(MotionEvent.AXIS_X)
                val axisY = event.getAxisValue(MotionEvent.AXIS_Y)
                val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
                val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)

                val x = if (kotlin.math.abs(hatX) > kotlin.math.abs(axisX)) hatX else axisX
                val y = if (kotlin.math.abs(hatY) > kotlin.math.abs(axisY)) hatY else axisY

                val cmd = when {
                    kotlin.math.abs(y) >= kotlin.math.abs(x) && y < -0.55f -> InGameMenuCommand.UP
                    kotlin.math.abs(y) >= kotlin.math.abs(x) && y > 0.55f -> InGameMenuCommand.DOWN
                    x < -0.55f -> InGameMenuCommand.LEFT
                    x > 0.55f -> InGameMenuCommand.RIGHT
                    else -> null
                }

                if (cmd == null) {
                    lastDrawerStickCmd = null
                } else {
                    val now = SystemClock.uptimeMillis()
                    val threshold = if (cmd == lastDrawerStickCmd) 155L else 0L
                    if (now - lastDrawerStickMs >= threshold) {
                        lastDrawerStickCmd = cmd
                        lastDrawerStickMs = now
                        emitDrawerCommand(cmd)
                    }
                }
                return true
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (drawerOpenState.value) return true
        if (controllerManager.handleKeyEvent(keyCode, true)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (drawerOpenState.value) return true
        if (controllerManager.handleKeyEvent(keyCode, false)) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (drawerOpenState.value) return true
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
