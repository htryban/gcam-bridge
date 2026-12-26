<img src="docs/icon.png" width="128" alt="GCam Bridge icon">

# GCam Bridge

Makes [BSG's Google Camera port](https://www.celsoazevedo.com/files/android/google-camera/dev-bsg/) work properly on a
rooted Motorola foldable, and connects it to the Pixel Watch's own camera remote.

Built for and tested on one setup only: Motorola razr fold 2026 (`blanc`), Android 16, KernelSU with Zygisk Next and
LSPosed, BSG's `MGC_9.7.047_V42_MGC.apk` (`com.android.MGC_9_7_047`), Pixel Watch 4.

This repository doesn't contain the camera app. Get it from BSG's page above and install it unmodified.

## What it does

There are two modules, and you need both for everything to work.

**Camera half** (`zygisk/`, a KernelSU/Magisk module that needs Zygisk):

- **Fixes black photos and Portrait crashes.** The port checks its own signature and blacks out photos if that fails. It
  looks for its APK by taking the first open file whose path contains `base.apk`, which on Motorola foldables is the system
  file `moto_common_foldable_overlay_frameworks_base.apk`. The module puts the app's real APK first in that list, so the
  unmodified check finds the right file and passes. It doesn't bypass the check: an altered APK still fails it.
- **Follows the fold with the selfie camera** (razr fold 2026 only). It switches between the inner and outer selfie
  camera when the phone opens or closes, by pressing the app's own lens button, and hides the one that faces away.
- **Tidies the lens buttons** (razr fold 2026 only). On the open screen the 0.5 / 1.0 / 3.0 row sits above the mode names instead of in
  the middle of the picture. On the outer screen it no longer covers the zoom value while you pinch.
- **Keeps the port off the internet.** The block is applied at every boot. To allow internet access, create the file
  `/data/adb/modules/gcam_bridge/allow_internet` and reboot.

**Watch half** (`module/`, an LSPosed module for Google Play services):

- **Connects the Pixel Watch camera remote.** The Wear Data Layer only links apps with the same package name and
  signing certificate, and the watch's remote is `com.google.android.GoogleCamera`. The module gives the port that identity
  inside Play services, only if it's signed with BSG's certificate and the real Google Camera isn't installed.
- **Lets the watch open the camera** when it isn't running.

## Install

1. Install BSG's APK.
2. Download both files from the [latest release](https://github.com/htryban/gcam-bridge/releases/latest) (or build them, see below).
   Flash the `GCamBridge-camera` zip in your root manager.
3. Install the `GCamBridge-watch` APK, then enable it in LSPosed. Its scope is fixed to Google
   Play services: the camera port must not be added, because its video mode crashes when LSPosed is loaded in the app.
4. Reboot. If the watch still can't find the camera, reinstall BSG's APK over itself so Play services reads it again.

## Build

`zygisk/build.sh` and `module/build.sh` build on an arm64 Debian without the NDK or Gradle. They need clang, lld, a JDK,
aapt2, zipalign, apksigner and the Android SDK's `android.jar` and `d8.jar`; adjust the paths at the top of the scripts.
`module/build.sh` signs with the key in `KEYSTORE`.

- `zygisk/test.cpp` runs the module's real code outside an app, in the same SELinux contexts as an app start.
- `tools/pinch` injects a two-finger pinch, which `adb shell input` can't do.

## Known limits

- The camera ids (`1` inner, `6` outer selfie camera) are specific to the razr fold 2026.
- The lens button positions haven't been tested with the open phone held sideways.
- A new version of the port may rename what the modules look for.

## Credits

- BSG, for the Google Camera port ([Telegram group](https://t.me/publicgroup_mgc_bsg)).
- `zygisk/src/zygisk.hpp` is the Zygisk API by topjohnwu (ISC license, see the file).
- `module/app/libxposed-api` is the [libxposed API](https://github.com/libxposed/api) (see its LICENSE).

Not affiliated with Google, Motorola or BSG.

## License

Copyright (C) 2026 Henry Tryban

GCam Bridge is free software: you can redistribute it and/or modify it under the terms of the
[GNU General Public License, version 3](LICENSE). Anyone who shares these modules or a version of them must share the full
source under the same license.

The third-party files listed under Credits keep their own licenses.

### Name and icon

The license covers the code, not the GCam Bridge name or its icon. If you publish a modified version, give it a different
name, icon and module IDs so it isn't mistaken for this one.
