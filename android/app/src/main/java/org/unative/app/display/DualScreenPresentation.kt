package org.unative.app.display

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.Display
import android.view.MotionEvent
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.TextView

// Native Android secondary-display Presentation (inspired by Cemu Duo / dual-screen handhelds).
// Automatically targets a second physical screen (e.g. Retroid Pocket Duo / AYN Thor / external monitor)
// for displaying the Wii U GamePad (DRC) screen with 1280x720 touch input forwarding.
class GamePadDisplayPresentation(
    context: Context,
    display: Display,
    private val titleName: String,
    private val onGamePadTouch: (active: Boolean, x: Int, y: Int) -> Unit
) : Presentation(context, display) {

    lateinit var surfaceView: SurfaceView
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
        }
        surfaceView = SurfaceView(context).apply {
            setOnTouchListener { v, event ->
                val active = event.actionMasked != MotionEvent.ACTION_UP &&
                    event.actionMasked != MotionEvent.ACTION_CANCEL
                val gx = ((event.x / v.width.coerceAtLeast(1)) * 1280f).toInt().coerceIn(0, 1280)
                val gy = ((event.y / v.height.coerceAtLeast(1)) * 720f).toInt().coerceIn(0, 720)
                onGamePadTouch(active, gx, gy)
                true
            }
        }
        val label = TextView(context).apply {
            text = "$titleName • GamePad Display (DRC)"
            setTextColor(Color.argb(140, 255, 255, 255))
            textSize = 11f
            setPadding(16, 10, 16, 10)
        }
        root.addView(surfaceView)
        root.addView(label)
        setContentView(root)
    }

    companion object {
        fun findSecondaryDisplay(context: Context): Display? {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return null
            val pres = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            return pres.firstOrNull()
        }
    }
}
