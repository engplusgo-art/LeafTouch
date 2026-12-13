package com.leaftouch.app

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.leaftouch.app.hid.BleHidDigitizerServer
import com.leaftouch.app.hid.HidMousePort
import com.leaftouch.app.touch.TransparentTouchLayer
import dev.aquiles.airplayandroidtv.AirPlayDecoder

/** UI and Surface owner. AirPlay networking lives in AirPlayReceiverService. */
class MainActivity : Activity(), SurfaceHolder.Callback, AirPlayReceiverService.Listener {
    private lateinit var root: FrameLayout
    private lateinit var videoView: SurfaceView
    private lateinit var status: TextView
    private var decoder: AirPlayDecoder? = null
    private var videoSurface: Surface? = null
    private var touchLayer: TransparentTouchLayer? = null
    private var receiver: AirPlayReceiverService? = null
    private var bound = false
    private var videoWidth = 0
    private var videoHeight = 0
    private var bleHid: BleHidDigitizerServer? = null
    private val bleStatusLines = ArrayList<String>()

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            receiver = (binder as? AirPlayReceiverService.LocalBinder)?.service()
            receiver?.setListener(this@MainActivity)
            status.text = "LeafTouch\n等待 iPhone AirPlay…"
            if (hasBluetoothPermissions()) {
                receiver?.initializeHid()
                startBleProbe()
            }
            refreshTouchLayer()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            receiver?.setListener(null)
            receiver = null
            runOnUiThread { showStatus("AirPlay 服务暂时断开") }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)

        root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        videoView = SurfaceView(this)
        videoView.holder.addCallback(this)
        root.addView(videoView, FrameLayout.LayoutParams(-1, -1))
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitVideoToScreen() }
        status = TextView(this).apply {
            text = "LeafTouch\n正在启动 AirPlay 接收服务…"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 18f
            gravity = Gravity.CENTER
            setBackgroundColor(0x66000000)
        }
        root.addView(status, FrameLayout.LayoutParams(-1, -1))
        touchLayer = TransparentTouchLayer(this, HidMousePort.NotConnected, bleHid)
        root.addView(touchLayer, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        startReceiverService()
        requestBluetoothPermissions()
    }

    private fun startReceiverService() {
        val intent = Intent(this, AirPlayReceiverService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
        } catch (t: Throwable) {
            showStatus("无法启动后台接收服务：${t.message}")
            Log.e(TAG, "startForegroundService failed", t)
        }
    }

    override fun onStart() {
        super.onStart()
        bound = bindService(Intent(this, AirPlayReceiverService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
    }

    override fun onStop() {
        receiver?.setListener(null)
        if (bound) {
            runCatching { unbindService(serviceConnection) }
            bound = false
        }
        receiver = null
        super.onStop()
    }

    private fun hasBluetoothPermissions(): Boolean = Build.VERSION.SDK_INT < 31 ||
        (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
         checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED)

    private fun requestBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            val required = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
            val missing = required.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isNotEmpty()) {
                requestPermissions(missing.toTypedArray(), REQUEST_BT)
                return
            }
        }
        initializeHid()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_BT && grantResults.isNotEmpty() &&
            grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            initializeHid()
            startBleProbe()
            refreshTouchLayer()
        }
    }

    private fun initializeHid() {
        receiver?.initializeHid()
        refreshTouchLayer()
    }

    /** Runs only on the isolated experiment branch; does not alter Classic HID mouse reports. */
    private fun startBleProbe() {
        if (bleHid != null) return
        bleStatusLines.clear()
        bleHid = BleHidDigitizerServer(this) { message ->
            runOnUiThread {
                if (bleStatusLines.size >= 9) bleStatusLines.removeAt(0)
                bleStatusLines.add(message)
                showStatus("LeafTouch BLE HID\n" + bleStatusLines.joinToString("\n"))
            }
        }.also { it.start() }
    }

    private fun refreshTouchLayer() {
        if (!::root.isInitialized) return
        touchLayer?.let(root::removeView)
        touchLayer = TransparentTouchLayer(this, receiver?.hidMousePort() ?: HidMousePort.NotConnected, bleHid)
        root.addView(touchLayer, touchLayerLayoutParams())
        fitVideoToScreen()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        videoSurface = holder.surface
        decoder?.release()
        decoder = AirPlayDecoder(holder.surface)
        // The service may have connected before the Surface existed. Reattach to replay
        // the latest codec parameter-set frame into this fresh decoder.
        receiver?.setListener(null)
        receiver?.setListener(this)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        decoder?.release()
        decoder = null
        videoSurface = null
    }

    private fun updateVideoSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        videoWidth = width
        videoHeight = height
        runOnUiThread { fitVideoToScreen() }
    }

    private fun fitVideoToScreen() {
        if (!::root.isInitialized || videoWidth <= 0 || videoHeight <= 0) return
        val aw = root.width
        val ah = root.height
        if (aw <= 0 || ah <= 0) return
        val scale = minOf(aw.toFloat() / videoWidth, ah.toFloat() / videoHeight)
        val w = (videoWidth * scale).toInt().coerceAtLeast(1)
        val h = (videoHeight * scale).toInt().coerceAtLeast(1)
        val lp = videoView.layoutParams as FrameLayout.LayoutParams
        if (lp.width != w || lp.height != h || lp.gravity != Gravity.CENTER) {
            videoView.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        }
        touchLayer?.let { layer ->
            val touchLp = layer.layoutParams as? FrameLayout.LayoutParams
            if (touchLp == null || touchLp.width != w || touchLp.height != h || touchLp.gravity != Gravity.CENTER) {
                layer.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
            }
        }
    }

    private fun touchLayerLayoutParams(): FrameLayout.LayoutParams {
        val videoLp = videoView.layoutParams as? FrameLayout.LayoutParams
        val width = videoLp?.width?.takeIf { it > 0 } ?: -1
        val height = videoLp?.height?.takeIf { it > 0 } ?: -1
        return FrameLayout.LayoutParams(width, height, Gravity.CENTER)
    }

    override fun onVideoData(data: ByteArray, isH265: Boolean, remoteNtpNs: Long) {
        decoder?.onVideoData(data, isH265, remoteNtpNs) { w, h -> updateVideoSize(w, h) }
    }
    override fun onVideoSize(width: Int, height: Int) = updateVideoSize(width, height)
    override fun onConnected() {
        runOnUiThread { status.visibility = View.GONE }
    }
    override fun onDisconnected() {
        decoder?.release()
        decoder = videoSurface?.takeIf { it.isValid }?.let { AirPlayDecoder(it) }
        runOnUiThread { showStatus("LeafTouch\n等待 iPhone AirPlay…") }
    }
    override fun onReceiverError(message: String) {
        runOnUiThread { showStatus(message) }
    }

    private fun showStatus(message: String) {
        if (!::status.isInitialized) return
        status.text = message
        status.visibility = View.VISIBLE
    }

    override fun onDestroy() {
        receiver?.setListener(null)
        bleHid?.close()
        bleHid = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "LeafTouch"
        private const val REQUEST_BT = 4102
    }
}
