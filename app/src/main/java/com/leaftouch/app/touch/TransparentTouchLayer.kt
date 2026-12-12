package com.leaftouch.app.touch

import android.content.Context
import android.view.MotionEvent
import android.view.View
import com.leaftouch.app.hid.HidMousePort
import kotlin.math.abs
import kotlin.math.roundToInt

/** Transparent gesture surface: relative pointer, tap/click, long-press drag and two-finger scroll. */
class TransparentTouchLayer(context: Context, private val hid: HidMousePort) : View(context) {
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var twoFinger = false
    private var longPressTriggered = false
    private var lastTwoY = 0f

    private val longPress = Runnable {
        if (!moved && !twoFinger) {
            longPressTriggered = true
            hid.buttonDown()
        }
    }

    init { setBackgroundColor(0x00000000) }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                moved = false
                twoFinger = false
                longPressTriggered = false
                removeCallbacks(longPress)
                postDelayed(longPress, LONG_PRESS_MS)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(longPress)
                if (event.pointerCount >= 2) {
                    if (longPressTriggered) hid.buttonUp()
                    longPressTriggered = false
                    twoFinger = true
                    lastTwoY = (event.getY(0) + event.getY(1)) / 2f
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (twoFinger && event.pointerCount >= 2) {
                    val y = (event.getY(0) + event.getY(1)) / 2f
                    val dy = (lastTwoY - y).roundToInt()
                    if (dy != 0) hid.scroll((dy / 3).coerceIn(-127, 127))
                    lastTwoY = y
                } else if (event.pointerCount == 1) {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    if (abs(dx) + abs(dy) > MOVE_THRESHOLD) {
                        moved = true
                        removeCallbacks(longPress)
                    }
                    hid.move((dx * POINTER_SENSITIVITY).roundToInt(), (dy * POINTER_SENSITIVITY).roundToInt())
                    lastX = event.x
                    lastY = event.y
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> return true
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (longPressTriggered) hid.buttonUp()
                else if (!twoFinger && !moved) hid.leftClick()
                longPressTriggered = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (longPressTriggered) hid.buttonUp()
                longPressTriggered = false
                return true
            }
        }
        return true
    }

    companion object {
        private const val LONG_PRESS_MS = 480L
        private const val MOVE_THRESHOLD = 3f
        private const val POINTER_SENSITIVITY = 1.4f
    }
}
