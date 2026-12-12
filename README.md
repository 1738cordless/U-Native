<div align="center">

<img src="assets/branding/u_native_logo_clean.png" alt="U Native Logo" width="380" />

**Ahead-of-Time (AOT) Wii U Static Recompiler & Native Vulkan Runtime for Android**

[![Release](https://img.shields.io/badge/release-v0.1.0--alpha-0095C8?style=for-the-badge&logo=github)](https://github.com/1738cordless/U-Native/releases)
[![License](https://img.shields.io/badge/license-GPL--3.0--or--later-2EE59D?style=for-the-badge)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Android%20ARM64-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#requirements)
[![Graphics](https://img.shields.io/badge/graphics-Vulkan%201.3-AC162C?style=for-the-badge&logo=vulkan&logoColor=white)](#architecture)
[![Format](https://img.shields.io/badge/format-.wua%20(ZArchive)-6366F1?style=for-the-badge)](#using-wua-game-files)

*Play your legally dumped Wii U `.wua` games natively on Android phones and gaming handhelds — built for maximum performance, zero-copy `.wua` streaming, and clean Vulkan accuracy.*

[Features](#-features) • [How It Works](#-architecture) • [Quick Start](#-quick-start) • [Compatibility](#-compatibility--diagnostics) • [Building](#-building-from-source) • [Legal](#-legal--byog-policy)

</div>

---

## What is U Native?

**U Native** is an open-source, clean-room **Ahead-of-Time (AOT) static recompiler and Cafe OS runtime** that compiles Wii U (`.wua`) games into native ARM64 execution on Android.

Unlike traditional runtime emulators that burn CPU cycles and battery translating PowerPC instructions on the fly, **U Native** analyzes and compiles your game's PowerPC Espresso binaries (`.rpx` / `.rpl`) upfront, binds Cafe OS calls directly to a native C++20 runtime, and replays GX2 graphics through **Vulkan 1.3** (with optional Mesa Turnip GPU driver support on Adreno devices).

---

## ✨ Features

* **Direct `.wua` Support (Zero Keys Needed):** Reads Cemu-compatible `.wua` (Wii U Archive / ZArchive) files directly, automatically overlaying **Base Game + Updates + DLC** and streaming `content/` assets on demand without wasting storage extracting files.
* **Ahead-of-Time (AOT) PowerPC Recompilation:** Clean-room 32-bit Big-Endian PowerPC 750CL (Espresso) decoder, CFG analyzer, C++20 static lifter (`-O3`), and on-device ARM64 AOT code generator.
* **Native Vulkan 1.3 GX2 Backend:** Built from the ground up for mobile GPUs, with custom Adreno **Mesa Turnip** driver loading, resolution scaling (`0.75x`–`2.5x`), and V-Sync frame pacing.
* **Full Wii U GamePad Experience:**
  * On-screen customizable touch GamePad overlay
  * Plug-and-play Bluetooth & USB controller support (Nintendo button layout mapped automatically)
  * Native Android IMU **gyroscope** forwarding directly into `VPADRead`
  * **TV Only**, **GamePad Only**, **Picture-in-Picture**, and **Dual-Screen** display modes (ideal for dual-screen handhelds and foldables)
* **Built-In Diagnostics for Rapid Fixes:** Every build and session logs decoded PowerPC coverage, GX2 stats, and any missing Cafe OS imports so compatibility issues can be diagnosed and fixed quickly.
* **100% Clean-Room & Open Source:** Licensed under **GPL-3.0-or-later** with zero copyrighted assets, firmware, or console keys.

---

## 📱 Requirements

| Component | Minimum | Recommended |
| :--- | :--- | :--- |
| **OS** | Android 10 (API 29) | Android 13+ (API 33+) |
| **CPU** | 64-bit ARM (`arm64-v8a`) | Snapdragon 8 Gen 2 / 8 Gen 3 / 8 Elite |
| **GPU** | Vulkan 1.1+ | Adreno 7xx+ with Vulkan 1.3 & Mesa Turnip |
| **RAM** | 6 GB | 8 GB – 16 GB |
| **Game Files** | Your own legally dumped `.wua` files | `.wua` with base + latest update merged |

---

## 🧠 Architecture

```text
Your Legal Wii U Dump (.wua)
   ├── Base (00050000) + Update (0005000e) + DLC (0005000c)
   ▼
[1] WUA Archive Loader (ZArchive / zstd random-access virtual FS)
   ▼
[2] Clean-Room RPX/RPL Loader (SHF_RPL_ZLIB inflate + SHT_RPL_IMPORTS/RELA)
   ▼
[3] PowerPC 750CL (Espresso) CFG Analyzer & Static Recompiler
   ├── On-Device AOT Engine (direct ARM64 machine code + verified runtime)
   └── C++20 Static Lifter (Clang -O3 offline/companion builds)
   ▼
[4] Native Cafe OS HLE Runtime (coreinit, vpad, gx2, sndcore2, nn_save, proc_ui)
   ▼
[5] GX2 → Vulkan 1.3 Renderer + Latte R700 → SPIR-V Compiler
```

---

## 🚀 Quick Start

1. Download the latest APK from [**GitHub Releases**](https://github.com/1738cordless/U-Native/releases).
2. Install **U Native** on your 64-bit ARM64 Android device.
3. Open **U Native** → tap **Add `.wua`** and select a legally dumped Wii U `.wua` archive from your device storage.
4. Tap **Build Native** to run Ahead-of-Time RPX analysis and compilation.
5. Tap **Play Native** to launch!

### Using `.wua` Game Files
A `.wua` (Wii U Archive) file is an open, uncompressed-key ZArchive container that bundles a Wii U game's `code/`, `content/`, and `meta/` folders (plus updates and DLC) into one clean file. You can convert your own legally dumped Wii U console files into `.wua` format using standard open-source tools on PC before copying them to Android.

---

## 🛠 Compatibility & Diagnostics

U Native is in **active early development (`v0.1.0-alpha`)**. Not every Wii U game works flawlessly on day one — and that's why U Native includes built-in diagnostic reporting:

* **In the Android App:** Open the **Builder** tab → **Runtime Diagnostics** to view exact PowerPC decode coverage and any unimplemented Cafe OS HLE imports (`module::Symbol`).
* **On Desktop (`unative-cli`):**
  ```bash
  unative-cli inspect path/to/game.wua
  unative-cli lift    path/to/game.wua lifted_game.cpp
  unative-cli run     path/to/game.wua
  ```
* Found a bug or missing import? Tap **Share Logs** inside the app and submit a report using our [**Game Compatibility Issue Template**](https://github.com/1738cordless/U-Native/issues/new/choose) (see [COMPATIBILITY.md](COMPATIBILITY.md)).

---

## 🔨 Building From Source

### Desktop Core, CLI & Automated Tests (C++20)
Requires **CMake 3.22+**, **Ninja**, and a **C++20 compiler** (Clang 16+, GCC 12+, or MSVC 2022+).

```bash
cmake -B build -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build
ctest --test-dir build --output-on-failure
```

### Android APK (`arm64-v8a`)
Requires **Android SDK (API 35)**, **Android NDK 27+**, and **JDK 17+**.

```bash
cd android
./gradlew assembleDebug
```
The compiled APK will be generated at `android/app/build/outputs/apk/debug/`.

---

## ⚖️ Legal & BYOG Policy

**U Native is strictly Bring Your Own Game (BYOG).**

* This repository contains **zero copyrighted game files, ROMs, `.wua` archives, console firmware, cryptographic keys, or proprietary SDK code**.
* U Native does **not** decrypt, bypass, or circumvent any console copy protection or DRM. It operates strictly on unencrypted, user-supplied `.wua` archives and clean-room public ABI specifications.
* **Wii U** and **Nintendo** are registered trademarks of Nintendo Co., Ltd. U Native is an independent open-source preservation project and is **not affiliated with, endorsed by, or sponsored by Nintendo**.

See [LEGAL.md](LEGAL.md) and [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for full details.

---

## 📄 License

U Native is free software licensed under the **GNU General Public License v3.0 or later (GPL-3.0-or-later)**. See [LICENSE](LICENSE) for the full text.
