package com.leaftouch.app

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.leaftouch.app.hid.HidMousePort
import com.leaftouch.app.touch.TransparentTouchLayer

/** Full-screen composition root. AirPlay SurfaceView/TextureView will be inserted below touchLayer. */
class MainActivity : Activity() {
    private val hid: HidMousePort = HidMousePort.NotConnected

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF101010.toInt()) }
        val placeholder = TextView(this).apply {
            text = "LeafTouch\nAirPlay 接收画面将在此显示\n\n蓝牙 HID：尚未连接"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 18f
            gravity = android.view.Gravity.CENTER
        }
        root.addView(placeholder, FrameLayout.LayoutParams(-1, -1))
        // Transparent input layer sits above the eventual AirPlay video surface.
        root.addView(TransparentTouchLayer(this, hid), FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
    }
}
