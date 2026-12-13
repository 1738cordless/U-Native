# U Native v0.18 Alpha

Massive **Engine Performance & Speed Overhaul**: Next-Gen Self-Looping Native ARM64 Superblock AOT Compiler with hardware NEON Paired-Single SIMD, 2.7x–3x faster game launch & AOT compilation, zero-allocation O(1) HLE dispatch, 5x faster GX2 vertex assembly, and persistent Adreno/Turnip `VkPipelineCache`.

## What's New
* **Next-Gen Native ARM64 Superblock & Self-Looping AOT Compiler:**
  * **Native Self-Looping Tight Loops:** Hot PowerPC inner loops (`memcpy`, `memset`, `Yaz0`, `zlib`, `Box2D`, Unity Mono loops) now branch directly backward in native ARM64 machine code for up to 4,096 instructions per call with zero C++ dispatch overhead.
  * **Hardware ARM64 NEON 128-bit Paired-Single SIMD:** Native `V.2D` NEON codegen for `PS_ADD`, `PS_SUB`, `PS_MUL`, `PS_MADD`, `PS_MSUB`, `PS_MADDS0/1`, `PS_MR`, `PS_NEG`, `PS_ABS`, and `PS_MERGE00/01/10/11` — massively accelerating Nintendo `sead`/`agl` 3D math in Mario Kart 8 and Super Mario 3D World.
  * **Full Branch, Comparison & Bitfield Coverage:** Added native ARM64 `CR0` (`in.rc`), `CMPW`/`CMPWI`/`CMPLW`/`CMPLWI`, `ANDI.`/`ANDIS.`, `SLW`/`SRW`, `RLWIMI`, `MULHW`/`MULHWU`, `DIVWU`, `FRSP`, and native terminating `B`/`BC`/`BLR` exits.
  * **Branch-Target Block Splitting & Compact `#imm12` Codegen:** Pre-scans local branch targets so jumps always land directly on native ARM64 entry points, emits single-instruction `ADD`/`SUB #imm12` offsets (~35% tighter machine code for L1 I-cache), and enables native ARM64 execution inside audio DSP callbacks (`execute_callback`).
* **2.7x–3x Faster Game Launch & Lower RAM Usage:** Rewrote `analyze_rpx_cfg` to use raw-word scanning + sorted contiguous seed vectors and eliminated 3.6M dead per-function `addr_to_index` hash map allocations in `PpcAotEngine::compile_module` / `append_module` (saving ~100 MiB RAM on Unity/MK8 titles).
* **Zero-Allocation O(1) Cafe OS HLE Dispatch:** Pre-resolves `CafeOsRuntime` handlers once per import stub (`call_hle_resolved`) so millions of runtime HLE calls execute with zero `std::string` allocations and zero hash table lookups; switched `GX2SetVertexUniformReg`, `GX2SetPixelUniformReg`, and `GX2SetVertexUniformBlock` to stack-allocated bulk memory reads.
* **5x Faster GX2 Vertex Assembly & Persistent `VkPipelineCache`:** Pre-translates index/position/UV/color buffers once per draw call, doubled the Vulkan dynamic vertex buffer to `131,072` vertices/frame (`5 MiB`), and added disk-backed `VkPipelineCache` (`unative_vk_pipeline.cache`) for instant Adreno/Turnip pipeline warm-up.

## Download
Install **`U Native 0.18.apk`** from the Assets section below (or tap **`Update Available`** inside U Native!).
