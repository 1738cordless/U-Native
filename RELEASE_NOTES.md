# U Native v0.13 Alpha

Massive **graphics rendering, game compatibility, and floating-sheet UI** upgrade for **U Native** (Android ARM64).

## Graphics & Rendering Breakthrough (Distorted Visuals Fixed!)
* **Fixed Scrambled / Bugged-Out Textures (AMD Latte 2D Detiling):** Fixed `GX2Surface` reading `surface.use` (`+0x1C`) instead of `surface.tileMode` (`+0x30`) and `surface.swizzle` (`+0x34`), wired `GX2SetSurfaceSwizzle`, and implemented a full clean-room **AMD R600/Latte 1D & 2D micro/macro texture detiler** across `8 / 16 / 32 / 64 / 128 bpp` (RGBA8, R5G6B5, RGBA4, BC1, BC2, BC3, BC4, BC5) with `compMap` channel swizzling.
* **Crisp, Full-Color Game Output Verified Across Titles:**
  * **BADLAND:** Fixed scrambled splash/atlas textures — renders razor-sharp Frogmind/BADLAND graphics.
  * **Mario Kart 8:** Added Nintendo `nw::lyt` layout unit-quad & UV-matrix handling, `GX2SetVertexUniformBlock`, and removed untextured mask overlay boxes — renders crisp Mario Kart 8 graphics.
  * **Super Mario 3D World:** Fixed background worker-thread starvation (256K worker quantum during VSync swaps) so `SceneInitThread` finishes loading in seconds instead of stalling on blank frames, plus little-endian `R5G6B5` + `compMap` full-color decoding — renders crisp Super Mario 3D World 1280×720 artwork.
* **Vulkan Texture Pool Upgrade:** Raised `VulkanBackend` descriptor pool from 128 → 1,024 (`FREE_DESCRIPTOR_SET_BIT`) and GPU texture cache from 110 → 900 textures without descriptor leaks.

## Affordable Space Adventures & Core Engine Stability
* **Mono AOT PowerPC Fix:** Added all 14 `OE=1` PowerPC XO-form arithmetic opcodes (`divwuo.`, `divwo`, `addo`, `subfo`, `mullwo`, etc.) used by Unity/Mono `.rpl` modules, fixing `exit(1)` during startup.
* **Zero-RAM Large Asset Streaming & Case-Insensitive Standalone Builds:** Added `WuaArchive` case-insensitive directory indexing (fixing missing `meta/meta.xml` Title ID & Unity resource lookups on Android Linux storage) and direct slice streaming for large assets (> 16 MiB, e.g. 673 MB `resources.assets`) using 0 MB RAM.
* **Unity GPU Upload & Fiber Fixes:** Implemented real `dmae::DMAECopyMem`, `gx2::GX2GetSurfaceFormatBits`, `gx2::GX2CopySurface`, and reused terminated `FSAsyncCb` fiber slots to prevent MEM2 stack leaks during asset loading.
* **Audio Callbacks Wired:** Wired `AXRegisterAppFrameCallback`, `AXRegisterFrameCallback`, and `AXGetDeviceFinalMixCallback` alongside TV final-mix pumping.

## UI & Background Building Overhaul
* **Bulletproof Floating Console Sheets:** Converted Game Menu, Builds Workbench, System Settings, Filter & Sort, Storage Picker, and GPU Driver Downloader into in-window spring-animated `FloatingConsoleSheet`s so `B` / `Back` always pops cleanly back to Home with zero stuck menus.
* **Exact `A` vs `Y` Controls:** `A` opens Game Menu on unbuilt games and launches immediately on built games; `Y` opens Game Menu on built games.
* **Screen-Off Background Building:** Added Android `dataSync` Foreground Service (`AotBuildService`) with `PARTIAL_WAKE_LOCK`, live progress notification, and pure-black OLED Sleep Curtain so large game builds finish reliably with the screen off.
* **Non-Shifting Floating Toast:** Top-center auto-fading toast replaces the old layout-shifting status bar.

## Download
Install **`U Native 0.13.apk`** from the Assets section below.
