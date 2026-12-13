# U Native v0.14 Alpha

Major **landscape rendering, Direct `.wua` launch, game exit stability, and Affordable Space Adventures** breakthrough for **U Native** (Android ARM64).

## Graphics & Display Fixes
* **Fixed Vertical / Sideways Screen on Handheld OLED Panels (Retroid Pocket 5 / Duo):** Switched Vulkan swapchain `preTransform` from `caps.currentTransform` (`ROTATE_90_BIT_KHR` on portrait-native panels) to `VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR` with landscape extent matching so games lock horizontally in 16:9 instead of rendering sideways/stretched.
* **BADLAND Post-Loading Gameplay Fixed:** Downsamples oversized `4096×4096` BC2 atlases to `2048×2048` (`16 MiB` vs `64 MiB`), raises the Vulkan staging ring to `64 MiB` and CPU texture cache to `192 MiB`, skips tiny offscreen bloom passes (`< 640×400`), and skips fullscreen offscreen FBO-blit overwrite quads (`GX2SetColorBuffer` render-target tracking) so BADLAND transitions cleanly past loading into crisp full-color gameplay instead of shapes/artifacts.
* **Centered Orthographic 2D/UI Support:** Automatically detects centered orthographic cameras (such as Unity `[-427, +427] × [-240, +240]`) so Unity Wii U titles render centered full-screen.

## Affordable Space Adventures Fixed (Boots & Renders!)
* **Fixed Real Wii U `OSThread` Layout & Mono Boehm GC:** Fixed `OSThread::stackStart` (`+0x394`), `OSThread::stackEnd` (`+0x398`), `OSThread::specific[0..15]` (`+0x57C`), `OSThread::state` (`+0x324`), live `OSThread::context.gpr[0..31]` syncing on thread switches, and Cafe OS stop-the-world priority-31 thread parking. Previously Boehm GC could not identify `MainThread`'s stack/TLS and prematurely collected live strings during `String.Substring`, triggering `XmlException` -> `exit(1)` during `>> Load first level`.
* **Result:** Affordable Space Adventures now boots all the way through Unity 4.3, Mono AOT (all 10 `.rpl` modules), and the 673 MB streamed `resources.assets` into live GX2 frames and audio.
* **Added `coreinit::OSConsoleWrite` & Exit Stack Backtraces** for cleaner diagnostics.

## Direct `.wua` Play, Instant Exit & Library Stability
* **Direct `.wua` Launch (`Play Direct`):** Unbuilt `.wua` games now show **`Play Direct`** right alongside **`Build`** in the Game Menu (and all "Native AOT" wording has been simplified to **`Build`**). Launch any `.wua` directly via zero-copy streaming in under a second without unpacking multi-gigabyte builds every time, or use **`Build`** to create an offline standalone folder.
* **Fixed Exit-to-Library Hang:** Added lock-free `nativeRequestStop()` so pressing **Exit to Library** immediately signals the native runtime to halt, closes `GameActivity` cleanly on the UI thread, and performs Vulkan/thread teardown asynchronously off the UI thread (including `surfaceDestroyed` and `onDestroy`) with a snappy 100ms Vulkan wait timeout.
* **Fixed `.wua` Library Temporarily Disappearing After Force-Close:** Library scanning now publishes discovered standalone builds and `.wua` titles incrementally as each file is inspected instead of waiting for the entire microSD scan to complete.

## Download
Install **`U Native 0.14.apk`** from the Assets section below.
