package com.leaftouch.app.hid

import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Experimental standard HOGP server. Touch reports are supplied by TransparentTouchLayer. */
class BleHidDigitizerServer(context: Context, private val onStatus: (String) -> Unit) : AutoCloseable {
    companion object {
        private const val TAG = "LeafTouchBLEHID"
        private val HID = UUID.fromString("00001812-0000-1000-8000-00805f9b34fb")
        private val HID_INFO = UUID.fromString("00002a4a-0000-1000-8000-00805f9b34fb")
        private val REPORT_MAP = UUID.fromString("00002a4b-0000-1000-8000-00805f9b34fb")
        private val CONTROL = UUID.fromString("00002a4c-0000-1000-8000-00805f9b34fb")
        private val REPORT = UUID.fromString("00002a4d-0000-1000-8000-00805f9b34fb")
        private val PROTOCOL = UUID.fromString("00002a4e-0000-1000-8000-00805f9b34fb")
        private val BATTERY = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
        private val BATTERY_LEVEL = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
        private val DEVICE_INFO = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
        private val MANUFACTURER = UUID.fromString("00002a29-0000-1000-8000-00805f9b34fb")
        private val MODEL = UUID.fromString("00002a24-0000-1000-8000-00805f9b34fb")
        private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private val REPORT_REF = UUID.fromString("00002908-0000-1000-8000-00805f9b34fb")
        // Composite HOGP map: relative mouse (Report ID 1) plus two-contact
        // absolute Digitizer (Report ID 2). The report-reference descriptor on
        // each Report characteristic identifies the corresponding report ID.
        private val REPORT_MAP_BYTES = byteArrayOf(
            // Mouse: 3 buttons, padding, relative X/Y.
            0x05,0x01,0x09,0x02,0xA1.toByte(),0x01,0x85.toByte(),0x01,
            0x09,0x01,0xA1.toByte(),0x00,0x05,0x09,0x19,0x01,0x29,0x03,
            0x15,0x00,0x25,0x01,0x95.toByte(),0x03,0x75,0x01,0x81.toByte(),0x02,
            0x95.toByte(),0x01,0x75,0x05,0x81.toByte(),0x03,
            0x05,0x01,0x09,0x30,0x09,0x31,0x09,0x38,0x15,0x81.toByte(),0x25,0x7F,
            0x75,0x08,0x95.toByte(),0x03,0x81.toByte(),0x06,0xC0.toByte(),0xC0.toByte(),
            // Absolute two-contact Digitizer, Report ID 2.
            0x05,0x0D,0x09,0x04,0xA1.toByte(),0x01,0x85.toByte(),0x02,
            0x05,0x0D,0x09,0x22,0xA1.toByte(),0x02,
            0x09,0x42,0x15,0x00,0x25,0x01,0x75,0x01,0x95.toByte(),0x01,0x81.toByte(),0x02,
            0x09,0x32,0x15,0x00,0x25,0x01,0x75,0x01,0x95.toByte(),0x01,0x81.toByte(),0x02,
            0x75,0x06,0x95.toByte(),0x01,0x81.toByte(),0x03,
            0x09,0x51,0x75,0x08,0x95.toByte(),0x01,0x15,0x00,0x26,0xFF.toByte(),0x00,0x81.toByte(),0x02,
            0x05,0x01,0x09,0x30,0x15,0x00,0x26,0x10,0x27,0x75,0x10,0x95.toByte(),0x01,0x81.toByte(),0x02,
            0x09,0x31,0x81.toByte(),0x02,0xC0.toByte(),
            0x05,0x0D,0x09,0x22,0xA1.toByte(),0x02,
            0x09,0x42,0x15,0x00,0x25,0x01,0x75,0x01,0x95.toByte(),0x01,0x81.toByte(),0x02,
            0x09,0x32,0x15,0x00,0x25,0x01,0x75,0x01,0x95.toByte(),0x01,0x81.toByte(),0x02,
            0x75,0x06,0x95.toByte(),0x01,0x81.toByte(),0x03,
            0x09,0x51,0x75,0x08,0x95.toByte(),0x01,0x15,0x00,0x26,0xFF.toByte(),0x00,0x81.toByte(),0x02,
            0x05,0x01,0x09,0x30,0x15,0x00,0x26,0x10,0x27,0x75,0x10,0x95.toByte(),0x01,0x81.toByte(),0x02,
            0x09,0x31,0x81.toByte(),0x02,0xC0.toByte(),
            0x05,0x0D,0x09,0x54,0x15,0x00,0x25,0x02,0x75,0x08,0x95.toByte(),0x01,0x81.toByte(),0x02,
            0x85.toByte(),0x03,0x09,0x55,0x15,0x00,0x25,0x02,0x75,0x08,0x95.toByte(),0x01,0xB1.toByte(),0x02,
            0xC0.toByte()
        )
    }

    private val app = context.applicationContext
    private val manager = app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter = manager.adapter
    private var server: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var advertising = false
    private var services = ArrayDeque<BluetoothGattService>()
    private var touchReportChar: BluetoothGattCharacteristic? = null
    private var mouseReportChar: BluetoothGattCharacteristic? = null
    private val touchSubscribers = ConcurrentHashMap.newKeySet<String>()
    private val mouseSubscribers = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var reportsAttempted = 0L
    @Volatile private var reportsAccepted = 0L
    @Volatile private var reportsWithoutSubscriber = 0L
    @Volatile private var notificationsCompleted = 0L

    private val advCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settings: AdvertiseSettings) {
            advertising = true
            status("广播回调成功：connectable=true，timeout=0（持续广播）")
            status("HID 0x1812、电池 0x180F、设备信息 0x180A 已完成注册")
        }
        override fun onStartFailure(errorCode: Int) {
            advertising = false
            status("广播失败：errorCode=" + errorCode)
        }
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(statusCode: Int, service: BluetoothGattService) {
            val result = if (statusCode == BluetoothGatt.GATT_SUCCESS) "SUCCESS" else "FAILED"
            status("GATT 服务添加 " + result + "：uuid=" + service.uuid + " status=" + statusCode)
            if (statusCode == BluetoothGatt.GATT_SUCCESS) addNextService()
            else status("停止后续服务注册；未启动广播")
        }
        override fun onConnectionStateChange(device: BluetoothDevice, statusCode: Int, newState: Int) {
            if (newState != BluetoothProfile.STATE_CONNECTED) {
                touchSubscribers.remove(device.address)
                mouseSubscribers.remove(device.address)
            }
            val stateName = when (newState) {
                BluetoothProfile.STATE_CONNECTED -> "CONNECTED"
                BluetoothProfile.STATE_CONNECTING -> "CONNECTING"
                BluetoothProfile.STATE_DISCONNECTING -> "DISCONNECTING"
                BluetoothProfile.STATE_DISCONNECTED -> "DISCONNECTED"
                else -> "UNKNOWN"
            }
            val statusName = when (statusCode) {
                BluetoothGatt.GATT_SUCCESS -> "GATT_SUCCESS"
                8 -> "GATT_CONN_TIMEOUT"
                19 -> "GATT_CONN_TERMINATE_PEER_USER"
                22 -> "GATT_CONN_TERMINATE_LOCAL_HOST"
                34 -> "GATT_CONN_LMP_TIMEOUT"
                62 -> "GATT_CONN_FAIL_ESTABLISH"
                else -> "GATT_STATUS_" + statusCode
            }
            status("连接回调：" + stateName + "；status=" + statusCode + "(" + statusName + ")")
        }
        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            status("MTU 协商结果：" + mtu)
        }
        override fun onNotificationSent(device: BluetoothDevice, statusCode: Int) {
            notificationsCompleted++
            // Avoid flooding the single-line status view and hiding DOWN/MOVE/UP diagnostics.
            if (statusCode != BluetoothGatt.GATT_SUCCESS || notificationsCompleted == 1L ||
                notificationsCompleted % 30L == 0L) {
                status("HID 通知完成：count=" + notificationsCompleted +
                    " status=" + statusCode +
                    (if (statusCode == BluetoothGatt.GATT_SUCCESS) "(GATT_SUCCESS)" else "(FAILED)") +
                    "；device=" + device.address)
            }
        }
        override fun onDescriptorReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor
        ) {
            val value = descriptor.value ?: byteArrayOf()
            val valid = offset in 0..value.size
            status("描述符读取：" + descriptor.uuid + "，属性=" + descriptor.characteristic?.uuid + "，offset=" + offset)
            respond(device, requestId,
                if (valid) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_INVALID_OFFSET,
                offset, if (valid) value.copyOfRange(offset, value.size) else byteArrayOf())
        }
        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray
        ) {
            var result = BluetoothGatt.GATT_SUCCESS
            if (descriptor.uuid == CCCD && descriptor.characteristic?.uuid == REPORT) {
                val reportId = descriptor.characteristic?.getDescriptor(REPORT_REF)?.value
                    ?.firstOrNull()?.toInt()?.and(0xFF)
                val enabled = value.contentEquals(byteArrayOf(1,0))
                when (reportId) {
                    1 -> if (enabled) mouseSubscribers.add(device.address) else mouseSubscribers.remove(device.address)
                    2 -> if (enabled) touchSubscribers.add(device.address) else touchSubscribers.remove(device.address)
                    else -> result = BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
                }
                descriptor.value = value
                status("HID Report CCCD：ID=" + reportId + " enabled=" + enabled +
                    "；mouseSubscribers=" + mouseSubscribers.size +
                    " touchSubscribers=" + touchSubscribers.size)
            } else {
                result = BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
                status("收到不支持的描述符写入：" + descriptor.uuid)
            }
            if (responseNeeded) respond(device, requestId, result, offset, value)
        }
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic
        ) {
            val value = characteristic.value ?: byteArrayOf()
            val valid = offset in 0..value.size
            status("特征读取：" + characteristic.uuid + "，offset=" + offset + "，长度=" + value.size)
            respond(device, requestId, if (valid) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_INVALID_OFFSET,
                offset, if (valid) value.copyOfRange(offset, value.size) else byteArrayOf())
        }
        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray
        ) {
            status("特征写入：" + characteristic.uuid + "，长度=" + value.size + "，responseNeeded=" + responseNeeded)
            val result = when (characteristic.uuid) {
                CONTROL -> { status("iPhone 写入 HID Control Point"); BluetoothGatt.GATT_SUCCESS }
                PROTOCOL -> {
                    characteristic.value = value
                    status(if (value.firstOrNull()?.toInt() == 0) "iPhone 请求 Boot Protocol" else "iPhone 使用 Report Protocol")
                    BluetoothGatt.GATT_SUCCESS
                }
                else -> BluetoothGatt.GATT_WRITE_NOT_PERMITTED
            }
            if (responseNeeded) respond(device, requestId, result, offset, value)
        }
    }

    fun start() {
        try {
            if (!app.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) || adapter == null) {
                status("设备未报告 BLE 功能"); return
            }
            if (!adapter.isEnabled) { status("蓝牙未开启"); return }
            advertiser = adapter.bluetoothLeAdvertiser
            if (advertiser == null) { status("系统未提供 BLE Advertiser"); return }
            server = manager.openGattServer(app, callback)
            if (server == null) { status("openGattServer 返回 null"); return }
            services = ArrayDeque(makeServices())
            status("开始注册 HID 0x1812、电池 0x180F、设备信息 0x180A")
            addNextService()
        } catch (e: SecurityException) {
            status("BLE 权限不足：" + e.message)
        } catch (t: Throwable) {
            Log.e(TAG, "HOGP start failed", t); status("BLE HID 启动异常：" + t.javaClass.simpleName + ": " + t.message)
        }
    }

    private fun makeServices(): List<BluetoothGattService> {
        val hid = BluetoothGattService(HID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        hid.addCharacteristic(readChar(HID_INFO, byteArrayOf(0x11,0x01,0x00,0x02)))
        hid.addCharacteristic(readChar(REPORT_MAP, REPORT_MAP_BYTES))
        hid.addCharacteristic(BluetoothGattCharacteristic(CONTROL,
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE, BluetoothGattCharacteristic.PERMISSION_WRITE))
        fun inputReport(reportId: Int, initialValue: ByteArray): BluetoothGattCharacteristic {
            return BluetoothGattCharacteristic(REPORT,
                BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ).apply {
                value = initialValue
                addDescriptor(BluetoothGattDescriptor(CCCD,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
                addDescriptor(BluetoothGattDescriptor(REPORT_REF, BluetoothGattDescriptor.PERMISSION_READ).apply {
                    value = byteArrayOf(reportId.toByte(), 1) // Report ID, Input report
                })
            }
        }
        val mouseInput = inputReport(1, ByteArray(4))
        val touchInput = inputReport(2, ByteArray(13))
        val contactCountMaximum = BluetoothGattCharacteristic(
            REPORT, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ
        ).apply {
            value = byteArrayOf(2)
            addDescriptor(BluetoothGattDescriptor(REPORT_REF, BluetoothGattDescriptor.PERMISSION_READ).apply {
                value = byteArrayOf(3, 3) // Report ID 3, Feature report
            })
        }
        // Same standard Report characteristic UUID; Report Reference distinguishes IDs and report types.
        hid.addCharacteristic(mouseInput)
        hid.addCharacteristic(touchInput)
        hid.addCharacteristic(contactCountMaximum)
        mouseReportChar = mouseInput
        touchReportChar = touchInput
        hid.addCharacteristic(BluetoothGattCharacteristic(PROTOCOL,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE).apply {
            value = byteArrayOf(1)
        })

        val battery = BluetoothGattService(BATTERY, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        battery.addCharacteristic(readChar(BATTERY_LEVEL, byteArrayOf(100)))
        val deviceInfo = BluetoothGattService(DEVICE_INFO, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        deviceInfo.addCharacteristic(readChar(MANUFACTURER, "LeafTouch".toByteArray()))
        deviceInfo.addCharacteristic(readChar(MODEL, "Leaf 5".toByteArray()))
        return listOf(hid, battery, deviceInfo)
    }

    private fun readChar(uuid: UUID, value: ByteArray) = BluetoothGattCharacteristic(
        uuid, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ
    ).apply { this.value = value }

    private fun addNextService() {
        val next = services.removeFirstOrNull()
        if (next == null) { startAdvertising(); return }
        val accepted = server?.addService(next) == true
        status("提交 GATT 服务注册：" + next.uuid + "；accepted=" + accepted)
        if (!accepted) status("系统未接受 GATT 服务：" + next.uuid)
    }

    private fun startAdvertising() {
        try {
            val data = AdvertiseData.Builder().setIncludeDeviceName(true).addServiceUuid(ParcelUuid(HID)).build()
            val settings = AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM).setConnectable(true).setTimeout(0).build()
            advertiser?.startAdvertising(settings, data, advCallback)
        } catch (e: SecurityException) { status("HID 广播权限不足：" + e.message) }
        catch (t: Throwable) { Log.e(TAG, "advertise failed", t); status("HID 广播异常：" + t.message) }
    }

    /** Emits throttled diagnostics from the Android touch surface. */
    fun noteTouchInput(message: String) {
        status("触摸层：" + message)
    }

    /** Sends the 13-byte input payload without the Report ID. */
    fun sendTouchReport(payload: ByteArray): Boolean {
        if (payload.size != 13) {
            status("Digitizer 报告长度错误：" + payload.size + "，预期 13")
            return false
        }
        if (touchSubscribers.isEmpty()) {
            reportsWithoutSubscriber++
            if (reportsWithoutSubscriber == 1L || reportsWithoutSubscriber % 30L == 0L) {
                status("触摸事件已到达，但 iPhone 尚未订阅 Digitizer Report ID 2")
            }
            return false
        }
        val characteristic = touchReportChar ?: return false
        characteristic.value = payload
        var sent = false
        for (address in touchSubscribers.toList()) {
            reportsAttempted++
            try {
                val device = adapter?.getRemoteDevice(address) ?: continue
                // API 33+ accepts an immutable value per notification. Avoid mutating the
                // shared characteristic while multiple touch reports are queued.
                val ok = if (Build.VERSION.SDK_INT >= 33) {
                    server?.notifyCharacteristicChanged(device, characteristic, false, payload.copyOf()) ==
                        BluetoothStatusCodes.SUCCESS
                } else {
                    characteristic.value = payload.copyOf()
                    @Suppress("DEPRECATION")
                    server?.notifyCharacteristicChanged(device, characteristic, false) == true
                }
                if (ok) reportsAccepted++
                sent = sent || ok
            } catch (t: Throwable) {
                Log.w(TAG, "HID notification failed", t)
                status("Digitizer 通知异常：" + t.javaClass.simpleName + ": " + t.message)
            }
        }
        if (reportsAttempted == 1L || reportsAttempted % 20L == 0L || !sent) {
            status("Digitizer 报告发送：attempt=" + reportsAttempted +
                " accepted=" + reportsAccepted + " subscribers=" + touchSubscribers.size +
                " payload=" + payload.joinToString(" ") { "%02X".format(it) } +
                " acceptedNow=" + sent)
        }
        return sent
    }

    private fun respond(device: BluetoothDevice, id: Int, result: Int, offset: Int, value: ByteArray) {
        try { server?.sendResponse(device, id, result, offset, value) }
        catch (e: SecurityException) { Log.e(TAG, "GATT response permission failure", e) }
    }
    private fun status(message: String) {
        val elapsed = SystemClock.elapsedRealtime() / 1000
        val line = "t+" + elapsed + "s " + message
        Log.i(TAG, line)
        onStatus(line)
    }

    override fun close() {
        try {
            if (advertising) advertiser?.stopAdvertising(advCallback)
            advertising = false; touchSubscribers.clear(); mouseSubscribers.clear(); server?.close(); server = null
        } catch (e: SecurityException) { Log.w(TAG, "BLE HID cleanup permission failure", e) }
    }
}
