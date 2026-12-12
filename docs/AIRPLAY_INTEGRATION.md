# AirPlay integration

AirPlay protocol and decoding components are based on tomassasovsky/airplay-android-tv. Native source dependencies are pinned as Git submodules:
- UxPlay: fc126fd7aa90ffc3a41f54f7e99c908b6c0ba8aa
- libplist: 32428abacb909988e8e960a8845a6430b17b6a60

The Activity adapts the receiver surface for LeafTouch and layers the transparent touch surface above it. The mDNS advertiser uses JmDNS and a Wi-Fi multicast lock.

Still to validate: native CMake/OpenSSL build, AirPlay discovery and pairing, H.264/H.265 decode, audio, HID host connection, and device lifecycle on BOOX Leaf 5. A successful CI build alone does not establish end-to-end compatibility.
