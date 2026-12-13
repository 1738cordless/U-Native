# U Native v0.10 Alpha

Major **Console UI Overhaul**, **Per-Game Pages**, and initial **Frame Generation** UI + Vulkan runtime integration for **U Native** (Android ARM64).

## What's Changed
* **Full Console UI Overhaul & Dedicated Game Pages:**
  * Selecting any `.wua` game in the 5×3 paged Library now opens a full-screen Wii/Wii U-inspired **Game Page** with color-extracted artwork banners, framed cover art, playtime & session stats, and 3 controller-navigable tabs (**Overview**, **Per-Game Settings**, and **Drivers & Storage**).
  * **Per-Game Profiles & Overrides:** Configure Resolution Scale, Frame Generation, FPS Cap, V-Sync, Async Shaders, Adreno BCn patching, Screen Mode, Performance HUD, touch/gyro/controller options, custom Turnip GPU driver selection, and per-game shader cache clearing independently for every title.
  * **Pure-Vector App Icon:** Replaced Android adaptive icon layers and multi-density launcher assets with a crisp, pure geometric `U` monogram icon.
  * **In-Game Quick Menu & HUD Badges:** The right-side pull-out menu and Performance HUD now indicate active **Frame Generation** modes and custom per-game profiles.
* **Frame Generation (v1) & Frame Pacing Wired End-to-End:**
  * Wired the new **Frame Generation** controls (**Off**, **2x**, **Adaptive 60 FPS**, **Adaptive 120 FPS**), **FPS Cap** (**Native / 30 / 60 / Unlocked**), and **Async Shaders** flag from Per-Game Profiles through `GameActivity` and JNI straight into `VulkanBackend`.
  * Implemented clean-room v1 temporal midpoint frame synthesis in `VulkanBackend` with scene-cut clamping and adaptive native-cadence detection.
  * Exposed atomic **Live FPS** (`fps`) and **Generated Frames** (`generatedFrames`) telemetry via `UNativeBridge.getRuntimeStatus()` and the diagnostic log exporter.

## Download
Install **`U Native 0.10.apk`** from the Assets section below.
