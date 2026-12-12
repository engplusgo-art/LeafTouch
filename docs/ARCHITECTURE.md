# LeafTouch architecture

- `MainActivity`: full-screen composition root; video surface below transparent touch overlay.
- `touch/TransparentTouchLayer`: translates single-finger relative movement/click, two-finger scroll, and hold-drag into `HidMousePort` calls.
- `hid/HidMousePort`: narrow interface between gesture interpretation and Bluetooth HID transport.
- `hid/AndroidHidMouse`: first-pass Classic Bluetooth HID Device transport; currently not wired to the activity and not yet lifecycle/permission complete.
- `airplay`: reserved integration point for the UxPlay Android receiver; not implemented in this snapshot.

A relative HID mouse is not an absolute touchscreen and does not provide native multi-touch pinch. Validate HID registration and host connection separately on the BOOX firmware.
