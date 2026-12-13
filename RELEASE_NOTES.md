# U Native v0.12 Alpha

Critical **Game Page back-navigation hotfix** on top of the **v0.11 standalone builds, 41x CPU speedup, graphics accuracy, and compatibility** release for **U Native** (Android ARM64).

## What's Fixed in v0.12
* **Fixed Getting Stuck Inside Game Pages & Menus:** Fixed a stale `HomeNavEvent(CONFIRM)` replay bug where closing a Game Page with **`B`**, **Back**, or the **Library** button caused `LibraryScreen` to immediately re-open the same Game Page on frame 1.
* **Fixed Accidental Auto-Click on `A` Release:** Swallowed the lingering `ACTION_UP` key event after opening a Game Page from the Library so releasing `A` never accidentally triggers **Build** or **Play Game**.
* **Clean In-Game Drawer Reset:** Cleared pending drawer commands when opening/closing the in-game quick menu so stale controller actions never replay.
* **GitHub Release Ordering Fixed:** Switched to 3-part SemVer tags (`v0.12.0-alpha`) and `make_latest: true` so the newest build always appears at the top of Releases.

## Highlights Carried Over from v0.11
* **Real Standalone Game Builds:** Unpacks full overlaid `Base + Update + DLC` into `<Builds>/<Game Name>/` with live progress — games stay playable even if you delete the original `.wua`.
* **O(1) Flat CPU Dispatch:** Major execution speedup across all titles.
* **Game Compatibility & Graphics:** Row-major MVP distortion fix for **BADLAND**, **GX2 Display Lists** + coalescing free-list **ExpHeap** (`0x60` header) + `OSGetSharedData` + `LCAlloc` for **Mario Kart 8** and **Super Mario 3D World**, and real `.rpl` dynamic module loading (`mscorlib_dll.rpl`, `UnityEngine_dll.rpl`) for **Affordable Space Adventures**.

## Download
Install **`U Native 0.12.apk`** from the Assets section below.
