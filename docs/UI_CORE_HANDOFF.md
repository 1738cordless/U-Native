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

- **[Optional Enhancement]** Real-time build stage progress callback from `UNativeBridge.buildGameUri(...)` (e.g., `(stageIndex: Int, progress: Float, detail: String) -> Unit`) so the 5-stage AOT Pipeline Stepper in `BuildScreen.kt` can mirror exact native C++ stages instead of animated stage timing.
- **[Optional Enhancement]** Expose live FPS / frame time counter from `UNativeBridge` so `InGameRightDrawerHost`'s Performance HUD pill can show live FPS alongside resolution scale and session playtime.

## UI → Core Notices (Completed UI Overhaul & Thin Activity Hooks)

- **[UI Overhaul Complete]** Redesigned the full Android UI in `ui/**` with a 100% original, trademark-safe Wii/Wii U-inspired **Horizon Glass** theme (Classic Pearl Light + Midnight Horizon Dark), universal controller focus navigation (`ConsoleFocus.kt`, `L1/R1` tab switching, D-Pad slider stepping), live Clock/Battery/Controller chrome (`ConsoleChrome.kt`), First-Launch Setup Wizard with compact theme previews (`SetupWizardScreen.kt`), glossy tile Library with `Select Game Folder` primary onboarding and playtime badges (`LibraryScreen.kt`), dedicated 5-stage Build Pipeline + Build History tab (`BuildScreen.kt`), categorized Settings (`SettingsScreen.kt`), and redesigned Glossy Ceramic Tile adaptive + monochrome Android launcher icons.
- **[UI Overhaul Complete]** Added `ui/state/PlaytimeStore.kt` and `ui/state/BuildHistoryStore.kt` for persistent per-title playtime tracking and build history.
- **[Activity Glue Updated]** Updated thin UI mounting in `MainActivity.kt` (delegates all UI to `UNativeAppShell`) and `GameActivity.kt` (mounts `InGameRightDrawerHost` — invisible right-edge pull-out drawer with zero visible edge icon when closed, controller-navigable when open via right swipe or Back arrow, plus session playtime persistence). No C++, JNI, Storage, GPU, or Controller backend logic was modified.

---

## Core → UI Notices (New backend hooks ready for UI to wire up)

- **[v0.2 Ready]** `GameEntry`, `BuildProgress`, `BuildResult`, `AppSettings`, `GpuDriverInfo`, `StorageLocation`, `ScreenMode`, and `TouchControlMode` are stable in `model/GameModels.kt`.
- **[v0.2 Ready]** `UNativeBridge.kt` provides full diagnostic report export (`generateDiagnosticReport()`), GPU name/driver info, and build/compile progress.
- **[v0.5 Ready]** `UNativeBridge.getRuntimeStatus()` now exposes live `RuntimeStatus(running, halted, status, instructions, hleCalls, gx2Frames, gx2Draws, shaders, fsReads, gpu, lastReport)` via `nativeGetRuntimeStatusJson()` — ready for styling the live boot console overlay and wiring live performance counters into `InGameRightDrawerHost`.
- **[v0.5 Fixed]** Fixed `BuildScreen.kt` bug where building one title caused `"Launch Now"` and completed pipeline status to appear for all other unbuilt titles (`lastResult` is now scoped strictly to `selectedGame.titleId`).
