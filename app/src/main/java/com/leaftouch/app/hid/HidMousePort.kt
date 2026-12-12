package com.leaftouch.app.hid

/** Adapter boundary for Android BluetoothHidDevice. Implement registration and report sending here. */
interface HidMousePort {
    fun move(dx: Int, dy: Int)
    fun leftClick()
    fun rightClick()
    fun scroll(vertical: Int, horizontal: Int = 0)
    fun buttonDown()
    fun buttonUp()

    data object NotConnected : HidMousePort {
        override fun move(dx: Int, dy: Int) = Unit
        override fun leftClick() = Unit
        override fun rightClick() = Unit
        override fun scroll(vertical: Int, horizontal: Int) = Unit
        override fun buttonDown() = Unit
        override fun buttonUp() = Unit
    }
}
