package org.unative.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.unative.app.model.VpadButtons
import org.unative.app.nativebridge.UNativeBridge
import org.unative.app.ui.components.GamePadOverlay
import org.unative.app.ui.theme.UNativeTheme
import org.unative.app.util.LogShareHelper

class GameActivity : ComponentActivity(), SensorEventListener {

    private var buttonMask = 0
    private var leftX = 0f
    private var leftY = 0f
    private var rightX = 0f
    private var rightY = 0f
    private var gyroX = 0f
    private var gyroY = 0f
    private var gyroZ = 0f

    private var sensorManager: SensorManager? = null
    private var gyroEnabled = true

    private fun hasPhysicalGamepad(): Boolean {
        return InputDevice.getDeviceIds().any { id ->
            val dev = InputDevice.getDevice(id) ?: return@any false
            val sources = dev.sources
            ((sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD) ||
                ((sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val titleName = intent.getStringExtra("title_name") ?: "U Native"
        val titleId = intent.getStringExtra("title_id") ?: "session"
        val resScale = intent.getFloatExtra("res_scale", 1.0f)
        val vsync = intent.getBooleanExtra("vsync", true)
        val screenMode = intent.getIntExtra("screen_mode", 0)
        val initialTouch = intent.getBooleanExtra("show_touch", !hasPhysicalGamepad())
        val customDriver = intent.getStringExtra("custom_driver") ?: ""
        gyroEnabled = intent.getBooleanExtra("gyro", true)

        if (gyroEnabled) {
            sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sensor ->
                sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
            }
        }

        setContent {
            var showTouch by remember { mutableStateOf(initialTouch) }
            var currentScreenLabel by remember { mutableStateOf(if (screenMode == 1) "DRC" else "TV") }

            UNativeTheme {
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
                                            screenMode,
                                            customDriver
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

                    if (showTouch) {
                        GamePadOverlay(
                            onButtonChanged = { bit, pressed ->
                                buttonMask = if (pressed) buttonMask or bit else buttonMask and bit.inv()
                                pushInput()
                            }
                        )
                    }

                    // Compact 16:9 handheld HUD pill (Retroid Pocket 5 friendly)
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 6.dp)
                            .background(Color.Black.copy(alpha = 0.58f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 10.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("$titleName • $currentScreenLabel", color = Color.White, fontSize = 11.sp)
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = { showTouch = !showTouch }) {
                            Text(if (showTouch) "Hide Pad" else "Touch Pad", fontSize = 11.sp)
                        }
                        TextButton(onClick = {
                            currentScreenLabel = if (currentScreenLabel == "TV") "DRC" else "TV"
                        }) {
                            Text("Swap Screen", fontSize = 11.sp)
                        }
                        TextButton(onClick = {
                            LogShareHelper.shareDiagnosticsLog(this@GameActivity, titleTag = titleId)
                        }) {
                            Text("Share Logs", fontSize = 11.sp)
                        }
                        TextButton(onClick = { finish() }) {
                            Text("Exit", fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        sensorManager?.unregisterListener(this)
        UNativeBridge.nativeStopGame()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val bit = mapGamepadKey(keyCode)
        if (bit != 0) {
            buttonMask = buttonMask or bit
            pushInput()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        val bit = mapGamepadKey(keyCode)
        if (bit != 0) {
            buttonMask = buttonMask and bit.inv()
            pushInput()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if ((event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
            leftX = event.getAxisValue(MotionEvent.AXIS_X)
            leftY = -event.getAxisValue(MotionEvent.AXIS_Y)
            rightX = event.getAxisValue(MotionEvent.AXIS_Z)
            rightY = -event.getAxisValue(MotionEvent.AXIS_RZ)
            pushInput()
            return true
        }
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
        UNativeBridge.nativeUpdateInput(
            buttonMask, leftX, leftY, rightX, rightY,
            false, 0, 0, gyroX, gyroY, gyroZ
        )
    }

    private fun mapGamepadKey(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> VpadButtons.B
        KeyEvent.KEYCODE_BUTTON_B -> VpadButtons.A
        KeyEvent.KEYCODE_BUTTON_X -> VpadButtons.Y
        KeyEvent.KEYCODE_BUTTON_Y -> VpadButtons.X
        KeyEvent.KEYCODE_BUTTON_L1 -> VpadButtons.L
        KeyEvent.KEYCODE_BUTTON_R1 -> VpadButtons.R
        KeyEvent.KEYCODE_BUTTON_L2 -> VpadButtons.ZL
        KeyEvent.KEYCODE_BUTTON_R2 -> VpadButtons.ZR
        KeyEvent.KEYCODE_BUTTON_START -> VpadButtons.PLUS
        KeyEvent.KEYCODE_BUTTON_SELECT -> VpadButtons.MINUS
        KeyEvent.KEYCODE_DPAD_UP -> VpadButtons.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> VpadButtons.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> VpadButtons.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> VpadButtons.RIGHT
        else -> 0
    }
}
