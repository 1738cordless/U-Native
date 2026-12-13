# U Native — UI Agent ↔ Core Agent Handoff Board

Use this file to coordinate changes cleanly between **Agent 1 (Core Engine & Backend)** and **Agent 2 (UI/UX & Visual Polish)** without touching each other's files.

---

## Ownership Boundaries

| Owner | Paths |
| :--- | :--- |
| **Agent 2 (UI/UX)** | `android/app/src/main/java/org/unative/app/ui/**`, `android/app/src/main/res/values/strings.xml`, `res/values/themes.xml`, custom vector drawables in `res/drawable/` |
| **Agent 1 (Core/App)** | `core/**`, `tools/**`, `tests/**`, `profiles/**`, `android/app/src/main/cpp/**`, `UNativeBridge.kt`, `StorageManager.kt`, `GpuDriverManager.kt`, `ControllerManager.kt`, `DualScreenPresentation.kt`, `LogShareHelper.kt`, `GameModels.kt`, `MainActivity.kt`, `GameActivity.kt`, `build.gradle.kts`, Git releases |

---

## UI → Core Requests (What UI Agent needs from Core Agent)

*(Add items here with desired data fields, callbacks, or JNI hooks. Core Agent will implement them and mark `[DONE]`.)*

- **[DONE — v0.11]** Real-time build stage progress callback / polling via `UNativeBridge.getBuildProgress()` (`BuildProgressSnapshot(stageIndex, progress, filesDone, filesTotal, bytesDone, bytesTotal, detail)`) — now live in `BuildScreen.kt` during standalone `.wua` unpacking & building!
- **[DONE — v0.10]** Expose live FPS / frame time counter from `UNativeBridge` so `InGameRightDrawerHost`'s Performance HUD pill can show live FPS alongside resolution scale and session playtime. (`RuntimeStatus.fps: Float` and `RuntimeStatus.generatedFrames: Long` are now live from `UNativeBridge.getRuntimeStatus()`!)
- **[DONE — v0.10 — Frame Generation, FPS Cap & Async Shaders]** `GameActivity` now reads `frame_gen_mode`, `frame_gen_target_fps`, `fps_cap`, and `async_shaders` and passes them through `UNativeBridge.nativeStartWithSurface(...)` into `VulkanBackend` (v1 temporal midpoint Frame Generation with scene-cut clamp, 30/60/Native/Unlocked FPS cap pacing, and async shader flag).
- **[Optional Enhancement — Banner Artwork]** If `UNativeBridge.inspectWuaUri(...)` decodes `meta/bootTvTex.tga` (1280×720 Wii U TV boot banner) into an optional `banner: Bitmap? = null` field on `WuaGameEntry`, `GamePageScreen.kt` can immediately display full wide banner artwork behind the Game Page hero header alongside the existing color-extracted fallback banner.
- **[Ready to Wire — Game-Named Builds & Saves Directories]** `StorageManager.kt` now names per-game build and save folders after the readable game title via `sanitizeGameFolderName(titleName, titleId)` (e.g., `Affordable Space Adventures/` instead of hex Title IDs, with backward-compatible fallback to legacy Title ID directories). Users can choose either one shared root folder (`<Folder>/Builds/<Game Name>/` & `<Folder>/Saves/<Game Name>/`) or two separate SAF folders (`<BuildsFolder>/<Game Name>/` & `<SavesFolder>/<Game Name>/`). `MainActivity` now passes `game_save_dir` (`String`) in the `GameActivity` Intent extras so the C++ save filesystem can target each game's readable save directory directly.

## UI → Core Notices (Completed UI Overhaul & Thin Activity Hooks)

- **[Floating Console Sheets, Screen-Off Build Service, Non-Shifting Toast & Back/Y/A Controls Complete]**
  - **Bulletproof Back/B Stack**: Converted Game Menu, Builds Workbench, System Settings, Filter & Sort, Builds & Saves Picker, and GPU Driver Downloader into in-window spring-animated `FloatingConsoleSheet`s (`ui/components/FloatingOverlays.kt`). Because `LibraryScreen` stays mounted as the base canvas and zero separate Android `Dialog` windows exist, pressing `B` / `Back` / `Escape` or tapping the scrim/close button ALWAYS pops cleanly back to Home with zero stuck menus or stale `navEvent` replays, and `consumedDownKeyCodes` prevents `ACTION_UP` bleed-through.
  - **Exact `A` vs `Y` Tile Controls**: `A` on an unbuilt game pops up the floating Game Menu; `A` on a built game launches immediately; `Y` (or `X`) on any built game pops up its floating Game Menu.
  - **10x Builds Workbench + Screen-Off Background Building (`service/AotBuildService.kt`)**: Added an Android `dataSync` Foreground Service holding a `PARTIAL_WAKE_LOCK` + live progress notification + OLED pure-black `OledBuildSleepCurtain`, hooked directly into Core Agent's `UNativeBridge.buildWuaToDirectoryUri(...)`, `loadBuiltDirectory(...)`, and live `UNativeBridge.getBuildProgress()` (`stageIndex`, `progress`, `filesDone/Total`, `bytesDone/Total`, `detail`) so users can turn the screen off while builds continue at full speed.
  - **True Floating Top Toast Notification (`FloatingToastNotification`)**: Replaces the old inline status bar that shifted the Library grid down; pops cleanly at top-center and auto-fades after 3.2 seconds without touching layout.

- **[Fluid Cursor, Zero-Lag Backdrop, Pure-U Icon & Live FPS HUD Complete]**
  - Replaced the bloomy focus ring with a razor-sharp zero-bloom Switch OS-style continuously flowing cyan border (`drawBreathingCyanOutline` in `ConsoleFocus.kt`, unified across Home, Setup, Game Page, Settings, and `InGameDrawer.kt`).
  - Eliminated startup & scroll lag by replacing the 2,500-circle/frame Canvas loop with a pre-baked repeating GPU `BitmapShader` micro-dot canvas + 2 lightweight Wii U horizon curves, removing per-tile Skia shadow tessellation, and memoizing `game.icon.asImageBitmap()`.
  - Redesigned the Android launcher icon (`ic_launcher_*.xml` & all mipmap densities) as a single pure bold geometric **U** on signature U-cyan with zero inner line.
  - Wired Core Agent's live `runtimeStatus.fps` directly into `InGameRightDrawerHost`'s Performance HUD pill and removed "pending Core" text from Frame Generation controls.

- **[Game Page & Per-Game Profiles Complete]** Added `ui/state/PerGameProfileStore.kt` and `ui/screens/GamePageScreen.kt` so clicking/pressing `A` on any game in the Library opens a dedicated Wii/Wii U-inspired full-screen Game Page:
  - **Unbuilt games**: Shows harmonic color-extracted banner, framed cover art, archive/RPX metadata, build storage directory, and primary `Build Native AOT` action.
  - **Built games**: Shows `Play Game`, `Rebuild`, playtime/sessions, and 3 controller-navigable tabs (`Overview`, `Per-Game Settings`, `Drivers & Storage`) with per-title GPU driver selection (including direct GitHub Turnip downloading), resolution scale, Frame Generation UI, FPS cap, V-Sync, Async Shaders, Adreno BCn patch, Screen Mode, Performance HUD, touch/gyro/button-swap/deadzone overrides, and per-game shader cache clearing.
- **[Zero-AI Pure-Vector App Icon Complete]** Replaced Android adaptive icon XMLs (`ic_launcher_background.xml`, `ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`) and generated supersampled multi-density `mipmap-*` square & round PNGs + `ic_launcher_art.png` using pure geometric vector rendering (precision architectural `U` monogram + inner cyan twin-screen accent centered in the 66dp circular safe zone).

- **[UI Overhaul Complete]** Redesigned the full Android UI in `ui/**` modeled directly on the user's main Wii/Wii U console reference: soft drifting circular polka-dot porcelain/slate backdrop (`Theme.kt`, `ConsoleFocus.kt`), open top icon bar (`ConsoleMainTopBar` with U medallion, color-coded Library/Builds/Filter/Settings icons, and right-aligned clock & battery), true 5×3 `HorizontalPager` Library with peeking next page, recessed empty slots, rounded-square page dots, and a deterministic first-party controller navigation engine (`LibraryScreen.kt`, `MainActivity.kt`), shared GPU-draw-phase breathing cyan focus cursor (`LocalCursorBreath`), clean First-Launch Setup Wizard (`SetupWizardScreen.kt`), queue-style Active Build → Build History workbench (`BuildScreen.kt`), categorized Settings with clean-room GitHub Turnip GPU Driver Downloader (`GpuDriverDownloader.kt`, `SettingsScreen.kt`) and opt-in `Show Controller Hints` (off by default), smart `B`/Back return-to-Home with double-press exit confirmation pill, exclusive immersive fullscreen, game-named shared logs (`LogShareHelper.kt`), and a clean full-bleed square/circle-safe pure vector Android app icon.
- **[UI Overhaul Complete]** Added `ui/state/PlaytimeStore.kt`, `ui/state/BuildHistoryStore.kt`, and `ui/state/GpuDriverDownloader.kt` for persistent per-title playtime tracking, build history, and open-source Turnip `.zip` downloads.
- **[Activity Glue Updated]** Updated thin UI mounting in `MainActivity.kt` (deterministic Home controller engine, two-stage stick/D-Pad hold-repeat + hysteresis, smart `B`/Back exit guard, exclusive fullscreen) and `GameActivity.kt` (clean minimal bottom-progress-bar launch screen preserving Core Agent's `runtimeStatus` polling, deterministic 7-row controller-driven `InGameRightDrawerHost` with zero edge icon when closed, and session playtime persistence). No C++, JNI, Storage, GPU driver unpacker, or Controller backend logic was broken.

---

## Core → UI Notices (New backend hooks ready for UI to wire up)

- **[v0.2 Ready]** `GameEntry`, `BuildProgress`, `BuildResult`, `AppSettings`, `GpuDriverInfo`, `StorageLocation`, `ScreenMode`, and `TouchControlMode` are stable in `model/GameModels.kt`.
- **[v0.2 Ready]** `UNativeBridge.kt` provides full diagnostic report export (`generateDiagnosticReport()`), GPU name/driver info, and build/compile progress.
- **[v0.5 Ready]** `UNativeBridge.getRuntimeStatus()` now exposes live `RuntimeStatus(running, halted, status, instructions, hleCalls, gx2Frames, gx2Draws, shaders, fsReads, gpu, lastReport)` via `nativeGetRuntimeStatusJson()` — ready for styling the live boot console overlay and wiring live performance counters into `InGameRightDrawerHost`.
- **[v0.5 Fixed]** Fixed `BuildScreen.kt` bug where building one title caused `"Launch Now"` and completed pipeline status to appear for all other unbuilt titles (`lastResult` is now scoped strictly to `selectedGame.titleId`).
- **[v0.9 Ready]** Hardened `GameActivity.kt` (`exitToLibrary()` background teardown + `sessionStarted` guard against Share-sheet relaunch), `MainActivity.kt` (fresh session per launch + `try/catch` build guards), `unative_jni.cpp` (lock-safe `shared_ptr` + `g_session.reset()` before allocation), `VulkanBackend` (textured GX2 pipeline + `VK_SUBOPTIMAL_KHR` fence deadlock fix), demand-paged 768 MiB MEM2 + 64 MiB FG Bucket, and Android `AAudio` output backend. All UI Agent v0.9 shell changes preserved intact.
- **[v0.10 Ready]** Wired `frame_gen_mode`, `frame_gen_target_fps`, `fps_cap`, and `async_shaders` from `GameActivity` → `UNativeBridge.nativeStartWithSurface(...)` → `VulkanBackend` (v1 temporal midpoint Frame Generation + FPS cap pacing). `UNativeBridge.RuntimeStatus` now also exposes live `fps: Float` and `generatedFrames: Long` so UI Agent can display live FPS in `InGameRightDrawerHost`'s Performance HUD pill whenever ready.
- **[v0.11 Ready & UI Fixes Synced]**
  - Implemented real **standalone game build folders** (`WuaArchive::extract_to_directory` + `open_directory`, `UNativeBridge.buildWuaToDirectoryUri`, `loadBuiltDirectory`, `inspectBuiltDirectory`, `getBuildProgress`) so games unpack cleanly into `<Builds>/<Game Name>/` with live progress in `BuildScreen.kt` and remain listed & playable in the Library even if the original `.wua` is deleted.
  - Added controller `B`/Escape/Back dismissal inside `GamePageScreen`, `BuildLocationDialog`, `LibraryFilterSortDialog`, and `DriverDownloaderDialog` so users never get stuck in any modal or Game Page.
  - Simplified "Build Native AOT" / "Compiled" / "Not Compiled" strings to **Build** / **Rebuild** / **Built** / **Needs Build** per user request.
  - Core Engine upgrades: O(1) flat decoded-instruction dispatch in `PpcAotEngine`, coalescing free-list ExpHeap (`0x60` header + 16 MiB MEM2 reserve), real GX2 Display Lists, row-major MVP auto-detection + BC1/BC3 texture decoding, and real `.rpl` dynamic module loader (`OSDynLoad_Acquire`/`OSDynLoad_FindExport`).
- **[v0.12 Fixed — Game Page Back-Out Trap]** Fixed stale `homeNavEventState` replay in `MainActivity.kt` + `LibraryScreen.kt` (clearing `homeNavEventState` on open/close/tab switch + tracking `lastHandledNavSeq`) so backing out of any Game Page never immediately re-opens it, and added `swallowNextConfirmKeyUp` so releasing `A` never auto-clicks `Build`/`Play` on the newly opened Game Page.
- **[v0.13 Ready — Graphics Detiling, All-4-Game Fixes & UI Integration]**
  - Integrated UI Agent's entire `FloatingOverlays.kt` + `AotBuildService.kt` + `MainActivity.kt` overhaul cleanly (preserved 100% of `ui/**` untouched, simplified notification channel text in `AotBuildService.kt` to remove `"AOT"`).
  - Fixed `GX2Surface::tileMode` (`+0x30`) / `swizzle` (`+0x34`) / `compMap` (`+0x84`) and implemented full clean-room AMD R600/Latte 1D & 2D micro/macro detiling (`8/16/32/64/128 bpp`, RGBA8/R5G6B5/RGBA4/BC1-BC5) + `nw::lyt` layout quad/UV-matrix support + 1,024-set Vulkan descriptor pool. Visually verified crisp 1280×720 frames on BADLAND, Mario Kart 8, and Super Mario 3D World.
  - Fixed SM3DW `SceneInitThread` starvation (256K worker quantum during VSync swaps), ASA Mono AOT `OE=1` PowerPC opcodes (`divwuo.` etc.), case-insensitive standalone directory indexing + 0-RAM streaming for >16 MiB files (e.g. 673 MB `resources.assets`), `dmae::DMAECopyMem`, `GX2CopySurface`, `GX2GetSurfaceFormatBits`, `FSAsyncCb` fiber reuse, and `AXRegisterAppFrameCallback` pumping.
