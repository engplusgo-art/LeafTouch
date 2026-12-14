package com.leaftouch.app.touch

import android.content.Context
import android.util.Log
import android.view.MotionEvent
import android.view.View
import com.leaftouch.app.hid.BleHidDigitizerServer
import kotlin.math.roundToInt

/**
 * BLE Digitizer-only touch surface.
 * No Classic HID mouse, pointer, scroll, or automatic fallback is registered here.
 */
class TransparentTouchLayer(
    context: Context,
    private val bleDigitizer: BleHidDigitizerServer?
) : View(context) {
    private var bleGesture = false

    init { setBackgroundColor(0x00000000) }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                bleGesture = bleDigitizer != null
                if (bleGesture) sendBleReport(event)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (bleGesture) sendBleReport(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (bleGesture) sendBleReport(event)
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (bleGesture) sendBleReport(event, event.actionIndex)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (bleGesture) sendBleRelease()
                bleGesture = false
                return true
            }
        }
        return true
    }

    /**
     * Report ID 1 payload: two 6-byte contact slots and Contact Count.
     * Each contact: Tip Switch + In Range, Contact Identifier, X(16), Y(16).
     */
    private fun sendBleReport(event: MotionEvent, excludedIndex: Int = -1) {
        val server = bleDigitizer ?: return
        val indices = (0 until event.pointerCount).filter { it != excludedIndex }.take(2)
        val payload = ByteArray(13)
        indices.forEachIndexed { slot, pointerIndex ->
            val base = slot * 6
            payload[base] = 0x03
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
        server.sendTouchReport(payload)
    }

    private fun sendBleRelease() {
        bleDigitizer?.sendTouchReport(ByteArray(13))
    }
}
