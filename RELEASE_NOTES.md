# U Native v0.22 Alpha

Permanently resolves **"App not installed as package conflicts with an existing package"** across **ALL** U Native installations (`v0.1`–`v0.18` *and* `v0.19`–`v0.21`) using Android's official **APK Signature Scheme v3 Key Rotation (`SigningCertificateLineage`)** + **`PackageInstaller.Session`** self-updater!

## What's New
* **APK Signature Scheme v3 Key Rotation Lineage (`unative-rotation.lineage`):**
  * Cryptographically proves key continuity from the original `v0.1`–`v0.18` debug signing key (`86:B8:E5:57...`) to the permanent `unative-alpha.keystore` (`b6:0e:7f:7a...`) on all Android 10–15 devices (`minSdk 29`).
  * **Zero uninstall required:** `U Native 0.22.apk` now installs cleanly in-place over **any** previous U Native version (`v0.1`–`v0.18` OR `v0.19`–`v0.21`) — both locally and via GitHub Releases!
* **Official Android `PackageInstaller.Session` Self-Updater:**
  * Streams updates directly into Android `system_server`'s staging area before prompting, abandons stale sessions automatically, and checks the full signing certificate lineage union (`apkContentsSigners` + `signingCertificateHistory`).
* **Includes All `v0.20` 60 FPS Performance, Graphics & Log Sharing Upgrades:**
  * 384 MiB true LRU CPU+Vulkan texture cache + `GX2Invalidate` fix + native `zlib125` HLE (BADLAND), SM3DW crisp fonts & GamePad detiling, MK8 3×3 Vulkan sampler wrap matrix & 3-core `Prepare Thread` fix, ASA 256 MiB MEM2 overflow + `_MONO_Finalizer` throttle, and per-game **Share Launch Log** picker.

## Download
Install **`U Native 0.22.apk`** directly over **any** previous U Native version — seamless in-place update with zero package conflicts!
