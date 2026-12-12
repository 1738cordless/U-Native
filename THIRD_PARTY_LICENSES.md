# Third-Party Licenses & Attributions

U Native uses the following open-source libraries, fetched cleanly at build time and used in full compliance with their licenses:

| Library | Repository | License | Usage in U Native |
| :--- | :--- | :--- | :--- |
| **ZArchive** | `Exzap/ZArchive` | **MIT No Attribution (MIT-0)** (SHA-256 in Public Domain) | Reading & streaming `.wua` (Wii U Archive) files |
| **Zstandard (zstd)** | `facebook/zstd` | **BSD-3-Clause** (dual-licensed BSD/GPLv2) | Decompressing 64 KiB ZArchive data blocks |
| **zlib** | `madler/zlib` | **zlib License** | Inflating `SHF_RPL_ZLIB` sections in Wii U `.rpx`/`.rpl` binaries |
| **libadrenotools** | `bylaws/libadrenotools` | **BSD-2-Clause License** | Rootless custom Adreno/Turnip `.zip` Vulkan driver loading & BCn texture patching on Android `arm64-v8a` |
| **AndroidX / Jetpack Compose** | Google / AOSP | **Apache License 2.0** | Android Material 3 user interface & lifecycle components |
| **Vulkan Headers** | Khronos Group | **Apache License 2.0** | Vulkan 1.3 graphics API bindings on Android |

All third-party licenses above are compatible with U Native's **GNU GPL v3.0 or later** license.
