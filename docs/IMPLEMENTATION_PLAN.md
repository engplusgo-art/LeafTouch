# Implementation plan

## Current baseline
- BOOX Leaf 5, Android 13/14 (API 33/34), ARM64.
- Existing user setup: AirScreen AirPlay mirroring works; ADBTM has been observed by the user to continue sending actual mouse actions after switching to another app. Retest the behavior with the integrated build.

## P0 — HID transport
- First-pass Classic Bluetooth HID mouse transport exists in `hid/AndroidHidMouse.kt`.
- Still wire runtime permissions, a foreground-service owner, pairing/reconnect UI, and connection state.
- Verify registration separately from host connection.

## P1 — AirPlay receiver
- Evaluate `tomassasovsky/airplay-android-tv` as an integration candidate; inspect its exact source commit, native build requirements, and licenses before merging.
- UxPlay is GPL-3.0; distribution of a combined derivative requires GPL compliance.
- Integrate the video surface beneath the transparent touch layer without changing receiver lifecycle.

## P2 — Touch/HID integration
- Wire the transparent overlay to `AndroidHidMouse`.
- Calibrate relative pointer sensitivity, tap threshold, long-press drag, and two-finger scrolling on Leaf 5.
- A relative mouse controls a cursor, not absolute touch positions; standard mouse HID does not promise pinch gestures.

## P3 — BOOX validation
- Test rotation, sleep/wake, app switching, Wi-Fi interruptions, Bluetooth toggle, HID reconnect, eink refresh/ghosting, and 30-minute mirroring.
- Do not claim a usable APK until a real Leaf 5 build/install and iPhone 13 test pass.
