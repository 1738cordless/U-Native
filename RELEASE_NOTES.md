# U Native v0.16 Alpha

Adds a **native Wii/Wii U-styled In-App Update Checker & One-Tap Updater** so U Native automatically notifies you whenever a new release is published on GitHub.

## What's New
* **Automatic Update Detection (`AppUpdateChecker`):** Checks GitHub Releases (`1738cordless/U-Native`) in the background on startup and compares semantic versions (including alpha/beta releases) against your installed version.
* **Top-Bar `Update Available` Pill:** When a newer release is available, a crisp porcelain/Horizon **`Update Available`** capsule appears beside the clock & battery indicator in `ConsoleMainTopBar`.
* **Floating `Update Available` Sheet (`UpdateAvailableSheet`):** Pops in cleanly over the Library with a version transition banner (`v0.16 -> v0.17`), parsed "What's New" release notes, APK size badge, live animated download progress bar, and full **controller D-Pad / Stick / `A` / `B` navigation**.
* **One-Tap In-App Download & Install:** Downloads the new `.apk` directly into app cache and launches Android's native Package Installer via `FileProvider` (with automatic `"Install unknown apps"` permission guidance on Android 8+).
* **Manual Check in Settings:** Added a **`Software Update`** row inside Settings -> System so you can check for updates or reopen the Update sheet anytime.

## Download
Install **`U Native 0.16.apk`** from the Assets section below.
