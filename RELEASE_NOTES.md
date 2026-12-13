# U Native v0.17 Alpha

Major **Performance, Automatic Save Persistence & Game Stability Overhaul**: supercharged ARM64 Floating-Point AOT codegen, zero-stutter direct 2x2 BC1-BC3 texture decoding, real persistent per-game saves on disk, hardware Vulkan Z-buffering, and major fixes for Affordable Space Adventures, Mario Kart 8, Super Mario 3D World, and BADLAND.

## What's New
* **Supercharged Native ARM64 AOT Compiler:** Added native ARM64 hardware floating-point & signed halfword codegen (`LFS`/`STFS`/`LFD`/`STFD`, `FADD`/`FSUB`/`FMUL`/`FDIV`/`FMADD`/`FMSUB`, `FMR`/`FNEG`/`FABS`, `LHA`/`LHZU`/`STHU`), doubled max native block length (`48 -> 96` insns), lowered minimum block length (`3 -> 2`), and expanded the executable AOT slab (`32 MiB -> 48 MiB`).
* **8x Faster 4K BCn Texture Decoding & Faster Streaming Loads:** Added division-free BC1-BC3 decoding with direct 4x4 -> 2x2 half-resolution output for >2048px atlases (eliminating BADLAND's post-splash 64 MiB temporary allocations & stutters) and 4x larger `256 KiB` Android SAF `.wua` streaming read buffers.
* **Automatic Persistent Per-Game Saves:** Implemented full host-disk save persistence for `nn_save` (`SAVEOpenFile`/`SAVEGetStat`/`SAVEMakeDir`/`SAVEOpenDir`/`SAVEFlushQuota`/`SAVERemove` + Async variants) and `coreinit::FS*` (`/vol/save/`, `/$SAVE/`, `save:/`) with immediate disk flushing, wired automatically to each game's save directory (`UNativeBridge.nativeSetSaveDir`). Progress now survives closing and reopening games automatically.
* **Affordable Space Adventures Freeze & OOM Fix:** Moved internal Cafe OS HLE allocations (`FSAsyncCb` stacks, `io_queue` results, audio mix buffers, `AXAcquireVoice`) from `MEM2_HEAP_HANDLE` into the dedicated 64 MiB `FG_HEAP_HANDLE` (`0xE0100000`) so HLE runtime memory can never collide with Unity's `dlmalloc` heap.
* **Mario Kart 8 Stability & Speed Fixes:** Implemented `coreinit::OSIsAddressRangeDCValid` (returns `1` for valid guest memory), raised null `bctrl` recovery headroom so MK8 sails past its Frame-109 halt, and added silent fast-path stubs for hot `snd_core::AXUser*`, `nn_fp`, and `nn_boss` calls.
* **Super Mario 3D World Visual Fixes (Hardware Vulkan Z-Buffer + Depth-Only Filtering):** Added a hardware `VK_FORMAT_D32_SFLOAT` depth buffer (`VK_COMPARE_OP_LESS_OR_EQUAL`) to `VulkanBackend`, wired `GX2SetTargetChannelMasks` to filter out depth-only shadow/HiZ passes, and skipped untextured/unprojected 3D occlusion meshes to eliminate floating grey blocks and green tint artifacts.
* **Cleaner Home Library:** Removed the bottom hover banner showing the selected game's title & Build button from `LibraryScreen.kt`, keeping only minimal page indicator dots when multiple pages exist.

## Download
Install **`U Native 0.17.apk`** from the Assets section below (or tap **`Update Available`** inside U Native v0.16!).
