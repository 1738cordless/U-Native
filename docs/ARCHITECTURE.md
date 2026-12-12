# U Native Technical Architecture

This document describes the clean-room internal architecture of **U Native**, an Ahead-of-Time (AOT) Wii U static recompiler and native Vulkan runtime for Android.

## 1. Container Layer: `.wua` (ZArchive)
Wii U titles are supplied by the user in Cemu-compatible `.wua` format (Exzap's MIT-0 **ZArchive**):
- **Random-access 64 KiB Zstd blocks** allow streaming `content/` assets directly from the `.wua` without extracting gigabytes of files onto Android storage.
- **Automatic Title Overlay:** `WuaArchive` discovers sibling title directories inside the `.wua`:
  - `00050000<TitleID>_v<Ver>` — Base Game
  - `0005000e<TitleID>_v<Ver>` — Official Update Patch (takes priority over base files)
  - `0005000c<TitleID>_v<Ver>` — DLC Content
- `meta/meta.xml` provides Title ID, display name, publisher, and version; `meta/iconTex.tga` is decoded natively via `decode_tga_rgba()` for the Android Library UI.

## 2. Binary Layer: RPX / RPL Loader (`core/rpx/`)
Wii U executables (`.rpx`) and dynamic libraries (`.rpl`) are 32-bit Big-Endian PowerPC ELF binaries with Cafe OS extensions:
- **`SHF_RPL_ZLIB` (`0x08000000`):** Compressed sections start with a 4-byte big-endian uncompressed length followed by a standard zlib DEFLATE stream.
- **`SHT_RPL_IMPORTS` (`0x80000002`):** Declares external Cafe OS library imports (`coreinit`, `gx2`, `vpad`, `sndcore2`, `nn_save`, `proc_ui`) bound to HLE trampolines.
- **`SHT_RPL_EXPORTS` (`0x80000001`):** Declares exported functions and data symbols.
- **`SHT_RPL_FILEINFO` (`0x80000004`):** Provides `sda_base` (`r13`), `sda2_base` (`r2`), stack size, and module flags.
- **`SHT_RELA`:** Resolves PowerPC relocations (`R_PPC_ADDR32`, `R_PPC_ADDR16_*`, `R_PPC_REL24`, `R_PPC_GHS_REL16_*`).

## 3. CPU Layer: IBM PowerPC 750CL ("Espresso") Recompiler (`core/ppc/`)
- **Decoder (`ppc_decoder`):** Decodes 32-bit fixed-width PowerPC instructions including integer ALU, rotate/mask (`rlwinm`/`rlwimi`), IEEE-754 floating-point, atomic reservations (`lwarx`/`stwcx.`), and Espresso **Paired Singles** SIMD (`ps_add`, `ps_mul`, `ps_madd`, `psq_l`, `psq_st`).
- **CFG Analyzer (`ppc_cfg`):** Discovers functions via `e_entry`, exports, `bl` call targets, and Green Hills Compiler prologues (`mflr r0; stwu r1, -N(r1)`), while reporting exact decode coverage for diagnostics.
- **Dual-Mode Recompilation:**
  1. **On-Device AOT Engine (`PpcAotEngine`):** Pre-compiles all functions upfront on Android, emitting executable native **ARM64 machine code** into `mprotect(PROT_READ | PROT_EXEC)` slabs (with `__builtin___clear_cache`) for fast leaf blocks alongside a verified flat-bytecode executor for full instruction coverage.
  2. **Offline/Companion C++20 Lifter (`lift_rpx_to_cpp`):** Translates the entire RPX into clean, Clang `-O3` optimizable C++20 source with single-cycle big-endian byte swaps (`REV`/`REV16`) and an indirect-call dispatch table.

## 4. OS & Graphics Layer: Cafe OS HLE + GX2 Vulkan (`core/cafe/`, `core/gx2/`)
- **32-bit Virtual Memory Sandbox (`GuestMemory`):** Maps Wii U code, data, MEM2 heap, and main stack with big-endian accessors.
- **Cafe OS HLE (`CafeOsRuntime`):** Implements `coreinit` (heap, memory ops, clocks, `.wua`-backed virtual filesystem, `OSReport`), `vpad` (GamePad buttons, sticks, touch, Android IMU gyroscope), `gx2`, `sndcore2`, `proc_ui`, and `nn_save`.
- **GX2 → Vulkan 1.3 (`VulkanBackend` + `LatteToSpirvCompiler`):** Replays GX2 draw/clear/present commands directly onto Android's `ANativeWindow` Vulkan swapchain with optional custom **Mesa Turnip** driver loading (`dlopen`), resolution scaling, and dual-screen TV + GamePad presentation modes.
