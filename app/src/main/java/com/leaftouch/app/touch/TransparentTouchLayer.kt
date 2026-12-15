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
    private var moveReportCount = 0

    init { setBackgroundColor(0x00000000) }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                bleGesture = bleDigitizer != null
                if (bleGesture) sendBleReport(event, trace = "DOWN")
                else Log.w("LeafTouchTouch", "DOWN received but BLE Digitizer is null")
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (bleGesture) sendBleReport(event, trace = "POINTER_DOWN")
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (bleGesture) {
                    moveReportCount++
                    sendBleReport(event, trace = if (moveReportCount % 15 == 0) "MOVE" else null)
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (bleGesture) sendBleReport(event, liftedIndex = event.actionIndex, trace = "POINTER_UP")
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (bleGesture) {
                    if (event.actionMasked == MotionEvent.ACTION_UP) sendBleReport(event, liftedIndex = 0, trace = "UP")
                    else sendBleRelease("CANCEL")
                }
                bleGesture = false
                return true
            }
        }
        return true
    }

    /**
     * Report ID 2 payload: two 6-byte contact slots and Contact Count.
     * Each contact: Tip Switch, 7-bit padding, Contact Identifier, X(16), Y(16).
     */
    private fun sendBleReport(event: MotionEvent, liftedIndex: Int = -1, trace: String? = null) {
        val server = bleDigitizer ?: return
        val indices = (0 until event.pointerCount).take(2)
        val payload = ByteArray(13)
        indices.forEachIndexed { slot, pointerIndex ->
            val base = slot * 6
            payload[base] = if (pointerIndex == liftedIndex) 0x00 else 0x01
            payload[base + 1] = event.getPointerId(pointerIndex).coerceIn(0, 255).toByte()
            val maxX = (width - 1).coerceAtLeast(1).toFloat()
            val maxY = (height - 1).coerceAtLeast(1).toFloat()
            val x = ((event.getX(pointerIndex) / maxX) * 10000f).roundToInt().coerceIn(0, 10000)
            val y = ((event.getY(pointerIndex) / maxY) * 10000f).roundToInt().coerceIn(0, 10000)
            payload[base + 2] = (x and 0xFF).toByte()
            payload[base + 3] = ((x shr 8) and 0xFF).toByte()
            payload[base + 4] = (y and 0xFF).toByte()
            payload[base + 5] = ((y shr 8) and 0xFF).toByte()
        }
        // Contact Count counts only contacts whose Tip Switch is active.
        // A lifted pointer remains in its final slot for this report, but must not
        // be included in Contact Count (including the final ACTION_UP report).
        val activeContactCount = indices.count { it != liftedIndex }
        payload[12] = activeContactCount.toByte()
        val accepted = server.sendTouchReport(payload)
        if (trace != null) {
            val points = indices.joinToString(";") { index ->
                "id=" + event.getPointerId(index) + " x=" + event.getX(index).roundToInt() + " y=" + event.getY(index).roundToInt()
            }
            server.noteTouchInput(trace + " pointers=" + indices.size + " view=" + width + "x" + height + " " + points + " notifyAccepted=" + accepted)
        }
    }

    private fun sendBleRelease(reason: String) {
        val payload = ByteArray(13)
        val accepted = bleDigitizer?.sendTouchReport(payload) ?: false
        bleDigitizer?.noteTouchInput(reason + " release notifyAccepted=" + accepted)
    }
}
