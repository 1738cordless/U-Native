# U Native v0.21 Alpha

Fixes the **in-app self-updater** (`App not installed as package conflicts with existing package` while U Native is open) by upgrading from legacy `Intent.ACTION_VIEW` + `FileProvider` to Android's official **`PackageInstaller.Session`** API with pre-install signing certificate verification.

## What's New
* **Official Android `PackageInstaller.Session` Self-Updater:**
  * Streams the downloaded update APK directly into Android's `system_server` staging area (`PackageInstaller.Session`) *before* showing the system update prompt, so U Native no longer needs to keep its `FileProvider` alive while Android stops and replaces the running app.
  * Automatically abandons any stale incomplete `PackageInstaller` sessions from earlier cancelled attempts and shows a live **"Staging update..."** progress state so double-taps can never collide.
  * Routes Android's exact `PackageInstaller` status codes and messages (`STATUS_PENDING_USER_ACTION`, `STATUS_FAILURE_CONFLICT`, etc.) directly to the Update Available sheet via a dedicated `AppUpdateInstallReceiver`.
* **Pre-Install Signing Certificate & Version Verification:**
  * Verifies package ID, `versionCode`, and SHA-256 signing certificate fingerprints *before* invoking the installer.
  * If an older pre-`v0.19` debug-signed build is still installed on the device, automatically saves a copy of the downloaded APK into `Downloads/` and offers a one-tap **Uninstall Old** button (your games, builds & saves remain untouched) so all future in-app updates work seamlessly.
* **Includes All `v0.20` Performance, Graphics & Log Sharing Upgrades:**
  * 384 MiB true LRU CPU+Vulkan texture cache + `GX2Invalidate` fix + native `zlib125` HLE (BADLAND 60 FPS stability), SM3DW crisp fonts & GamePad detiling, MK8 3×3 Vulkan sampler wrap matrix & 3-core `Prepare Thread` fix, ASA 256 MiB MEM2 overflow + `_MONO_Finalizer` throttle, and per-game **Share Launch Log** picker.

## Download
Install **`U Native 0.21.apk`** directly over v0.19 or v0.20 (signed with the permanent `unative-alpha.keystore` — seamless in-place update!).
