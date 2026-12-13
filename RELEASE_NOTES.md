# U Native v0.15 Alpha

Major **performance & load-time engine overhaul, in-game controller fix, Mario Kart 8 post-splash fix, per-game Play Direct toggle, and instant Library startup** for **U Native** (Android ARM64).

## Performance & Load-Time Overhaul
* **O(1) 4 KiB Fastmem Page Table (`GuestMemory`):** Replaced the 40-region linear memory scan on every guest load/store with an inlined 1M-entry demand-paged fastmem page table (`1 array load + bswap` on the hot path), delivering 65–100 MIPS on desktop and dramatic frame-rate & load-time gains on Android handhelds.
* **Native ARM64 Basic-Block AOT Compiler with Inline Fastmem:** Expanded the on-device ARM64 code generator from tiny 9-opcode leaf functions to full straight-line basic blocks (ALU, `RLWINM`, `MFLR`/`MTLR`/`MFCTR`/`MTCTR`, and inline fastmem `LWZ`/`STW`/`LBZ`/`STB`/`LHZ`/`STH` with `REV`/`REV16` and exact bailouts) across both the main `.rpx` (32 MiB slab) and dynamic `.rpl` modules, dispatched in O(1) with zero hash lookups.
* **O(1) Dynamic `.rpl` Flat Segments & Faster Callbacks:** Dynamic `.rpl` modules (such as Unity Mono AOT assemblies in *Affordable Space Adventures* and *Mario Kart 8* RPLs) now execute via O(1) flat segments with an MRU cache instead of `O(log N)` binary searches per instruction, and `execute_callback()` uses O(1) flat dispatch with re-entrancy protection.
* **GX2 Shader-VA & Texture-Epoch Caching + Streaming FS Cache:** Eliminates *Mario Kart 8*'s 6,875-shader startup stall via VA-keyed shader caching and deferred bulk sharc compilation, skips redundant per-draw texture hashing when `GX2Invalidate` hasn't touched textures, and caches open streaming file handles / `ZArchiveNodeHandle`s for faster asset streaming.

## Mario Kart 8, Controller & Audio Fixes
* **Fixed Mario Kart 8 Post-Splash Freeze & Glitchy Black Square:**
  * Fixed an `OSBlockMove(dst=0, size=0xFFFFFFFF)` 4.29-billion-iteration hang triggered when *Mario Kart 8* exhausted the old 768 MiB MEM2 limit at Frame 22; expanded demand-paged MEM2 to **880 MiB** (`0x18000000..0x4F000000`) and guarded `OSBlockMove`/`OSBlockSet`/`memcpy`/`memset`/`DCZeroRange`.
  * Implemented real **GX2 Additive Blending** (`GX2SetBlendControl`, `GX2InitBlendControlReg`, `GX2SetBlendControlReg`) with a dedicated Vulkan additive pipeline (`SRC_ALPHA, ONE`) so *Mario Kart 8*'s rainbow lens flare sweeps cleanly across the logo instead of drawing an opaque black square.
* **Fixed In-Game Controller Support:** `GameActivity` now routes gamepad D-Pad, face buttons, shoulders, triggers, and analog sticks directly to `ControllerManager` when the side drawer is closed (preventing Compose focus from swallowing inputs). Fixed `VPADRead` to synthesize Wii U stick-emulation bits, accumulate quick button taps between frames, consume `trigger`/`release` edges cleanly once per read, and populate full `0xAC`-byte `VPADStatus` touchpad/battery fields.
* **Additional Cafe OS Stubs:** Added `AXGetVoiceOffsets`, `AXSetVoiceCurrentOffset`, `AXSetVoiceEndOffset`, `WPADControlMotor`, `VPADControlMotor`, `VPADStopMotor`, and `nn_act::GetErrorCode`.

## Per-Game "Play Direct" & Instant Library Startup
* **Per-Game `Play Direct from Library` Toggle:** Added a persistent `playDirect` toggle right inside each unbuilt game's Profile sheet (`GamePageScreen.kt`). When enabled, pressing **`A`** (or tapping the tile) in the Library launches the game directly from `.wua` without opening the Game Menu (press **`Y`** anytime to open the menu).
* **Fixed Cold-Start "No Games Linked Yet" Flash:** `MainActivity` now persists a lightweight local Library metadata & icon cache (`cacheDir/library_cache/`) hydrated immediately on startup (0ms) before background rescanning, and shows a clean `"Loading Your Library..."` state while scanning if no cache exists yet.

## Download
Install **`U Native 0.15.apk`** from the Assets section below.
