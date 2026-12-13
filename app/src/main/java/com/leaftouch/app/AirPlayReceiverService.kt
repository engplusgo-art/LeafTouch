package com.leaftouch.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.leaftouch.app.hid.AndroidHidMouse
import com.leaftouch.app.hid.HidMousePort
import dev.aquiles.airplayandroidtv.*

/**
 * Owns the AirPlay socket, mDNS advertisement and audio pipeline independently
 * from the Activity/Surface lifecycle.
 */
class AirPlayReceiverService : Service(), AirPlayCallback {
    interface Listener {
        fun onVideoData(data: ByteArray, isH265: Boolean, remoteNtpNs: Long)
        fun onVideoSize(width: Int, height: Int)
        fun onConnected()
        fun onDisconnected()
        fun onReceiverError(message: String)
    }

    inner class LocalBinder : Binder() {
        fun service(): AirPlayReceiverService = this@AirPlayReceiverService
    }

    private val binder = LocalBinder()
    @Volatile private var listener: Listener? = null
    @Volatile private var started = false
    @Volatile private var startupError: String? = null
    private var nsd: AirPlayNsdService? = null
    private var audio: AirPlayAudioPlayer? = null
    @Volatile private var hidMouse: AndroidHidMouse? = null
    @Volatile private var airPlayConnected = false

    // Keep Bluetooth HID paired/connected, but expose input only during an AirPlay session.
    private val gatedHidPort = object : HidMousePort {
        override fun move(dx: Int, dy: Int) { if (airPlayConnected) hidMouse?.move(dx, dy) }
        override fun leftClick() { if (airPlayConnected) hidMouse?.leftClick() }
        override fun rightClick() { if (airPlayConnected) hidMouse?.rightClick() }
        override fun scroll(vertical: Int, horizontal: Int) {
            if (airPlayConnected) hidMouse?.scroll(vertical, horizontal)
        }
        override fun buttonDown() { if (airPlayConnected) hidMouse?.buttonDown() }
        override fun buttonUp() { if (airPlayConnected) hidMouse?.buttonUp() }
    }
    private var lastCodecConfig: Pair<ByteArray, Boolean>? = null
    private val receiverName by lazy { "LeafTouch-" + Build.MODEL }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureReceiverStarted()
        return START_STICKY
    }

    @Synchronized
    private fun ensureReceiverStarted() {
        if (started) return
        try {
            val mac = DeviceIdentity.resolveHardwareAddress(this)
            val metrics = resources.displayMetrics
            val ok = AirPlayBridge.nativeStart(
                7000, receiverName, mac, metrics.widthPixels, metrics.heightPixels, this
            )
            if (!ok) {
                startupError = "AirPlay 接收端启动失败（端口或网络服务初始化失败）"
                notifyError(startupError!!)
                return
            }
            nsd = AirPlayNsdService(this, receiverName, mac, AirPlayBridge.nativeGetPort()).also { it.register() }
            started = true
            startupError = null
            Log.i(TAG, "AirPlay receiver service started")
        } catch (t: Throwable) {
            startupError = "AirPlay 启动失败：${t.message ?: t.javaClass.simpleName}"
            Log.e(TAG, startupError!!, t)
            notifyError(startupError!!)
        }
    }

    @Synchronized
    fun initializeHid() {
        if (hidMouse != null) return
        try {
            hidMouse = AndroidHidMouse(applicationContext)
            Log.i(TAG, "Bluetooth HID initialized in foreground service")
        } catch (t: Throwable) {
            Log.e(TAG, "Bluetooth HID initialization failed", t)
        }
    }

    fun hidMousePort(): HidMousePort = gatedHidPort

    fun setListener(newListener: Listener?) {
        listener = newListener
        if (newListener != null) {
            startupError?.let(newListener::onReceiverError)
            lastCodecConfig?.let { (data, h265) -> newListener.onVideoData(data, h265, 0L) }
        }
    }

    private fun notifyError(message: String) {
        listener?.onReceiverError(message)
    }

    override fun onVideoData(data: ByteArray, isH265: Boolean, remoteNtpNs: Long) {
        if (containsCodecConfig(data, isH265)) lastCodecConfig = data.copyOf() to isH265
        listener?.onVideoData(data, isH265, remoteNtpNs)
    }

    private fun containsCodecConfig(data: ByteArray, h265: Boolean): Boolean {
        var i = 0
        while (i + 4 < data.size) {
            var start = -1
            var prefix = 0
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
                if (data[i + 2] == 1.toByte()) { start = i + 3; prefix = 3 }
                else if (i + 3 < data.size && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) {
                    start = i + 4; prefix = 4
                }
            }
            if (start >= 0 && start < data.size) {
                val b = data[start].toInt() and 0xFF
                val type = if (h265) (b ushr 1) and 0x3F else b and 0x1F
                if ((!h265 && (type == 7 || type == 8)) ||
                    (h265 && (type == 32 || type == 33 || type == 34))) return true
                i = start + 1
            } else i++
        }
        return false
    }

    override fun onVideoSize(width: Int, height: Int) { listener?.onVideoSize(width, height) }
    override fun onAudioFormat(compressionType: Int, samplesPerFrame: Int) {
        AvSync.reset()
        audio?.release()
        audio = AirPlayAudioPlayer().also { it.configure(compressionType, samplesPerFrame) }
    }
    override fun onAudioData(data: ByteArray, remoteNtpNs: Long) { audio?.process(data, remoteNtpNs) }
    override fun onAudioFlush() { audio?.flush() }
    override fun onConnected() {
        // Enable touch only while the AirPlay session is active.
        airPlayConnected = true
        Log.i(TAG, "AirPlay connected; HID touch gate enabled")
        // A reconnect may begin with inter frames. Re-send the most recent SPS/PPS
        // (or VPS/SPS/PPS) so a decoder recreated after disconnect can initialize.
        lastCodecConfig?.let { (data, h265) -> listener?.onVideoData(data, h265, 0L) }
        listener?.onConnected()
    }
    override fun onDisconnected() {
        // Close the gate first, then release any held mouse button directly.
        airPlayConnected = false
        hidMouse?.buttonUp()
        Log.i(TAG, "AirPlay disconnected; HID touch gate disabled")
        AvSync.reset()
        audio?.release()
        audio = null
        listener?.onDisconnected()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        airPlayConnected = false
        hidMouse?.buttonUp()
        listener = null
        audio?.release()
        audio = null
        hidMouse?.close()
        hidMouse = null
        runCatching { nsd?.unregister() }
        nsd = null
        if (started) runCatching { AirPlayBridge.nativeStop() }
        started = false
        Log.i(TAG, "AirPlay receiver service destroyed")
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "LeafTouch AirPlay", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "保持 AirPlay 接收服务运行" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("LeafTouch 正在运行")
                .setContentText("AirPlay 接收服务保持运行中")
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("LeafTouch 正在运行")
                .setContentText("AirPlay 接收服务保持运行中")
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        }
    }

    companion object {
        private const val TAG = "LeafTouchService"
        private const val CHANNEL_ID = "leaftouch_airplay"
        private const val NOTIFICATION_ID = 7001
    }
}
