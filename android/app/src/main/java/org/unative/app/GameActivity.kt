package org.unative.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import org.unative.app.display.GamePadDisplayPresentation
import org.unative.app.input.ControllerManager
import org.unative.app.model.AppThemeMode
import org.unative.app.model.OverlayVisibilityMode
import org.unative.app.model.ScreenMode
import org.unative.app.nativebridge.UNativeBridge
import org.unative.app.ui.components.GamePadOverlay
import org.unative.app.ui.theme.UNativeAccentGreen
import org.unative.app.ui.theme.UNativeCyanGlow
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
    private var drawerToggleTrigger = mutableIntStateOf(0)
    private var gyroEnabledState = mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val titleName = intent.getStringExtra("title_name") ?: "U Native"
        val titleId = intent.getStringExtra("title_id") ?: "session"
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

        // Optional Cemu Duo-style secondary display presentation if a second screen is attached
        if (initialScreenMode == ScreenMode.DUAL_SCREEN) {
            tryAttachSecondaryDisplay(titleName)
        }

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        updateGyroListener(gyroEnabledState.value)

        // Pressing Back opens/closes the Peanuts Native-style in-game side drawer instead of killing the game
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                drawerToggleTrigger.intValue += 1
            }
        })

        setContent {
            val drawerState = rememberDrawerState(DrawerValue.Closed)
            val scope = rememberCoroutineScope()
            var overlayMode by remember { mutableStateOf(initialOverlayMode) }
            var screenMode by remember { mutableStateOf(initialScreenMode) }
            var showPerfHud by remember { mutableStateOf(initialPerfHud) }
            val gyroOn by gyroEnabledState
            val controllerConnected by controllerConnectedState
            val controllerName by controllerNameState

            val toggleTick by drawerToggleTrigger
            LaunchedEffect(toggleTick) {
                if (toggleTick > 0) {
                    if (drawerState.isClosed) drawerState.open() else drawerState.close()
                }
            }

            // Smart auto-hide: completely hides on-screen touch controls whenever a controller is connected
            val shouldShowTouchOverlay = when (overlayMode) {
                OverlayVisibilityMode.ALWAYS_HIDE -> false
                OverlayVisibilityMode.ALWAYS_SHOW -> true
                OverlayVisibilityMode.AUTO_HIDE_ON_CONTROLLER -> !controllerConnected
            }

            UNativeTheme(themeMode = AppThemeMode.DARK) {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    gesturesEnabled = true,
                    scrimColor = Color.Black.copy(alpha = 0.52f),
                    drawerContent = {
                        ModalDrawerSheet(
                            drawerContainerColor = Color(0xEC0E1624),
                            modifier = Modifier.width(300.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.u_native_logo),
                                    contentDescription = "U Native",
                                    modifier = Modifier.height(28.dp)
                                )
                                Text(titleName, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color.White)

                                // Controller live status badge
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF172336))
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Icon(
                                        Icons.Default.SportsEsports,
                                        contentDescription = null,
                                        tint = if (controllerConnected) UNativeAccentGreen else UNativeCyanGlow,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (controllerConnected) {
                                            "${controllerName ?: "Controller"} connected"
                                        } else {
                                            "Touch Controls Active"
                                        },
                                        fontSize = 12.sp,
                                        color = Color.White
                                    )
                                }

                                Button(
                                    onClick = { scope.launch { drawerState.close() } },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Resume Game")
                                }

                                HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

                                Text("Screen Mode", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = UNativeCyanGlow)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    ScreenMode.entries.forEach { m ->
                                        FilterChip(
                                            selected = screenMode == m,
                                            onClick = {
                                                screenMode = m
                                                if (m == ScreenMode.DUAL_SCREEN) {
                                                    tryAttachSecondaryDisplay(titleName)
                                                } else {
                                                    dismissSecondaryDisplay()
                                                }
                                            },
                                            label = { Text(m.shortLabel, fontSize = 11.sp) }
                                        )
                                    }
                                }

                                Text("On-Screen Controls", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = UNativeCyanGlow)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OverlayVisibilityMode.entries.forEach { om ->
                                        FilterChip(
                                            selected = overlayMode == om,
                                            onClick = { overlayMode = om },
                                            label = { Text(om.shortLabel, fontSize = 11.sp) }
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Device Gyroscope", fontSize = 13.sp, color = Color.White)
                                    Switch(
                                        checked = gyroOn,
                                        onCheckedChange = {
                                            gyroEnabledState.value = it
                                            updateGyroListener(it)
                                        }
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Performance Overlay", fontSize = 13.sp, color = Color.White)
                                    Switch(checked = showPerfHud, onCheckedChange = { showPerfHud = it })
                                }

                                HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

                                FilledTonalButton(
                                    onClick = {
                                        LogShareHelper.shareDiagnosticsLog(this@GameActivity, titleTag = titleId)
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Share Logs (Google Drive)")
                                }

                                OutlinedButton(
                                    onClick = { finish() },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Exit to Library")
                                }
                            }
                        }
                    }
                ) {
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

                        if (shouldShowTouchOverlay) {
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

                        // Subtle Peanuts Native-style left-edge pull-out tab (never blocks gameplay!)
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .width(22.dp)
                                .height(64.dp)
                                .clip(RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp))
                                .background(Color.Black.copy(alpha = 0.42f))
                                .border(
                                    1.dp,
                                    UNativeCyanGlow.copy(alpha = 0.45f),
                                    RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp)
                                )
                                .clickable { scope.launch { drawerState.open() } }
                        ) {
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = "Open Quick Menu",
                                tint = Color.White.copy(alpha = 0.8f),
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        if (showPerfHud) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(10.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.Black.copy(alpha = 0.58f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    "U Native • Vulkan AOT • ${screenMode.shortLabel} • ${"%.2f".format(resScale)}x",
                                    color = UNativeCyanGlow,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }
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
        controllerManager.unregister()
        dismissSecondaryDisplay()
        sensorManager?.unregisterListener(this)
        UNativeBridge.nativeStopGame()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (controllerManager.handleKeyEvent(keyCode, true)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (controllerManager.handleKeyEvent(keyCode, false)) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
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
