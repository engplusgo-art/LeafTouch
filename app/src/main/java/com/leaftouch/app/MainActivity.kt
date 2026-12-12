package com.leaftouch.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.leaftouch.app.hid.AndroidHidMouse
import com.leaftouch.app.hid.HidMousePort
import com.leaftouch.app.touch.TransparentTouchLayer
import dev.aquiles.airplayandroidtv.*

/** AirPlay video surface with aspect-fit scaling and a transparent touch overlay. */
class MainActivity : Activity(), SurfaceHolder.Callback, AirPlayCallback {
    private lateinit var root: FrameLayout
    private lateinit var videoView: SurfaceView
    private lateinit var status: TextView
    private var decoder: AirPlayDecoder? = null
    private var audio: AirPlayAudioPlayer? = null
    private var nsd: AirPlayNsdService? = null
    private var hid: AndroidHidMouse? = null
    private var touchLayer: TransparentTouchLayer? = null
    private var started = false
    private var videoWidth = 0
    private var videoHeight = 0
    private val receiverName by lazy { "LeafTouch-" + Build.MODEL }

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
            text = "LeafTouch\n等待 iPhone AirPlay…"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 18f
            gravity = Gravity.CENTER
            setBackgroundColor(0x66000000)
        }
        root.addView(status, FrameLayout.LayoutParams(-1, -1))
        touchLayer = TransparentTouchLayer(this, HidMousePort.NotConnected)
        root.addView(touchLayer, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        requestBluetoothPermissions()
    }

    /** Letterbox the decoded frame: preserve its aspect ratio and never stretch/crop it. */
    private fun updateVideoSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        videoWidth = width
        videoHeight = height
        runOnUiThread { fitVideoToScreen() }
    }

    private fun fitVideoToScreen() {
        if (!::root.isInitialized || !::videoView.isInitialized ||
            videoWidth <= 0 || videoHeight <= 0) return
        val availableWidth = root.width
        val availableHeight = root.height
        if (availableWidth <= 0 || availableHeight <= 0) return

        val scale = minOf(
            availableWidth.toFloat() / videoWidth,
            availableHeight.toFloat() / videoHeight
        )
        val fittedWidth = (videoWidth * scale).toInt().coerceAtLeast(1)
        val fittedHeight = (videoHeight * scale).toInt().coerceAtLeast(1)
        val current = videoView.layoutParams as FrameLayout.LayoutParams
        if (current.width != fittedWidth || current.height != fittedHeight ||
            current.gravity != Gravity.CENTER) {
            videoView.layoutParams = FrameLayout.LayoutParams(
                fittedWidth, fittedHeight, Gravity.CENTER
            )
        }
    }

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
            grantResults.all { it == PackageManager.PERMISSION_GRANTED }) initializeHid()
    }

    private fun initializeHid() {
        runCatching {
            hid?.close()
            hid = AndroidHidMouse(this)
            touchLayer?.let(root::removeView)
            touchLayer = TransparentTouchLayer(this, hid!!)
            root.addView(touchLayer, FrameLayout.LayoutParams(-1, -1))
        }.onFailure {
            Log.e(TAG, "Bluetooth HID setup failed", it)
            status.text = "AirPlay 待机中\n蓝牙 HID 初始化失败：${it.message}"
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        decoder = AirPlayDecoder(holder.surface)
        startReceiver()
    }

    private fun startReceiver() {
        if (started) return
        try {
            val mac = DeviceIdentity.resolveHardwareAddress(this)
            val metrics = resources.displayMetrics
            val ok = AirPlayBridge.nativeStart(7000, receiverName, mac, metrics.widthPixels, metrics.heightPixels, this)
            if (!ok) {
                status.text = "AirPlay 启动失败，请检查网络"
                return
            }
            nsd = AirPlayNsdService(this, receiverName, mac, AirPlayBridge.nativeGetPort()).also { it.register() }
            started = true
        } catch (e: Throwable) {
            Log.e(TAG, "AirPlay startup failed", e)
            status.text = "AirPlay 启动失败：${e.message}"
        }
    }

    private fun stopReceiver() {
        if (!started) return
        runCatching { nsd?.unregister() }
        nsd = null
        runCatching { AirPlayBridge.nativeStop() }
        started = false
    }

    override fun onVideoData(data: ByteArray, isH265: Boolean, remoteNtpNs: Long) {
        decoder?.onVideoData(data, isH265, remoteNtpNs) { width, height ->
            updateVideoSize(width, height)
        }
    }
    override fun onVideoSize(width: Int, height: Int) = updateVideoSize(width, height)
    override fun onAudioFormat(compressionType: Int, samplesPerFrame: Int) {
        AvSync.reset()
        audio?.release()
        audio = AirPlayAudioPlayer().also { it.configure(compressionType, samplesPerFrame) }
    }
    override fun onAudioData(data: ByteArray, remoteNtpNs: Long) { audio?.process(data, remoteNtpNs) }
    override fun onAudioFlush() { audio?.flush() }
    override fun onConnected() { runOnUiThread { status.visibility = View.GONE } }
    override fun onDisconnected() {
        AvSync.reset()
        audio?.release()
        audio = null
        runOnUiThread {
            status.text = "LeafTouch\n等待 iPhone AirPlay…"
            status.visibility = View.VISIBLE
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // The Activity's SurfaceView can be destroyed when the app is backgrounded.
        // Keep the AirPlay socket and mDNS advertisement alive so the iPhone session
        // is not torn down; video frames are simply ignored until a new Surface exists.
        decoder?.release()
        decoder = null
    }

    override fun onDestroy() {
        stopReceiver()
        audio?.release()
        hid?.close()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "LeafTouch"
        private const val REQUEST_BT = 4102
    }
}
