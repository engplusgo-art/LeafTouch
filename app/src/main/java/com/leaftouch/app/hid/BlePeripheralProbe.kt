package com.leaftouch.app.hid

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelUuid
import android.util.Log
import java.util.UUID

/**
 * Hardware-only BLE peripheral probe.
 *
 * It opens a GATT server, exposes a harmless readable test characteristic and
 * advertises a private test service UUID. It does not register or send HID reports.
 */
class BlePeripheralProbe(
    context: Context,
    private val onStatus: (String) -> Unit
) : AutoCloseable {
    companion object {
        private const val TAG = "LeafTouchBLEProbe"
        val SERVICE_UUID: UUID = UUID.fromString("7a1e0001-4f6b-4c2d-9d7a-2b6e6c656166")
        private val INFO_UUID: UUID = UUID.fromString("7a1e0002-4f6b-4c2d-9d7a-2b6e6c656166")
    }

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? = manager.adapter
    private var gattServer: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var advertising = false

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            advertising = true
            report("BLE 广播成功；GATT Server 已启动。可用 iPhone 的 nRF Connect / LightBlue 搜索服务 UUID：${SERVICE_UUID}")
        }

        override fun onStartFailure(errorCode: Int) {
            advertising = false
            report("BLE 广播失败，错误码=$errorCode（GATT Server 已尝试启动）")
        }
    }

    private val gattCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                report("GATT 服务添加失败，status=$status")
                return
            }
            startAdvertising()
        }

        override fun onConnectionStateChange(device: android.bluetooth.BluetoothDevice, status: Int, newState: Int) {
            report("BLE 客户端连接状态：status=$status state=$newState")
        }

        override fun onCharacteristicReadRequest(
            device: android.bluetooth.BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            val value = "LeafTouch BLE peripheral probe".toByteArray(Charsets.UTF_8)
            val response = if (offset <= value.size) value.copyOfRange(offset, value.size) else byteArrayOf()
            try {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, response)
            } catch (security: SecurityException) {
                Log.e(TAG, "GATT read response permission failure", security)
            }
        }
    }

    fun start() {
        try {
            val pm = appContext.packageManager
            val hasLe = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
            val bt = adapter
            if (!hasLe || bt == null) {
                report("设备未报告 BLE 功能")
                return
            }
            if (!bt.isEnabled) {
                report("蓝牙未开启，无法测试 BLE 外设")
                return
            }
            val leAdvertiser = bt.bluetoothLeAdvertiser
            if (leAdvertiser == null) {
                report("系统未提供 BluetoothLeAdvertiser：此固件可能不支持 BLE 外设广播")
                return
            }
            advertiser = leAdvertiser
            report("BLE 能力初检通过；正在打开 GATT Server…")
            val server = manager.openGattServer(appContext, gattCallback)
            if (server == null) {
                report("openGattServer 返回 null：GATT Server 不可用")
                return
            }
            gattServer = server
            val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
            val info = BluetoothGattCharacteristic(
                INFO_UUID,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ
            )
            info.value = "LeafTouch BLE peripheral probe".toByteArray(Charsets.UTF_8)
            service.addCharacteristic(info)
            if (!server.addService(service)) {
                report("GATT Server 已打开，但 addService 未接受测试服务")
            }
        } catch (security: SecurityException) {
            report("BLE 权限不足：${security.message}")
        } catch (t: Throwable) {
            Log.e(TAG, "BLE probe failed", t)
            report("BLE 探测异常：${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun startAdvertising() {
        try {
            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addServiceUuid(ParcelUuid(SERVICE_UUID))
                .build()
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                .setConnectable(true)
                .setTimeout(0)
                .build()
            advertiser?.startAdvertising(settings, data, advertiseCallback)
        } catch (security: SecurityException) {
            report("启动 BLE 广播权限不足：${security.message}")
        } catch (t: Throwable) {
            Log.e(TAG, "Unable to start BLE advertising", t)
            report("启动 BLE 广播异常：${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun report(message: String) {
        Log.i(TAG, message)
        onStatus(message)
    }

    override fun close() {
        try {
            if (advertising) advertiser?.stopAdvertising(advertiseCallback)
            advertising = false
            gattServer?.close()
            gattServer = null
        } catch (security: SecurityException) {
            Log.w(TAG, "BLE probe cleanup permission failure", security)
        }
    }
}
