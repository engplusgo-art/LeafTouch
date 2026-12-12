package com.leaftouch.app.hid

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.util.Log
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Classic Bluetooth HID Device mouse implementation.
 * Requires BLUETOOTH_CONNECT and BLUETOOTH_ADVERTISE runtime grants on Android 12+.
 * The remote host (iPhone) must already be paired and accept the HID connection.
 */
class AndroidHidMouse(context: Context) : HidMousePort, AutoCloseable {
    companion object {
        private const val TAG = "LeafTouchHID"
        private const val REPORT_ID = 0
        private val MOUSE_DESCRIPTOR = byteArrayOf(
            0x05, 0x01, 0x09, 0x02, 0xA1.toByte(), 0x01, 0x09, 0x01, 0xA1.toByte(), 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x05, 0x15, 0x00, 0x25, 0x01, 0x95.toByte(), 0x05,
            0x75, 0x01, 0x81.toByte(), 0x02, 0x95.toByte(), 0x01, 0x75, 0x03, 0x81.toByte(), 0x01,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81.toByte(), 0x25, 0x7F,
            0x75, 0x08, 0x95.toByte(), 0x03, 0x81.toByte(), 0x06, 0xC0.toByte(), 0xC0.toByte()
        )
    }

    private val appContext = context.applicationContext
    private val adapter = BluetoothAdapter.getDefaultAdapter()
    private val preferences = appContext.getSharedPreferences("hid_connection", Context.MODE_PRIVATE)
    private val executor: Executor = Executors.newSingleThreadExecutor()
    @Volatile private var hid: BluetoothHidDevice? = null
    @Volatile private var host: BluetoothDevice? = null

    private fun reconnectRememberedHost(service: BluetoothHidDevice) {
        val address = preferences.getString("last_host_address", null) ?: run {
            Log.w(TAG, "No remembered HID host; waiting for manual iPhone connection")
            return
        }
        try {
            val device = adapter?.getRemoteDevice(address) ?: return
            host = device
            val accepted = service.connect(device)
            Log.i(TAG, "HID reconnect requested for $address: $accepted")
        } catch (t: Throwable) {
            Log.e(TAG, "Unable to reconnect remembered HID host $address", t)
        }
    }
    @Volatile var isRegistered: Boolean = false
        private set
    @Volatile var isConnected: Boolean = false
        private set

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            isRegistered = registered
            Log.i(TAG, "HID registered=$registered")
            // Android reports the host already attached to this HID app here.
            // After process recreation this callback can arrive without a separate
            // onConnectionStateChanged(STATE_CONNECTED); reflect that state or send()
            // will silently discard every input until the user taps the iPhone BT entry.
            if (pluggedDevice != null) {
                host = pluggedDevice
                isConnected = registered
                preferences.edit().putString("last_host_address", pluggedDevice.address).apply()
                Log.i(TAG, "HID app restored with plugged host; connected=$isConnected")
            } else {
                isConnected = false
                if (registered) hid?.let(::reconnectRememberedHost)
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            host = if (state == BluetoothProfile.STATE_CONNECTED) device else host
            isConnected = state == BluetoothProfile.STATE_CONNECTED
            if (isConnected) {
                preferences.edit().putString("last_host_address", device.address).apply()
            }
            Log.i(TAG, "HID connection state=$state device=${device.address}")
        }
    }

    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            hid = proxy as BluetoothHidDevice
            val sdp = BluetoothHidDeviceAppSdpSettings(
                "LeafTouch Mouse", "LeafTouch Bluetooth Mouse", "LeafTouch",
                BluetoothHidDevice.SUBCLASS1_MOUSE, MOUSE_DESCRIPTOR
            )
            try {
                val accepted = hid?.registerApp(sdp, null, null, executor, callback) ?: false
                Log.i(TAG, "HID registerApp accepted=$accepted")
            } catch (security: SecurityException) {
                Log.e(TAG, "Missing Bluetooth permission", security)
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hid = null
                isRegistered = false
                isConnected = false
            }
        }
    }

    init {
        require(adapter != null) { "Bluetooth is not supported on this device" }
        try {
            adapter.getProfileProxy(context.applicationContext, profileListener, BluetoothProfile.HID_DEVICE)
        } catch (security: SecurityException) {
            Log.e(TAG, "Grant Bluetooth permissions before creating HID", security)
        }
    }

    private fun send(buttons: Int = 0, x: Int = 0, y: Int = 0, wheel: Int = 0) {
        val service = hid ?: return
        val device = host ?: return
        if (!isRegistered || !isConnected) return
        val report = byteArrayOf(
            (buttons and 0x1F).toByte(), x.coerceIn(-127, 127).toByte(),
            y.coerceIn(-127, 127).toByte(), wheel.coerceIn(-127, 127).toByte()
        )
        try {
            val accepted = service.sendReport(device, REPORT_ID, report)
            if (!accepted) Log.w(TAG, "HID sendReport rejected")
        } catch (security: SecurityException) {
            Log.e(TAG, "HID sendReport permission failure", security)
        }
    }

    override fun move(dx: Int, dy: Int) {
        var x = dx; var y = dy
        while (x != 0 || y != 0) {
            val sx = x.coerceIn(-127, 127); val sy = y.coerceIn(-127, 127)
            send(x = sx, y = sy); x -= sx; y -= sy
        }
    }

    override fun leftClick() { send(buttons = 1); send() }
    override fun rightClick() { send(buttons = 2); send() }
    override fun buttonDown() { send(buttons = 1) }
    override fun buttonUp() { send() }
    override fun scroll(vertical: Int, horizontal: Int) { send(wheel = vertical) }

    override fun close() {
        try {
            hid?.unregisterApp()
            adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid)
        } catch (security: SecurityException) {
            Log.w(TAG, "Unable to close HID profile without permission", security)
        }
        hid = null; isRegistered = false; isConnected = false
    }
}
