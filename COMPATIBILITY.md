# Compatibility & Diagnostics Guide

U Native tracks per-title progress using clean-room compatibility profiles in `profiles/games/` (identified strictly by public 16-character hex Title ID — no copyrighted data).

## Compatibility Tiers

| Tier | Meaning |
| :--- | :--- |
| **Playable** | Game boots, renders cleanly with minimal/no glitches, and is completable start-to-finish |
| **In-Game** | Enters gameplay, but has graphical glitches, missing audio, or crashes later |
| **Menus / Intro** | Boots to logos or title screen but hangs before gameplay |
| **Boots / Analyzes** | `.wua` and `.rpx` parse cleanly and execute initial Cafe OS / GX2 calls |
| **Unimplemented** | Hits unsupported PowerPC opcodes or missing Cafe OS HLE imports early |

## v0.2 Engine Verification Benchmarks (Clean-Room Diagnostics)

All titles below were verified against U Native's universal PowerPC AOT + Cafe OS HLE + GX2 runtime (100% clean-room; no game assets or shaders are shipped with U Native):

| Title ID | Title | PPC Decode | AOT Compile | v0.2 Boot Milestone |
| :--- | :--- | :---: | :---: | :--- |
| `000500001019A600` | BADLAND: GOTY Edition | **100.00%** (1.60M insns) | ~111 ms | **Boots** — `GX2Init`, `OSDynLoad`, cooperative worker threads, 18+ `.wua` files streamed, 0 missing imports |
| `000500001010EC00` | Mario Kart 8 (Base+Upd+DLC) | **100.00%** (2.14M insns) | ~150 ms | **Boots** — Base/Update/DLC overlay, `OSDynLoad`, `GX2Init`, GPU cycle sampling & `KPAD` |
| `0005000010145C00` | Super Mario 3D World | **100.00%** (1.52M insns) | ~110 ms | **Boots** — Engine init, `OSReport`, `GX2Init` & render state setup |
| `000500001018AB00` | Affordable Space Adventures | **100.00%** (3.63M insns) | ~255 ms | **Boots** — `MEM1` 32 MB pool init; `MEM2` allocator tuning in progress (target for Dual-Screen mode) |

## How to Diagnose Any `.wua` Game

1. **On Android:** Load the `.wua` → tap **Build** → open the **Runtime Diagnostics** panel → tap **Share Logs** (supports Google Drive).
2. **On PC:** Run `unative-cli inspect your_game.wua`, `unative-cli audit your_game.wua`, or `unative-cli run your_game.wua`.
3. Note the **Missing Cafe OS Imports** list and **CPU State** from the report.
4. Open a **Game Compatibility Report** issue on GitHub with the diagnostic text (never attach `.wua` files or copyrighted assets!).
