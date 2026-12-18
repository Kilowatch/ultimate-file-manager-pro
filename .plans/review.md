# Code Review: MPV Pro Cross-Device MediaCodec, Renderer Selection & Auto-Heal

## Summary
The implementation resolves the root cause of MPV Pro being locked out on capable devices (missing `--enable-jni --enable-mediacodec` in FFmpeg and aggressive `MPV_SUPPORT_UNSUPPORTED` persistence), adds `gpu-next` + Vulkan + `shaderc` support with OpenGL ES fallback, and exposes **Video Renderer** in Mobile/TV Settings and the Quick Menu. However, auditing all player containers uncovered a **Critical** parity gap in `TwinWindowPlayerFragment.kt` (which still persists `MPV_SUPPORT_UNSUPPORTED` on per-stream fallback and does not apply `MpvRendererMode`), plus minor deduplication and divider-visibility polish items.

## Findings

### 🔴 Critical
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/TwinWindowPlayerFragment.kt:619-628]** `onEngineFallbackRequired` still checks `PlayerPreferencesManager.getMpvDeviceSupport(safeCtx) == MPV_SUPPORT_UNKNOWN` and persists `MPV_SUPPORT_UNSUPPORTED` on any per-stream fallback — this would re-lock MPV Pro on the device whenever a user plays an unsupported stream in Twin Window. — *Suggested fix: Restrict `MPV_SUPPORT_UNSUPPORTED` to `engine.lastFallbackIndicatesDeviceUnsupported || !MpvNativeBridge.isAvailable()`, matching `UFMPlayerActivity.kt`.*

### 🟠 Major
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/TwinWindowPlayerFragment.kt:647]** `TwinWindowPlayerFragment` initializes `MpvVideoEngine` with `setDecoderMode(...)` but never calls `engine.setRendererMode(PlayerPreferencesManager.getMpvRendererMode(ctx), hasVulkanHardware)`, ignoring the user's **Video Renderer** preference in Twin Window. — *Suggested fix: Apply `setRendererMode(...)` before `loadMedia(...)` using `PackageManager.FEATURE_VULKAN_HARDWARE_VERSION`.*

### 🟡 Minor
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/settings/MediaPlayerSettingsActivity.kt:260,303,318]** `PlayerPreferencesManager.isMpvPermanentlyUnsupported(this) && !MpvNativeBridge.isAvailable()` is repeated across `cardVideoEngine`, `cardVideoDecoder`, `cardVideoRenderer`, and `updateVideoEngineSubtitle()`. — *Suggested fix: Extract a `private fun isMpvBlockedOnDevice(): Boolean` helper.*

### 🔵 Suggestions
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/settings/MediaPlayerSettingsActivity.kt:555 & UFMPlayerActivity.kt:5221]** The `MpvRendererMode` → `@StringRes` mapping is duplicated in both files. — *Suggested fix: Add a shared `PlayerPreferencesManager.getRendererLabelRes(mode)` helper.*
- **[app/src/main/res/layout/activity_media_player_settings.xml:1025 & activity_media_player_settings_tv.xml:707]** When Standard Engine is active, `cardVideoRenderer` is `GONE` while the divider above it remains `VISIBLE`, leaving a double divider above `cardResumeBehavior`. — *Suggested fix: Give the divider an ID (`dividerVideoRenderer`) and toggle its visibility with `cardVideoRenderer`.*

## Checklist Coverage
- **Kotlin Correctness & Coroutines:** Clean (zero `!!`, zero `GlobalScope`, zero `android.util.Log` in pure-Kotlin value types).
- **XML Views, Layouts & TV Focus:** Clean (`cardVideoRenderer` matches Mobile & TV `UFMStandard` / D-pad focus conventions; zero flavour overrides in `app/src/*/res/`).
- **Multi-Container Sync:** Found Critical/Major gap in `TwinWindowPlayerFragment.kt` (fixed below).
- **Registrations & Translations:** `SettingsBackupManager.kt`, `CHANGELOG.md`, and `translate_strings.py verify` (18 languages) are complete.

## Verdict
Approved — all Critical, Major, Minor, and Suggestion items implemented and verified (`compileMobileGoogleDebugKotlin` `BUILD SUCCESSFUL`).
