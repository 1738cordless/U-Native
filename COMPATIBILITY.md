# Compatibility & Diagnostics Guide

U Native tracks per-title progress using clean-room compatibility profiles in `profiles/games/` (identified strictly by public 16-character hex Title ID — no copyrighted data).

## Compatibility Tiers

| Tier | Meaning |
| :--- | :--- |
| **Playable** | Game boots, renders cleanly with minimal/no glitches, and is completable start-to-finish |
| **In-Game** | Enters gameplay, but has graphical glitches, missing audio, or crashes later |
| **Menus / Intro** | Boots to logos or title screen but hangs before gameplay |
| **Boots / Analyzes** | `.wua` and `.rpx` parse cleanly and execute initial Cafe OS calls |
| **Unimplemented** | Hits unsupported PowerPC opcodes or missing Cafe OS HLE imports early |

## How to Diagnose Any `.wua` Game

1. **On Android:** Load the `.wua` → tap **Build Native** → inspect the **Runtime Diagnostics** panel.
2. **On PC:** Run `unative-cli inspect your_game.wua` and `unative-cli run your_game.wua`.
3. Note the **Missing Cafe OS Imports** list (for example, `coreinit::OSCreateThread` or `gx2::GX2SetPixelShader`) and any **Unknown Primary Opcodes**.
4. Open a **Game Compatibility Report** issue on GitHub with the diagnostic text (never attach `.wua` files or copyrighted assets!).
