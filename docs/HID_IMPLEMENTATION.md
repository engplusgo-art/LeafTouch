# HID implementation notes (development snapshot)

## Included

`app/src/main/java/com/leaftouch/app/hid/AndroidHidMouse.kt` is a first-pass Android Classic Bluetooth HID Device implementation:

- Requests the `BluetoothProfile.HID_DEVICE` proxy.
- Registers a mouse SDP descriptor (5 buttons, relative X/Y, vertical wheel).
- Tracks app registration and host connection separately.
- Sends relative mouse reports and splits large X/Y deltas into signed 8-bit reports.

## Not yet wired / not verified

- `MainActivity` still uses `HidMousePort.NotConnected`; runtime permission UI and a foreground-service owner are not wired.
- Pairing/host selection and reconnect handling are not implemented.
- Horizontal scroll is currently ignored by the simple descriptor.
- This code has not been compiled or tested on BOOX Leaf 5. Bluetooth HID APIs and OEM firmware behavior must be validated on-device.

## Android 12+

Before calling `getProfileProxy`, `registerApp`, `sendReport`, or profile close operations, request and verify `BLUETOOTH_CONNECT` and `BLUETOOTH_ADVERTISE` as appropriate. Do not silently treat a successful Bluetooth bond as proof that HID app registration succeeded.

## Next integration tasks

1. Add a lifecycle-safe HID owner (prefer a foreground service with a persistent notification on Android 13/14).
2. Add runtime permission flow and explicit connect/disconnect UI.
3. Wire `AndroidHidMouse` into `MainActivity` / touch layer and expose registration/connection states.
4. Unit-test report bytes and gesture state transitions.
5. Test sleep/wake, app switching, Bluetooth toggle, host reconnect, and repeated taps on Leaf 5.
