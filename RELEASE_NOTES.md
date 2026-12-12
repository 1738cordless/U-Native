# U Native v0.6 Alpha

An early Alpha release of **U Native** — the open-source, clean-room Wii U (`.wua`) native recompiler and Vulkan 1.3 runtime for Android phones and gaming handhelds.

---

## ✨ What's New & Changed in v0.6 Alpha

### 🎮 Redesigned In-Game Quick Menu & Full Controller Control
* **Full Gamepad Navigation In-Game:** Press the **Home / Guide** button (or swipe from the completely invisible right edge — zero visual clutter during gameplay) to open the floating right-side quick menu.
* **Buttery-Smooth Controller Routing:** Navigate cleanly with D-Pad or Left Stick, cycle **Screen Mode** and **Touch Controls** left/right, toggle **Gyroscope** and **Performance HUD** with custom animated pill switches, and share diagnostic logs or exit cleanly without any controller inputs leaking into the game.
* **Live Session & Total Playtime:** Displays your current session timer alongside cumulative per-game playtime right in the menu header.

### 🖥️ Library & Build Experience Polish
* **Centered Floating Title & Action Bar + Page Indicator Dots:** Cleaner console-style Library navigation with page dots and an instant status/playtime bar for the focused tile.
* **Cleaner, Simpler Build Labels:** Replaced technical jargon (`Compile Native AOT`) with clear, straightforward labels (**`Compile Native`** / **`Rebuild Native`**) across the Build, Library, and Settings screens.
* **Per-Game Build Tracking (Fixed):** Each game now strictly tracks its own compiled state — compiling one title no longer marks other unbuilt titles as ready to launch.

### ⚙️ Core Engine & Boot Telemetry
* **Live Boot Console Overlay:** Instead of sitting on a silent black screen before a game renders its first frame, U Native displays live **PowerPC Instructions**, **Cafe OS Calls**, **WUA Files Read**, **GPU Info**, and **`OSReport`** output — with one-tap **Share Logs** and **Back to Library** actions.
* **Unity & Custom-Allocator Support (`__preinit_user`):** Added Cafe OS `__preinit_user` execution and separated main stack memory from the 256 MB `MEM2` heap, resolving `dlmalloc: out of memory` boot halts in Unity Wii U titles.
* **100% PowerPC 750CL + Paired Singles Decode Coverage** with native ARM64 leaf codegen, cooperative Cafe OS multithreading, and an Adreno-friendly Vulkan TBDR RenderPass (with `libadrenotools` Turnip `.zip` driver support).

---

## 📱 Installation
1. Download **`U Native 0.6.apk`** from the Assets section below.
2. Install on any Android 10+ ARM64 phone or gaming handheld (tested on **Retroid Pocket 5** and optimized for **Retroid Pocket Duo** and flagship Snapdragon devices).
3. Point **Settings → Storage → Game Folders** to your own legally dumped `.wua` files on internal storage or microSD card.

> **Alpha Notice:** U Native is in active early Alpha. Commercial games compile natively, stream `.wua` assets, and initialize Cafe OS / GX2, while full 3D shader translation and first rendered frames are actively in development. Use **Share Logs** to help us prioritize fixes!
