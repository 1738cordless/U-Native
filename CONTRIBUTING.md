# Contributing to U Native

Thank you for helping make native Wii U execution on Android faster and more accurate!

## Rules for All Contributors
1. **Clean-Room Only:** Never submit proprietary code, leaked SDK headers, encryption keys, or copyrighted game files.
2. **Keep Tests Green:** Run `ctest --test-dir build --output-on-failure` before opening a PR.
3. **Prioritize Accuracy & Performance:** Prefer single-cycle ARM64/NEON operations, zero-allocation hot loops, and accurate GX2/Vulkan state tracking to keep visual glitches at zero.

## High-Impact Areas
- Expanding Cafe OS HLE modules (`core/src/cafe/cafe_os.cpp`)
- Expanding AMD R700 (Latte) → Vulkan SPIR-V shader translation (`core/src/gx2/latte_spirv.cpp`)
- Expanding native ARM64 AOT code generation (`core/src/ppc/ppc_aot_engine.cpp`)
- Adding per-TitleID compatibility & optimization profiles under `profiles/games/`
