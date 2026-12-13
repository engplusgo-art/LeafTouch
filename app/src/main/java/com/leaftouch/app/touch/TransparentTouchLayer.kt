package com.leaftouch.app.touch

import android.content.Context
import android.view.MotionEvent
import android.view.View
import com.leaftouch.app.hid.HidMousePort
import com.leaftouch.app.hid.BleHidDigitizerServer
import kotlin.math.abs
import kotlin.math.roundToInt

/** Transparent gesture surface: relative pointer, tap/click, long-press drag and two-finger scroll. */
class TransparentTouchLayer(
    context: Context,
    private val hid: HidMousePort,
    private val bleDigitizer: BleHidDigitizerServer? = null
) : View(context) {
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var twoFinger = false
    private var longPressTriggered = false
    private var lastTwoY = 0f
    private var bleGesture = false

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
                bleGesture = sendBleReport(event)
                if (!bleGesture) postDelayed(longPress, LONG_PRESS_MS)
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
                if (bleGesture) sendBleReport(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (bleGesture) {
                    sendBleReport(event)
                } else if (twoFinger && event.pointerCount >= 2) {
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
            MotionEvent.ACTION_POINTER_UP -> {
                if (bleGesture) sendBleReport(event, event.actionIndex)
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (bleGesture) {
                    sendBleRelease()
                } else if (longPressTriggered) hid.buttonUp()
                else if (!twoFinger && !moved) hid.leftClick()
                longPressTriggered = false
                bleGesture = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (bleGesture) sendBleRelease()
                else if (longPressTriggered) hid.buttonUp()
                longPressTriggered = false
                bleGesture = false
                return true
            }
        }
        return true
    }

    /**
     * HID Digitizer Report ID 1 payload: two 6-byte contact slots plus Contact Count.
     * Coordinates are absolute and normalized to the 0..32767 logical range.
     */
    private fun sendBleReport(event: MotionEvent, excludedIndex: Int = -1): Boolean {
        val server = bleDigitizer ?: return false
        val indices = (0 until event.pointerCount).filter { it != excludedIndex }.take(2)
        val payload = ByteArray(13)
        indices.forEachIndexed { slot, pointerIndex ->
            val base = slot * 6
            payload[base] = 0x03 // Tip Switch + In Range
            // Report Map declares Contact Identifier logical range 0..2.
            // Use stable per-report slot IDs (0/1), not Android's arbitrary pointer IDs.
            payload[base + 1] = slot.toByte()
            val maxX = (width - 1).coerceAtLeast(1).toFloat()
            val maxY = (height - 1).coerceAtLeast(1).toFloat()
            val x = ((event.getX(pointerIndex) / maxX) * 32767f).roundToInt().coerceIn(0, 32767)
            val y = ((event.getY(pointerIndex) / maxY) * 32767f).roundToInt().coerceIn(0, 32767)
            payload[base + 2] = (x and 0xFF).toByte()
            payload[base + 3] = ((x shr 8) and 0xFF).toByte()
            payload[base + 4] = (y and 0xFF).toByte()
            payload[base + 5] = ((y shr 8) and 0xFF).toByte()
        }
        payload[12] = indices.size.toByte()
        return server.sendTouchReport(payload)
    }

    private fun sendBleRelease() {
        bleDigitizer?.sendTouchReport(ByteArray(13))
    }

    companion object {
        private const val LONG_PRESS_MS = 480L
        private const val MOVE_THRESHOLD = 3f
        private const val POINTER_SENSITIVITY = 1.4f
    }
}
