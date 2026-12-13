# U Native v0.20 Alpha

Major **60 FPS Performance, Multi-Core Cafe OS, GX2 Rendering & Launch Log Sharing** upgrade targeting locked 60 FPS gameplay and clean rendering across BADLAND, Super Mario 3D World, Mario Kart 8, and Affordable Space Adventures.

## What's New
* **BADLAND 60 FPS Lock & Zero Mid-Level Hitching / Black Flashes:**
  * Replaced full texture cache `.clear()` thrashing at 192 MiB with **true LRU eviction** across a **384 MiB** CPU & Vulkan VRAM texture budget — active textures on the current frame are never evicted mid-level.
  * Fixed `GX2Invalidate` falsely invalidating GPU textures on CPU vertex buffer flushes (`0x41`), eliminating 20× per-frame texture re-hashing stalls.
  * Implemented full **native host `zlib125` streaming HLE** (`inflateInit2_`, `inflate`, `inflateEnd`, `deflateInit2_`, `deflate`, `compress`) for instant `.pvr.gz` / `.szs` level decompression.
* **Super Mario 3D World Font & Controller Illustration Fixes:**
  * Fixed Wii U `GX2_TILE_MODE_DEFAULT` (`0` -> `2D_TILED_THIN1`) BC4 detiling and `FLOAT3` UV array streams so `.bffnt` (`FontData.szs`) text renders crystal-clear instead of solid grey boxes.
  * Fixed Latte 2D macro-tile pitch rounding (`ceil(pitch / macro_tile_width)`) for pixel-perfect non-power-of-two BC3 controller textures (`WindowControllerGuide.szs`), plus added `UNORM_R4_G4` (`0x02`) font format support.
* **Mario Kart 8 Lens-Flare & `Prepare Thread` Breakthrough:**
  * Implemented real `GX2InitSampler` / `GX2InitSamplerClamping` / `GX2SetPixelSampler` with a **3×3 Vulkan Sampler matrix** (`ClampToEdge`, `Repeat`, `MirroredRepeat`), eliminating the white square artifact over `"KA"` and rendering the circular rainbow lens flare cleanly.
  * Implemented real **3-core Cafe OS thread affinity (`OSGetCoreId()` returning Core 0 / 1 / 2)**, real `OSFastMutex` / `OSLockMutex` mutual exclusion with deadlock protection, real `MEMResizeForMBlockExpHeap` / `MEMAdjustExpHeap` shrinking, and `OSSleepTicks` smart throttling — unblocking MK8's `Prepare Thread` so it finishes loading cleanly!
* **Affordable Space Adventures Stability & Speed:**
  * Added a 256 MiB demand-paged `MEM2_EXT_HEAP` overflow arena (eliminating all Unity/Mono `MEM2` OOM warnings), fixed `nn::ac::ConnectAsync` status handling, and added mutex deadlock-breaking + runaway thread throttling so `_MONO_Finalizer` never stalls `MainThread` or wastes 50% CPU.
* **Per-Game "Share Launch Log" Picker in Game Menu:**
  * Automatically captures each game launch's full diagnostic report on exit (keeping the 5 most recent launches per game).
  * Added a **`Share Log`** button right inside each game's menu with a controller-friendly floating picker (`Newest Launch`, timestamps, frame/FPS summary, and 1-tap Share to Google Drive / Discord).

## Download
Install **`U Native 0.20.apk`** directly over v0.19 (signed with the permanent unified `unative-alpha.keystore` — seamless in-place update!).
