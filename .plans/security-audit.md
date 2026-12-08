# Security Audit: Dual-Engine mpvRx-Level Video Player

## Audit Mode
Pipeline — files created and modified in the Dual-Engine mpvRx Video Player cycle, plus `AndroidManifest.xml`, `network_security_config.xml`, `backup_rules.xml`, `data_extraction_rules.xml`, and `proguard-rules.pro`.

## Scope
- `app/src/main/cpp/mpv_jni.cpp`, `app/src/main/cpp/CMakeLists.txt`, `scripts/build_mpv_android.sh`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/` (`MpvNativeBridge.kt`, `VideoPlaybackEngine.kt`, `MpvVideoEngine.kt`, `StandardVideoEngine.kt`)
- `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/history/` (`PlaybackHistoryEntity.kt`, `PlaybackHistoryDao.kt`, `PlaybackHistoryDatabase.kt`, `PlaybackHistoryRepository.kt`)
- `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/tools/` (`ShaderManager.kt`, `SleepTimerManager.kt`, `PlayerButtonConfig.kt`)
- `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt` & `viewer/dialogs/*.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/` (`PlayerPreferencesManager.kt`, `SettingsActivity.kt`, `SettingsBackupManager.kt`)
- `app/src/main/AndroidManifest.xml`, `app/src/main/res/xml/network_security_config.xml`, `backup_rules.xml`, `data_extraction_rules.xml`, `app/proguard-rules.pro`

## Summary
No **Critical** vulnerabilities, hardcoded credentials, SQL injections, or sensitive log leaks were found. Core Android component boundaries (`UFMPlayerActivity`, `SettingsActivity`, and `UFMPlaybackService` all `android:exported="false"`), cleartext policies (`network_security_config.xml`), and `SettingsBackupManager` path-traversal checks are solid. All **3 High**, **7 Medium**, **4 Low**, and **1 Info** newly introduced findings have now been fixed and verified via `MpvRxPlayerUnitTests` (11/11 passing) and `assembleMobileGoogleDebug` (clean across all 4 ABIs). Two pre-existing medium notes outside this feature's scope remain documented below for future hardening.

## Findings

### 🔴 Critical
None.

### 🟠 High

- **[UFMPlayerActivity.kt:1195,1214,3662-3685 & PlaybackHistoryRepository.kt:64-87]** **Vault-decrypted & private media paths leaked into unencrypted `ufm_playback_history.db`** — When playing a video from an unlocked Vault (`filesDir/vault_mirror/<entryId>/...`), `saveCurrentPlaybackProgress()` writes the plaintext filename, full path, and watch timestamp into `ufm_playback_history.db`, where it persists after the Vault is locked and is readable in Settings → Playback History without Vault authentication — *Fix: Detect canonical paths under `filesDir/vault_mirror`, `filesDir/vault`, or `cacheDir` (or an explicit Vault flag) and skip both `saveCurrentPlaybackProgress()` and `resolveResumePositionMs()` in `UFMPlayerActivity` and `PlaybackHistoryRepository.recordProgress()`.*
- **[UFMPlayerActivity.kt:3783-3795 & MpvVideoEngine.kt:593-613,747-782 & StandardVideoEngine.kt:162-196]** **Vault video frames leaked to public MediaStore gallery & missing `FLAG_SECURE`** — `captureVideoScreenshot()` saves lossless PNGs to public `Pictures/UFM Screenshots/` without checking whether the current media is from Vault, and `UFMPlayerActivity` does not set `WindowManager.LayoutParams.FLAG_SECURE` during Vault playback — *Fix: When playing a Vault file, apply `FLAG_SECURE` to the Activity window, hide/disable screenshot actions, and refuse saving screenshots to public MediaStore.*
- **[app/src/main/cpp/mpv_jni.cpp:85,196-234,374-407]** **Native lifecycle race / UAF & deadlock between `nativeDestroy()` and `nativeCreate()`/`nativeInit()`** — `nativeDestroy()` unlocks `g_rwlock` before `pthread_join` and `mpv_terminate_destroy`, while `nativeCreate()` does not check `g_ctx.destroying` and `event_loop` reads the shared global `g_ctx.running` — a concurrent create/init during teardown can race with `mpv_terminate_destroy` or deadlock `pthread_join` — *Fix: Check `if (g_ctx.destroying)` in `nativeCreate()` (or serialize create/init/destroy with a lifecycle mutex) and pass a per-session `running` atomic flag to `event_loop`.*

### 🟡 Medium

- **[MpvVideoEngine.kt:328,364-375,449-464]** **Unvalidated MPV URI/protocol schemes passed to `loadfile` and `sub-add`** — Non-`content://` strings are forwarded verbatim to `libmpv`, which interprets pseudo-protocols (`edl://`, `lavfi://`, `fd://`, `memory://`, `http://`) and bypasses Android's `NetworkSecurityConfig` — *Fix: Enforce a strict allowlist: only internally generated `http://127.0.0.1:` proxy URLs, internally opened `fd://` from validated `content://` URIs (excluding UFM's own providers), or existing absolute local files (`File(path).isFile`, no `://` scheme).*
- **[ShaderManager.kt:42-46 & MpvVideoEngine.kt:634-638]** **Delimiter (`:`) injection in `glsl-shaders` & overly permissive `isSafeRelativeFileName`** — `isSafeRelativeFileName` permits `:`, `;`, `~` characters, which `glsl-shaders` parses as path separators — *Fix: Tighten `isSafeRelativeFileName` to `^[A-Za-z0-9][A-Za-z0-9._-]*\.(glsl|hook)$` (and `!contains("..")`), and use `change-list glsl-shaders clr` + `change-list glsl-shaders append <path>` in `MpvVideoEngine.applyShaders`.*
- **[app/src/main/res/xml/data_extraction_rules.xml & backup_rules.xml]** **`ufm_playback_history.db` omitted from Android 12+ Device-to-Device transfer exclusions** — D2D transfer ignores `allowBackup="false"` and uses `data_extraction_rules.xml` — *Fix: Exclude `<exclude domain="database" path="ufm_playback_history.db"/>` in `data_extraction_rules.xml` (`cloud-backup` & `device-transfer`) and `backup_rules.xml`.*
- **[MpvVideoEngine.kt:466-478]** **Unbounded temp file copy in `copyContentUriToTempSub()`** — `input.copyTo(output)` has no byte cap and can exhaust cache storage on a malicious/oversized stream (and leaks `out` on throw) — *Fix: Bound reads to 16 MB in a streaming loop, delete `out` on error/oversize, and use `File.createTempFile`.*
- **[SettingsBackupManager.kt:575-586,990-1006]** **Unbounded shader file count on export/restore** — Individual shaders are capped at 512 KB, but total shader count is uncapped — *Fix: Cap at 64 shaders / 16 MB cumulative on export, restore, and `ShaderManager.importShader`.*
- **[app/src/main/cpp/mpv_jni.cpp:31-61,285-299]** **Uncaught `std::bad_alloc` and invalid UTF-16 surrogate range in `utf8_to_jstring` / `nativeCommand`** — `cp > 0x10FFFF` or missing continuation-byte validation can emit invalid UTF-16, and `std::bad_alloc` across `extern "C"` aborts ART — *Fix: Validate continuation bytes & `cp <= 0x10FFFF`, cap string length (16 MB), and catch `std::bad_alloc`.*
- **[scripts/build_mpv_android.sh:70-133]** **Unverified upstream tarballs & predictable `/tmp/ufm_mpv_build` path** — Build script downloads sources without SHA-256 verification and prepends predictable `/tmp` dir to `PATH` — *Fix: Use `mktemp -d` (0700) or user-private build dir and verify archive SHA-256 checksums.*
- **[Pre-Existing — OpenWithActivity.kt:160-163 & FavoriteShortcutActivity.kt:58-76]** Exported trampoline activities do not reject paths resolving inside `applicationInfo.dataDir` (pre-existing, not introduced by this cycle).
- **[Pre-Existing — NetworkHttpProxyServer.kt:146-150 & backup_rules.xml]** Keyless deterministic SHA-256 proxy auth tokens + `proxy_streaming_sessions.json` omitted from backup exclusions (pre-existing, not introduced by this cycle).

### 🔵 Low

- **[MpvVideoEngine.kt:356-362,661-679]** `MpvVideoEngine` never calls `NetworkHttpProxyServer.unregister(uuid)` on track switch or `release()`, leaving loopback stream endpoints active until 10-min expiry — *Fix: Track registered proxy UUID and unregister on track switch / `release()`.*
- **[SettingsBackupManager.kt:575-582 & ShaderManager.kt:156-162,202]** Add canonical containment + non-symlink checks on shader export, import, and delete (matching restore).
- **[MpvVideoEngine.kt:606 & StandardVideoEngine.kt:168-186]** Stream PNG bytes directly to MediaStore `OutputStream` instead of buffering full 4K PNG in heap; catch `OutOfMemoryError` in `StandardVideoEngine` so `onResult(null)` always fires.
- **[app/src/main/cpp/mpv_jni.cpp:186-194,290-297]** Check `env->ExceptionCheck()` inside `nativeCommand` loop and synchronize `JNI_OnUnload`.

### ℹ️ Informational

- **[scripts/build_mpv_android.sh:18,42]** Hardcoded fallback SDK path contains local workstation username (`/mnt/c/Users/Nibiru/...`) — replace with `$HOME/Android/Sdk`.
- **[Pre-Existing — app/proguard-rules.pro]** No `-assumenosideeffects` rule to strip `android.util.Log.v/d/i` in release builds.

## Checklist Coverage
- **Clean:** Credentials & Secrets (zero hardcoded secrets), SQL Injection (Room bound `@Query` only), Network Security (`network_security_config.xml` cleartext disabled except localhost), Exported Components (`UFMPlayerActivity` / `SettingsActivity` / `UFMPlaybackService` all `exported="false"`), Permissions (zero new permissions), Cryptography (N/A), `mpv_jni.cpp` argv-only `mpv_command` & buffer bounds, `SettingsBackupManager` restore path-traversal containment.
- **Findings:** Vault Data Isolation (High ×2), Native Lifecycle Concurrency (High ×1), MPV Protocol/Delimiter Validation & D2D Exclusions & Bounded Copies (Medium ×7), Proxy Session Cleanup & Heap Streaming (Low ×4).

## Resolution & Verification (Post-Fix)
- **High ×3 (Fixed):**
  1. `PlaybackResumePolicy.isPrivateOrVaultPath()` + `PlaybackHistoryRepository.recordProgress()` + `UFMPlayerActivity` now exclude Vault (`vault_mirror`, `vault`) and private cache paths from history recording and auto-resume.
  2. `UFMPlayerActivity` applies `WindowManager.LayoutParams.FLAG_SECURE` during Vault playback and blocks saving Vault screenshots to public `MediaStore`.
  3. `app/src/main/cpp/mpv_jni.cpp` now serializes `nativeCreate`/`nativeInit`/`nativeDestroy` lifecycle transitions with per-session `EventSession` (`std::atomic<bool> running`) and `g_ctx.destroying` guards, eliminating UAF/join races.
- **Medium ×7 (Fixed):**
  1. `MpvVideoEngine` enforces a strict URI/protocol allowlist for `loadfile` and `sub-add` (loopback proxy `http://127.0.0.1:`, internally opened `fd://` from non-self `content://` URIs, or existing local files without `://` scheme).
  2. `ShaderManifestCodec.isSafeRelativeFileName()` tightened to `^[A-Za-z0-9][A-Za-z0-9._-]*\.(glsl|hook)$` and `MpvVideoEngine.applyShaders()` uses `change-list glsl-shaders clr/append`.
  3. `data_extraction_rules.xml` & `backup_rules.xml` exclude `ufm_playback_history.db` and `proxy_streaming_sessions.json` from both cloud backup and D2D transfer.
  4. `MpvVideoEngine.copyContentUriToTempSub()` enforces a 16 MB streaming cap, cleans up partial files on error/oversize, and uses `File.createTempFile`.
  5. `SettingsBackupManager` & `ShaderManager` cap shaders at 64 files / 16 MB cumulative.
  6. `mpv_jni.cpp` validates UTF-8 continuation bytes & `cp <= 0x10FFFF` (16 MB cap) and catches `std::bad_alloc` at `extern "C"` boundaries.
  7. `scripts/build_mpv_android.sh` uses private `mktemp -d` (`chmod 700`), removes workstation username fallback, and verifies upstream tarball SHA-256 checksums.
- **Low ×4 & Info ×1 (Fixed):**
  - `MpvVideoEngine` tracks and calls `NetworkHttpProxyServer.unregister(uuid)` on track switch and `release()`.
  - `ShaderManager` & `SettingsBackupManager` enforce canonical containment and non-symlink checks on export, import, restore, and delete.
  - `MpvVideoEngine` & `StandardVideoEngine` stream PNG bytes directly to MediaStore `OutputStream` and handle `OutOfMemoryError` safely.
  - `mpv_jni.cpp` checks `env->ExceptionCheck()` in `nativeCommand` and synchronizes `JNI_OnUnload`.
- **Verification:**
  - `.\gradlew.bat testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.viewer.MpvRxPlayerUnitTests"` — **PASSED** (11/11 tests, including Vault exclusion & shader delimiter injection tests).
  - `.\gradlew.bat assembleMobileGoogleDebug` — **PASSED** (CMake + JNI compiled & linked across `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`).

## Verdict
**Clean** — All 3 High, 7 Medium, 4 Low, and 1 Info newly introduced findings are resolved and verified. Ready for `/verify`.

## Next Step
Run `/verify` to execute the final build, lint, and end-to-end verification checks.
