package org.unative.app.input

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import org.unative.app.model.VpadButtons
import kotlin.math.abs
import kotlin.math.hypot

// Universal Android controller manager supporting built-in handheld gamepads (Retroid, Odin, etc.),
// Bluetooth/USB controllers (Xbox, DualSense, Pro Controller, 8BitDo, Backbone, Gamesir).
// Dynamically detects controller hot-plug/disconnect to auto-hide on-screen controls cleanly.
class ControllerManager(
    context: Context,
    private val swapNintendoFaceButtons: Boolean,
    private val deadzone: Float,
    private val onControllerPresenceChanged: (Boolean, String?) -> Unit,
    private val onStateUpdated: () -> Unit
) : InputManager.InputDeviceListener {

    private val inputManager = context.getSystemService(Context.INPUT_SERVICE) as InputManager

    var buttonsMask: Int = 0
        private set
    var leftX: Float = 0f
        private set
    var leftY: Float = 0f
        private set
    var rightX: Float = 0f
        private set
    var rightY: Float = 0f
        private set

    private var hatDpadMask: Int = 0
    private var analogTriggerMask: Int = 0
    private var primaryDeviceNativeNintendo: Boolean = false

    fun register() {
        inputManager.registerInputDeviceListener(this, Handler(Looper.getMainLooper()))
        notifyPresence()
    }

    fun unregister() {
        inputManager.unregisterInputDeviceListener(this)
    }

    fun clearState() {
        val hadState = buttonsMask != 0 || hatDpadMask != 0 || analogTriggerMask != 0 ||
            leftX != 0f || leftY != 0f || rightX != 0f || rightY != 0f
        buttonsMask = 0
        hatDpadMask = 0
        analogTriggerMask = 0
        leftX = 0f
        leftY = 0f
        rightX = 0f
        rightY = 0f
        if (hadState) {
            onStateUpdated()
        }
    }

    fun connectedControllerName(): String? {
        for (id in inputManager.inputDeviceIds) {
            val dev = inputManager.getInputDevice(id) ?: continue
            if (isRealGamepad(dev)) return dev.name
        }
        return null
    }

    fun isControllerConnected(): Boolean = connectedControllerName() != null

    fun combinedButtons(touchButtons: Int): Int = buttonsMask or hatDpadMask or analogTriggerMask or touchButtons

    override fun onInputDeviceAdded(deviceId: Int) = notifyPresence()
    override fun onInputDeviceRemoved(deviceId: Int) = notifyPresence()
    override fun onInputDeviceChanged(deviceId: Int) = notifyPresence()

    private fun notifyPresence() {
        var foundDev: InputDevice? = null
        for (id in inputManager.inputDeviceIds) {
            val dev = inputManager.getInputDevice(id) ?: continue
            if (isRealGamepad(dev)) {
                foundDev = dev
                break
            }
        }
        primaryDeviceNativeNintendo = isNativeNintendoLayout(foundDev)
        if (foundDev != null) {
            Log.i(
                "UNativeInput",
                "Controller connected: '${foundDev.name}' vid=0x${foundDev.vendorId.toString(16)} " +
                    "pid=0x${foundDev.productId.toString(16)} nativeNintendo=$primaryDeviceNativeNintendo " +
                    "swapSetting=$swapNintendoFaceButtons"
            )
        }
        onControllerPresenceChanged(foundDev != null, foundDev?.name)
    }

    private fun isRealGamepad(dev: InputDevice): Boolean {
        if (dev.isVirtual) return false
        val src = dev.sources
        val hasGamepad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        val hasJoystick = (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        return hasGamepad || hasJoystick
    }

    // Retroid Pocket (Retro/Nintendo mode) and Nintendo Switch Pro/Joy-Con already emit
    // KEYCODE_BUTTON_A for physical East (A) and KEYCODE_BUTTON_B for physical South (B).
    // Do NOT double-swap those when Nintendo Face Button Layout is enabled!
    private fun isNativeNintendoLayout(dev: InputDevice?): Boolean {
        if (dev == null) return false
        if (dev.vendorId == 0x057E) return true // Nintendo Co., Ltd.
        val lower = dev.name.lowercase()
        if (lower.contains("xbox") || lower.contains("x-box") || lower.contains("xinput")) {
            return false
        }
        return lower.contains("retroid") ||
            lower.contains("nintendo") ||
            lower.contains("pro controller") ||
            lower.contains("joy-con")
    }

    fun isMappedKeyCode(keyCode: Int): Boolean = mapKeyCode(keyCode, false) != 0

    fun handleKeyEvent(keyCode: Int, isDown: Boolean, device: InputDevice? = null): Boolean {
        val nativeNintendo = if (device != null) isNativeNintendoLayout(device) else primaryDeviceNativeNintendo
        val bit = mapKeyCode(keyCode, nativeNintendo)
        if (bit == 0) return false
        val newMask = if (isDown) buttonsMask or bit else buttonsMask and bit.inv()
        if (newMask != buttonsMask) {
            buttonsMask = newMask
            onStateUpdated()
        }
        return true
    }

    fun handleMotionEvent(event: MotionEvent): Boolean {
        val src = event.source
        if ((src and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK &&
            (src and InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD &&
            (src and InputDevice.SOURCE_DPAD) != InputDevice.SOURCE_DPAD &&
            (src and InputDevice.SOURCE_CLASS_JOYSTICK) == 0
        ) {
            return false
        }

        // Left & right analog sticks with radial deadzone
        val rawLx = event.getAxisValue(MotionEvent.AXIS_X)
        val rawLy = -event.getAxisValue(MotionEvent.AXIS_Y)
        val (lx, ly) = applyRadialDeadzone(rawLx, rawLy)

        val dev = event.device
        val useRxRy = dev != null &&
            dev.getMotionRange(MotionEvent.AXIS_Z) == null &&
            dev.getMotionRange(MotionEvent.AXIS_RX) != null
        val rawRx = event.getAxisValue(if (useRxRy) MotionEvent.AXIS_RX else MotionEvent.AXIS_Z)
        val rawRy = -event.getAxisValue(if (useRxRy) MotionEvent.AXIS_RY else MotionEvent.AXIS_RZ)
        val (rx, ry) = applyRadialDeadzone(rawRx, rawRy)

        // D-Pad Hat Axes (crucial for Xbox, 8BitDo, Retroid & USB-C controllers!)
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        var newHat = 0
        if (hatX < -0.5f) newHat = newHat or VpadButtons.LEFT
        if (hatX > 0.5f) newHat = newHat or VpadButtons.RIGHT
        if (hatY < -0.5f) newHat = newHat or VpadButtons.UP
        if (hatY > 0.5f) newHat = newHat or VpadButtons.DOWN

        // Analog triggers (ZL / ZR) across standard Android mappings
        val lTrig = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
        val rTrig = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
        var newTrig = 0
        if (lTrig > 0.35f) newTrig = newTrig or VpadButtons.ZL
        if (rTrig > 0.35f) newTrig = newTrig or VpadButtons.ZR

        val changed = lx != leftX || ly != leftY || rx != rightX || ry != rightY ||
            newHat != hatDpadMask || newTrig != analogTriggerMask

        leftX = lx
        leftY = ly
        rightX = rx
        rightY = ry
        hatDpadMask = newHat
        analogTriggerMask = newTrig

        if (changed) {
            onStateUpdated()
        }
        return true
    }

    private fun applyRadialDeadzone(x: Float, y: Float): Pair<Float, Float> {
        val mag = hypot(x, y)
        if (mag < deadzone) return 0f to 0f
        val scaled = ((mag - deadzone) / (1f - deadzone)).coerceIn(0f, 1f)
        val nx = (x / mag) * scaled
        val ny = (y / mag) * scaled
        return (if (abs(nx) < 0.001f) 0f else nx) to (if (abs(ny) < 0.001f) 0f else ny)
    }

    private fun mapKeyCode(keyCode: Int, nativeNintendoLayout: Boolean): Int {
        val shouldSwapFace = if (nativeNintendoLayout) !swapNintendoFaceButtons else swapNintendoFaceButtons
        return when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> if (shouldSwapFace) VpadButtons.B else VpadButtons.A
            KeyEvent.KEYCODE_BUTTON_B -> if (shouldSwapFace) VpadButtons.A else VpadButtons.B
            KeyEvent.KEYCODE_BUTTON_X -> if (shouldSwapFace) VpadButtons.Y else VpadButtons.X
            KeyEvent.KEYCODE_BUTTON_Y -> if (shouldSwapFace) VpadButtons.X else VpadButtons.Y
            KeyEvent.KEYCODE_DPAD_CENTER -> VpadButtons.A
            KeyEvent.KEYCODE_BUTTON_L1 -> VpadButtons.L
            KeyEvent.KEYCODE_BUTTON_R1 -> VpadButtons.R
            KeyEvent.KEYCODE_BUTTON_L2 -> VpadButtons.ZL
            KeyEvent.KEYCODE_BUTTON_R2 -> VpadButtons.ZR
            KeyEvent.KEYCODE_BUTTON_THUMBL -> VpadButtons.STICK_L
            KeyEvent.KEYCODE_BUTTON_THUMBR -> VpadButtons.STICK_R
            KeyEvent.KEYCODE_BUTTON_START -> VpadButtons.PLUS
            KeyEvent.KEYCODE_BUTTON_SELECT -> VpadButtons.MINUS
            KeyEvent.KEYCODE_BUTTON_MODE -> VpadButtons.HOME
            KeyEvent.KEYCODE_DPAD_UP -> VpadButtons.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> VpadButtons.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> VpadButtons.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> VpadButtons.RIGHT
            else -> 0
        }
    }
}
