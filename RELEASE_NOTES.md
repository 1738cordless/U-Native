# U Native v0.23 Alpha

Major **Game Audio, Controller Input, Graphics Accuracy & 60 FPS Performance** release!

## What's New
* **Real Wii U AX Voice Mixer & Hardened AAudio (`AxMixer`):**
  * Implemented a clean-room 96-voice `AxMixer` supporting Nintendo 4-bit DSP-ADPCM, big-endian LPCM16/LPCM8, linear SRC resampling, 6-channel TV-to-stereo downmix (with DRC & `snd_user::MIX*` fallback), and a 48 kHz Bresenham audio pump in `GX2SwapScanBuffers`.
  * Hardened Android AAudio (`AAUDIO_USAGE_GAME`, `burst * 2` buffering, `AAUDIO_ERROR_DISCONNECTED` auto-restart recovery, and 32-frame underrun fade-to-zero to eliminate clicks/pops).
* **In-Game Controller & Retroid Pocket 5 / Nintendo Gamepad Fixes:**
  * Eliminated intermittent dropped presses/releases caused by `try_to_lock` contention during status polling in `unative_jni.cpp`.
  * Fixed Retroid Pocket 5 & Nintendo Pro Controller double face-button swap in `ControllerManager.kt`, added `AXIS_RX`/`AXIS_RY` right-stick fallback, and cleared input state on drawer open / `onPause()` so buttons never stick.
  * Fixed `vpad::VPADRead` (`chan != 0` guard preserves rising/falling edges; fixed `VPADTouchData` offsets) and added `padscore::KPADRead`.
* **Graphics Accuracy & 60 FPS Vulkan Optimization:**
  * **Super Mario 3D World:** Fixed missing controller illustrations on `WindowControllerGuide` via `stride==8` `nw::lyt` unit-quad detection with full 3×4 Model-View + 4×4 Projection + per-vertex color/alpha modulation.
  * **Mario Kart 8:** Fixed the center white-square lens flare artifact (`uv_base=52` + `M_mv`/`M_proj` + `vsU[0].w` alpha scale) and implemented `OSRendezvous` synchronization to advance past the frame-160 audio initialization hang.
  * **BADLAND:** Fixed vertical yellow scanline artifacts (`GX2RCreateSurface` 64 MiB cap + accurate BC1–BC5 block sizing + transparent OOB texel reads), primitive restart handling (`0xFFFF`/`0xFFFFFFFF`), black-screen transition FBO guard, and deferred save flushing.
  * **Affordable Space Adventures:** Zero-initialized `OSThread` + O(log N) best-fit `GuestHeap` fixed the `_MONO_Finalizer` infinite loop and cut Unity/Mono boot time in half.
  * **Vulkan Backend:** Double-buffered frames-in-flight (`MAX_FRAMES_IN_FLIGHT=2`), epoch-gated texture upload pass, pre-classified fetch shader layouts, and draw-loop descriptor cache.

## Download
Install **`U Native 0.23.apk`** directly over **any** previous U Native version (`v0.1`–`v0.22`) — signed with APK Signature Scheme v3 key rotation lineage for seamless in-place updates!
