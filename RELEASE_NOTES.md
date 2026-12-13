# U Native v0.11 Alpha

Major **standalone game builds, CPU speedup, graphics accuracy, compatibility, and UI polish** update for **U Native** (Android ARM64).

## What's Changed
* **Real Standalone Game Builds (Delete `.wua` After Building!):**
  * Building a game now genuinely unpacks and packages the full overlaid title (`Base + Update + DLC` into `code/`, `content/`, `meta/`) into a self-contained game-named folder inside your **Builds** directory (`<Builds>/<Game Name>/`) with **live file & MB progress** in the Build screen.
  * Built games stay in your Library and launch directly from disk via fast native POSIX I/O even if you delete the original `.wua` archive.
* **Massive Execution Speedup (`PpcAotEngine` O(1) Flat Dispatch):**
  * Replaced per-instruction hash-map and binary-search lookups with a contiguous O(1) flat decoded-instruction table, dramatically slashing boot times and op latency across all titles.
* **Graphics, Compatibility & Crash Fixes Across Tested Titles:**
  * **BADLAND Distortion Fix:** Auto-detects row-major vs column-major GX2 vertex uniform MVP matrices (fixing warped/keystone-distorted 2D quads) and adds BC1/BC3 software texture decoding fallback.
  * **Mario Kart 8 Now Renders Live Frames:** Implemented real **GX2 Display List** recording/replay (`GX2BeginDisplayListEx` / `GX2DirectCallDisplayList`), coalescing free-list **ExpHeap** reuse (`MEMFreeToExpHeap`), real `0x60` ExpHeap header sizing, `OSGetSharedData`, Locked Cache DMA (`LCAlloc`), and `OSWaitEventWithTimeout` — clearing the `105.7M`-op crash and reaching live GX2 rendering (`2,100+` draws verified).
  * **Super Mario 3D World OOM / `OSPanic` Fixed:** Coalescing free-list heap reuse, 16 MiB MEM2 system headroom, `0x60` ExpHeap header fix, and `FSGetVolumeState` eliminate `seadAssertCafe.cpp:23` crashes.
  * **Affordable Space Adventures Real `.rpl` Dynamic Loader:** `OSDynLoad_Acquire` / `OSDynLoad_FindExport` now load, rebase, and link real game `.rpl` modules (`mscorlib_dll.rpl` with 25,224 exports, `UnityEngine_dll.rpl` with 8,404 exports, `mw_shamo.rpl`, etc.) instead of returning stub handles.
* **UI Overhaul, Fluid Cursor & Back-Button Fixes:**
  * Integrated the zero-bloom Switch-style flowing cyan focus border, pre-baked GPU micro-dot backdrop, pure geometric **U** launcher icon, game-named Builds & Saves folders, and live FPS in the in-game Performance HUD.
  * Fixed controller **`B` / Back** dismissal on Game Pages and all dialogs (`BuildLocationDialog`, `LibraryFilterSortDialog`, `DriverDownloaderDialog`) so you can never get stuck in a menu.
  * Simplified build labels everywhere to clean **Build** / **Rebuild** / **Built** / **Needs Build**.

## Download
Install **`U Native 0.11.apk`** from the Assets section below.
