package io.github.lootfinder

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent

class GestureService : AccessibilityService() {
    override fun onServiceConnected() {
        active = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (active === this) {
            active = null
        }
        super.onDestroy()
    }

    private fun isGameWindow(): Boolean {
        // The previous window-state event can arrive before the focused window has changed.
        val focused = windows.firstOrNull { it.isFocused }
        val root = if (focused != null) focused.root else rootInActiveWindow
        return root?.packageName?.toString() == GAME
    }

    companion object {
        const val GAME = "com.supercell.clashofclans"
        private val main = Handler(Looper.getMainLooper())
        @Volatile private var active: GestureService? = null
        val inGame: Boolean get() = active?.isGameWindow() == true

        val connected: Boolean get() = active != null

        fun tap(x: Float, y: Float, valid: () -> Boolean, done: (Boolean) -> Unit) {
            val path = Path().apply { moveTo(x, y) }
            dispatch(GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 45))
                .build(), valid, done)
        }

        fun pinch(width: Int, height: Int, valid: () -> Boolean, done: (Boolean) -> Unit) {
            val y = height * 0.48f
            val left = Path().apply {
                moveTo(width * 0.24f, y)
                lineTo(width * 0.46f, y)
            }
            val right = Path().apply {
                moveTo(width * 0.76f, y)
                lineTo(width * 0.54f, y)
            }
            dispatch(GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(left, 0, 500))
                .addStroke(GestureDescription.StrokeDescription(right, 0, 500))
                .build(), valid, done)
        }

        fun move(
            x: Float, y: Float, toX: Float, toY: Float, hold: Boolean,
            valid: () -> Boolean, done: (Boolean) -> Unit,
        ) {
            val path = Path().apply { moveTo(x, y); lineTo(toX, toY) }
            if (!hold) {
                dispatch(GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 450)).build(), valid, done)
                return
            }
            val startedAt = SystemClock.uptimeMillis()
            val press = GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 0, 650, true)
            dispatch(GestureDescription.Builder().addStroke(press).build(), valid) { completed ->
                if (!completed) {
                    done(false)
                } else {
                    // A stationary stroke may report completion as soon as its down event is sent.
                    main.postAtTime({
                        if (!valid()) {
                            done(false)
                        } else {
                            val drag = press.continueStroke(path, 0, 1650, false)
                            dispatch(GestureDescription.Builder().addStroke(drag).build(), valid, done)
                        }
                    }, startedAt + 650)
                }
            }
        }

        private fun dispatch(gesture: GestureDescription, valid: () -> Boolean, done: (Boolean) -> Unit) {
            main.post {
                val service = active
                if (service == null || !valid() || !service.isGameWindow()) {
                    done(false)
                    return@post
                }
                val dispatched = service.dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) = done(true)
                    override fun onCancelled(gestureDescription: GestureDescription?) = done(false)
                }, main)
                if (!dispatched) done(false)
            }
        }
    }
}
