# U Native v0.7 Alpha

A major graphics & runtime milestone for **U Native** — the open-source, clean-room Wii U (`.wua`) native recompiler and Vulkan 1.3 runtime for Android phones and gaming handhelds!

---

## ✨ What's New in v0.7 Alpha

### 🎨 First Real GX2 → Vulkan Geometry & Draw Call Rendering
* **Live Vulkan Vertex Pipeline (`vkCmdBindVertexBuffers` + `vkCmdDraw`):** Upgraded `VulkanBackend` with a persistent 2 MiB host-visible dynamic vertex buffer (65,536 vertices/frame) and alpha blending (`SRC_ALPHA` / `ONE_MINUS_SRC_ALPHA`) so `GX2DrawEx` and `GX2DrawIndexedEx` draw calls now actually render triangles to the screen instead of only clearing the framebuffer!
* **GX2 Fetch Shader & Uniform Tracking:** Implemented `GX2InitFetchShaderEx`, `GX2SetFetchShader`, `GX2RSetAttributeBuffer`, `GX2SetVertexUniformReg`, and `GX2SetPixelUniformReg` to decode real Wii U vertex streams (`Triangles`, `TriangleStrip`, `TriangleFan`, `Quads`, indexed `U16`/`U32`) and orthographic/MVP projections.

### 🚀 Major Game Boot & Stability Fixes (From Retroid Pocket 5 Logs)
* **BADLAND: Game of the Year Edition:** Previously rendered 420 frames and halted due to missing `snd_core::AXAcquireVoice` and `gx2::GX2RCreateSurface` / `GX2RLockSurfaceEx`. All 28 runtime imports hit by BADLAND are now implemented (including real guest-RAM `GX2R` texture surface allocation and `AXVoice` allocation) — zero missing imports!
* **Continuous Unlimited Gameplay Execution:** Removed the temporary 500M instruction step cap on Android so games run continuously until you exit.
* **Async Cafe OS Filesystem (`FSOpenFileAsync`, `FSReadFileAsync`, `FSCloseFileAsync`, `FSGetStatAsync`):** Added async `.wua` file completion posting to Cafe OS message queues to advance Unity titles (`Affordable Space Adventures`) past async file initialization.

---

## 📱 Installation
1. Download **`U Native 0.7.apk`** from the Assets section below.
2. Install on any Android 10+ ARM64 phone or gaming handheld (tested on **Retroid Pocket 5**, optimized for **Retroid Pocket Duo** and flagship Snapdragon devices).
3. Tap **Compile Native** on your `.wua` title, then **Launch Now** — and use **Share Logs** in the in-game menu to send us screenshots or diagnostic logs!
