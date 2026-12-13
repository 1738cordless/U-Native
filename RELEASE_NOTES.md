# U Native v0.9 Alpha

Major **stability, rendering, audio, memory, and UI** update for **U Native** (Android ARM64).

## What's Changed
* **Major Stability & Crash Fixes:** Fixed launch and exit crashes caused by Vulkan swapchain fence stalls (`VK_SUBOPTIMAL_KHR`), thread teardown races, double-session memory spikes, and dirty session relaunches. Exiting a game back to the Library now cleanly stops the native runtime first.
* **Real Textured GX2 → Vulkan Graphics & Audio:**
  * Upgraded the GX2 → Vulkan renderer with real **2D texture decoding & VRAM streaming** (`VkImage`/`VkSampler`/`VkDescriptorSet`), UV mapping, and format-aware attribute detection — fixing **BADLAND**'s black screen and frame-420 halt (`2,900+` frames verified).
  * Added a low-latency **Android AAudio** (`48 kHz` stereo) backend wired to Cafe OS `snd_core` / `sndcore2` `AXRegisterDeviceFinalMixCallback`.
* **Nintendo First-Party & Memory Upgrades (MK8 & SM3DW):**
  * Switched Wii U guest memory to **demand-paged virtual memory** (`mmap`) with full **768 MiB MEM2** and **64 MiB Foreground Bucket** (using physical RAM only for touched pages) + cached `.wua` file reads.
  * Implemented real blocking Cafe OS synchronization (`OSReceiveMessage`, `OSWaitEvent`, `OSWaitSemaphore`, `OSWaitCond`) and `OSMutex` ownership tracking — eliminating boot crashes in **Mario Kart 8** and **Super Mario 3D World**, which now load their game archives and graphics engines cleanly.
  * Fixed `FSReadFileAsync` / `FSGetStatFileAsync` / `FSAsyncCallback` handling so **Affordable Space Adventures** no longer spins forever on boot (full multi-`.rpl` Unity/Mono loading is queued next).
* **Console UI & Per-Game Settings Overhaul:** Polished polka-dot porcelain/slate console theme, 5×3 paged Library with deterministic controller navigation, dedicated **Per-Game Pages** (Overview, Per-Game Settings, and per-game GPU Driver & Shader Cache overrides), streamlined Setup Wizard, Build History workbench, updated app icons, and clean in-game quick menu.

## Download
Install **`U Native 0.9.apk`** from the Assets section below.
