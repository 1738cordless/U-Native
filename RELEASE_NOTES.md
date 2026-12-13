# U Native v0.19 Alpha

Fixes **In-App Updating ("conflicts with existing package")** and rebuilds the **Update Downloader & Landscape Sheet UI** so future updates download, verify, and install cleanly in-place with one tap.

## What's New
* **Unified Permanent Signing Keystore (`unative-alpha.keystore`):** Local builds and GitHub Actions release APKs now always sign with the exact same certificate SHA-256, permanently eliminating `"App not installed: conflicts with existing package"` errors on future updates. *(Note: Because v0.16–v0.18 used different debug keys, uninstall the old app once before installing v0.19; every update from v0.19 onward installs seamlessly in-place!)*
* **Landscape-First Update Sheet (`UpdateAvailableSheet`):** Rebuilt the floating Update dialog with a pinned top header, flexing scrollable "What's New" notes card, and permanently pinned bottom Download Progress Bar + `Update Now` / `Install Update` buttons so nothing ever clips off-screen on 16:9 handhelds (Retroid Pocket 5 / Duo).
* **Bulletproof APK Downloader (`AppUpdateChecker`):** Added explicit cross-domain HTTP redirect handling (`github.com` -> `objects.githubusercontent.com`), `Accept-Encoding: identity` for exact progress bars, ZIP/APK header validation (`PK\x03\x04`), and automatic install resumption when returning from Android's `"Install unknown apps"` permission screen.

## Download
Install **`U Native 0.19.apk`** from the Assets section below.
