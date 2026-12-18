# Clarifications: MPV Pro Engine Cross-Device Reliability & Modern Rendering

Confirmed answers to specification and planning ambiguities:

1. **Vulkan + `shaderc` ABI Packaging:**
   - **Decision:** Enable Vulkan + `shaderc` in `libplacebo` on **both `arm64-v8a` and `armeabi-v7a`** for all store flavours (Google Play, Amazon, FOSS/F-Droid).

2. **In-Player Quick Menu Renderer Selection Behavior:**
   - **Decision:** Persist the selected `MpvRendererMode` globally in `PlayerPreferencesManager` (matching Engine and Decoder Mode behavior) and **apply immediately** by reloading the current video at the same playback position, speed, and play/pause state.

3. **Per-Stream Automatic Fallback User Notification:**
   - **Decision:** Show a brief status pill / toast when automatically downgrading to Software decoding (`SW`) or falling back to the `Standard` engine for the current stream (keeping `Vulkan` → `OpenGL` or `HW` → `HW+` silent/seamless unless it fails).

4. **Network Stream Startup Watchdog Tolerance:**
   - **Decision:** Keep the **6-second** startup watchdog for local files, and allow up to **20 seconds** when network buffering (`paused-for-cache` / `demuxer-cache-duration` / network share) is active before triggering SW/Standard fallback.
