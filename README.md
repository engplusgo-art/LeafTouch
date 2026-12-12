# LeafTouch

A development project for BOOX Leaf 5 (ARM64 / Android 13+) to receive iPhone AirPlay mirroring and control the iPhone through Bluetooth HID.

## Current development branch

This branch now includes an AirPlay receiver integration based on the Android implementation at [tomassasovsky/airplay-android-tv](https://github.com/tomassasovsky/airplay-android-tv), with its Kotlin/native bridge and UxPlay/libplist native submodules pinned. The Activity places a transparent gesture surface above the video surface. The HID adapter is present and runtime Bluetooth permission prompts are wired.

**This is not yet a verified working release.** The native receiver build has not yet been confirmed by CI on this integration commit, and no BOOX Leaf 5 / iPhone 13 end-to-end test has been performed. Do not treat the current artifact as a finished product.

## Build

Requires JDK 17, Android SDK Platform 34, NDK 27.2.12479018, and CMake 3.22.1. Clone with submodules:

```sh
git clone --recurse-submodules https://github.com/engplusgo-art/LeafTouch.git
gradle :app:assembleDebug
```

The GitHub Actions workflow checks out submodules and builds an ARM64 debug APK.

## Important limitations

- AirPlay and mDNS discovery require the iPhone and LeafTouch to share a local network without client isolation.
- HID is a relative mouse interface, not absolute touchscreen injection. Standard mouse HID does not provide native multi-touch pinch.
- Bluetooth HID profile registration, pairing, app background behavior and reconnects require testing on BOOX firmware.
- GPL-3.0 obligations apply to the bundled UxPlay component. See [LICENSES/AIRPLAY-UPSTREAM.md](LICENSES/AIRPLAY-UPSTREAM.md).
