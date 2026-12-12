package com.leaftouch.app.touch

import android.content.Context
import android.view.MotionEvent
import android.view.View
import com.leaftouch.app.hid.HidMousePort
import kotlin.math.roundToInt

/** Invisible full-screen touch surface. Gesture thresholds need device tuning on Leaf 5. */
class TransparentTouchLayer(context: Context, private val hid: HidMousePort) : View(context) {
    private var lastX = 0f
    private var lastY = 0f
    private var downAt = 0L
    private var moved = false
    private var twoFinger = false
    private var lastTwoY = 0f

    init { setBackgroundColor(0x00000000) }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x; lastY = event.y; downAt = event.eventTime
                moved = false; twoFinger = false
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount == 2) { twoFinger = true; lastTwoY = (event.getY(0) + event.getY(1)) / 2f }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (twoFinger && event.pointerCount >= 2) {
                    val y = (event.getY(0) + event.getY(1)) / 2f
                    val dy = (lastTwoY - y).roundToInt()
                    if (dy != 0) hid.scroll(dy / 3)
                    lastTwoY = y
                } else if (event.pointerCount == 1) {
                    val dx = event.x - lastX; val dy = event.y - lastY
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > 2f) moved = true
                    hid.move((dx * 1.4f).roundToInt(), (dy * 1.4f).roundToInt())
                    lastX = event.x; lastY = event.y
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> return true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!twoFinger && !moved && event.eventTime - downAt < 350) hid.leftClick()
                return true
            }
        }
        return true
    }
}
