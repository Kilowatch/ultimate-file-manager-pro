# Implementation Plan: Graceful BitTorrent Engine Degradation & Settings Activity Resolution Safety

## Goals
Satisfy all requirements and success criteria in `.plans/spec.md`:
1. Eliminate the `java.lang.LinkageError` / `UnsatisfiedLinkError` (`aligned_alloc` missing on Android 8.0–8.1 / API 26–27) crash when opening Download Manager, running background download services, or handling `.torrent` / `magnet:` intents on unsupported devices.
2. Keep Direct HTTP/HTTPS downloads, Batch downloads, queue controls, speed limits, scheduling, and HTTP download interception 100% functional when BitTorrent is unavailable.
3. Display a clear unavailable / Android 9+ indicator on the Download Manager Torrent card (Mobile & Android TV, compliant with `UFMStandard` TV Focused/Selected/Unfocused & Colorblind Palette standards) and show a `UFMStandard` glass notice dialog whenever the user taps the card or opens a `.torrent` / `magnet:` link on an unsupported device.
4. Preserve zero regressions on Android 9+ (API 28+) devices and allow Android 8.0–8.1 mobile devices to still dispatch `.torrent` / `magnet:` downloads to a paired remote TV by skipping local preview inspection.
5. Safeguard all Settings screen Activity launches across Google Play, Amazon, and FOSS flavours (Mobile & TV) against `ActivityNotFoundException` and back it with an automated manifest-resolution regression test.

---

## Architecture Overview

### 1. Single Source of Truth for BitTorrent Availability (`TorrentEngineAvailability`)
- `libtorrent4j:2.1.0-39`'s native `libtorrent4j.so` links against Bionic's `aligned_alloc`, which was introduced in **Android 9 (API 28)**, whereas `app/build.gradle.kts` has `minSdk = 26`.
- Introduce a lightweight, session-cached availability gate `TorrentEngineAvailability` with a pure-Kotlin `evaluate(sdkInt, nativeLoader)` core (free of `android.util.Log` so plain-JUnit tests exercise it directly):
  - If `sdkInt < 28` (`Build.VERSION_CODES.P`): immediately return `Unavailable(ANDROID_VERSION_TOO_OLD)` **without** invoking `System.loadLibrary("torrent4j")` (zero `dlopen` overhead or `LinkageError`).
  - If `sdkInt >= 28`: probe `System.loadLibrary("torrent4j")` once per process inside `try / catch (LinkageError | RuntimeException)` and cache `Available` or `Unavailable(NATIVE_LOAD_FAILED)`.
  - Provide `markUnavailable(...)` so if `TorrentEngine(appCtx)` ever throws a secondary `LinkageError` during `SessionManager` construction, the failure is latched for the rest of the session.

### 2. Resilient Download Engine Initialization & Transfer Lifecycle (`DownloadTransferManager`)
- Reorder `DownloadTransferManager.initEnginesIfNeeded(context)` so `httpEngine`, `constraintMonitor`, and `hydrateFromDatabaseAsync` are always initialized **independently** of `TorrentEngine`.
- Only construct `TorrentEngine(appCtx)` when `TorrentEngineAvailability.isAvailable()` is true, wrapped in `try / catch (LinkageError | RuntimeException)`.
- Guard every direct `org.libtorrent4j.*` call in `DownloadTransferManager` (`startTorrentDownload`, `startTorrentFileDownload`, `fetchMagnetMetadata`) so JNI is never touched when unavailable and `fetchMagnetMetadata` immediately invokes `onResult(null)` instead of hanging.
- Guard all transfer resume/retry/schedule/constraint paths (`resumeTransfer`, `resumeAll`, `retryAllFailed`, `applyScheduleWindowStart`, `handleConstraintChange`) so persisted `TORRENT`/`MAGNET` items never stick in `DOWNLOADING` when `torrentEngine == null`, while `DIRECT_HTTP` items continue normally.

### 3. Download Manager UI & Entry-Point Guards (`DownloadManagerActivity`, `RemoteDownloadManagerActivity`, TV Servers)
- **Download Manager (`DownloadManagerActivity`)**:
  - Update `cardTorrentDownloads` in `onCreate` when `!TorrentEngineAvailability.isAvailable()`:
    - **Mobile (`activity_download_manager.xml`)**: Reveal a compact badge (`"Android 9+"` / `"Unavailable"`) inside `cardTorrentDownloads` and subtly dim the icon/title while keeping the card readable and clickable.
    - **Android TV (`activity_download_manager_tv.xml`)**: Keep `cardTorrentDownloads` focusable, clickable, and at full `1.0f` alpha (preserving D-pad `nextFocus*` chain and `UFMStandard` frosted-glass unfocused white text + `selector_tv_card` Colorblind-aware focus ring), and update its subtitle to `"Requires Android 9+"` / `"Unavailable on this device"`.
  - Present a dedicated `UFMStandard` glass notice dialog (`dialog_torrent_unavailable.xml` / `dialog_torrent_unavailable_tv.xml`) whenever the user taps `cardTorrentDownloads` or launches a `.torrent` file / `magnet:` URI on an unsupported device.
- **Remote Download Manager (`RemoteDownloadManagerActivity`)**:
  - Local `libtorrent4j` is only used for optional pre-dispatch file tree inspection before sending to the paired TV. When local BitTorrent is unavailable, skip local `TorrentInfo` / `fetchMagnetMetadata` and dispatch the `.torrent` bytes or `magnet:` URI directly to the TV with a short toast.
- **TV File Servers (`PairingServer`, `FileServer`)**:
  - Check `TorrentEngineAvailability.isAvailable()` before accepting remote torrent/magnet add requests and return a clean HTTP `501` JSON error if the TV host itself is on Android 8.0–8.1.

### 4. Settings Activity Resolution Safety (`SafeActivityLauncher` + Manifest Audit)
- Manifest audit confirmed all 34 explicit internal Activities launched from `SettingsActivity.kt` are declared in `app/src/main/AndroidManifest.xml` and none are stripped in `google/`, `amazon/`, `foss/`, `mobile/`, or `tv/`. (`AiSettingsActivity` from `2.3.5-FOSS` has never existed in `main`.)
- Add `SafeActivityLauncher` (`startActivitySafely`) with a pure-Kotlin testable core and route all explicit internal launches in `SettingsActivity.kt` through it so an unresolvable Activity fails gracefully with a Toast instead of throwing `ActivityNotFoundException`.
- Add a plain-JUnit manifest audit test (`SettingsManifestResolutionTest`) verifying that every `Intent(..., *Activity::class.java)` in `SettingsActivity.kt` is declared in `main/AndroidManifest.xml` and not removed in `foss/AndroidManifest.xml`.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/TorrentEngineAvailability.kt`
- **What:** Session-cached BitTorrent native availability checker and pure-Kotlin evaluation helper.
- **Key details:**
  - `const val MIN_SUPPORTED_SDK = 28`
  - `enum class UnavailableReason { ANDROID_VERSION_TOO_OLD, NATIVE_LOAD_FAILED }`
  - `sealed class AvailabilityState { data object Available : AvailabilityState(); data class Unavailable(val reason: UnavailableReason, val detail: String? = null) : AvailabilityState() }`
  - `fun evaluate(sdkInt: Int, nativeLoader: () -> Unit): AvailabilityState` (pure, zero `android.util.Log` imports)
  - `fun check(): AvailabilityState`, `fun isAvailable(): Boolean`, `fun unavailableReason(): UnavailableReason?`, `fun markUnavailable(reason: UnavailableReason, detail: String? = null)`
  - `@VisibleForTesting internal fun resetForTesting(overrideState: AvailabilityState? = null)`

### `app/src/main/res/layout/dialog_torrent_unavailable.xml` & `app/src/main/res/layout/dialog_torrent_unavailable_tv.xml`
- **What:** `UFMStandard` glass notice dialog pair (Mobile + TV) explaining why BitTorrent is unavailable and reassuring users that Direct HTTP/HTTPS & Batch downloads work normally.
- **Key details:**
  - Modeled on `dialog_torrent_metadata_timeout.xml` / `dialog_torrent_metadata_timeout_tv.xml`.
  - Root `LinearLayout` with `android:background="@drawable/bg_dialog_glass"`, frosted hero icon (`@drawable/ic_magnet`), `@+id/txtTitle`, `@+id/txtMessage`, and embedded `@+id/btnDismiss` (`@string/download_legal_understood`).
  - Mobile button: `MaterialButton` (`@style/Widget.Material3Expressive.Button`, `app:backgroundTint="?attr/colorPrimary"`, `12dp` corner radius).
  - TV button: `MaterialButton` (`@style/Widget.Material3.Button`, `app:backgroundTint="@null"`, `android:background="@drawable/selector_tv_button_yellow"`, `android:textColor="@color/tv_button_text_selector"`, `android:focusable="true"`), `560dp` dialog width, transparent window background.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/util/SafeActivityLauncher.kt`
- **What:** Defensive Activity launch utility preventing `ActivityNotFoundException` crashes.
- **Key details:**
  - Pure testable function: `fun launchSafely(canResolve: () -> Boolean, launch: () -> Unit, onUnavailable: (Throwable?) -> Unit): Boolean`
  - Extension: `fun Context.startActivitySafely(intent: Intent, fallbackMessageResId: Int = R.string.error_screen_unavailable): Boolean` — checks `intent.resolveActivity(packageManager) != null`, wraps `startActivity(intent)` in `try / catch (ActivityNotFoundException | SecurityException)`, logs a warning, and shows a short Toast on failure.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/download/TorrentEngineAvailabilityTest.kt`
- **What:** Plain JUnit 4 unit tests for `TorrentEngineAvailability.evaluate(...)` and caching/latching behavior.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/util/SafeActivityLauncherTest.kt`
- **What:** Plain JUnit 4 unit tests for `SafeActivityLauncher.launchSafely(...)`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/SettingsManifestResolutionTest.kt`
- **What:** Plain JUnit 4 static audit test verifying every explicit `*Activity::class.java` launched in `SettingsActivity.kt` is declared in `app/src/main/AndroidManifest.xml` and not removed in `app/src/foss/AndroidManifest.xml`.

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadTransferManager.kt`
- **What:** Decouple HTTP/DB/constraint initialization from `TorrentEngine`, guard all JNI & torrent lifecycle calls when `torrentEngine == null`.
- **Key details:**
  - `initEnginesIfNeeded` (L191–428): Initialize `httpEngine`, `constraintMonitor`, and `hydrateFromDatabaseAsync` regardless of torrent availability; only construct `TorrentEngine(appCtx)` if `TorrentEngineAvailability.isAvailable()`, catching `LinkageError` and `RuntimeException` and calling `TorrentEngineAvailability.markUnavailable(...)`.
  - `startTorrentDownload` (L659–716) & `startTorrentFileDownload` (L718–814): Guard at entry before calling `error_code()`, `libtorrent.parse_magnet_uri`, `Sha1Hash`, or `TorrentInfo`; return cleanly without crashing if unavailable.
  - `fetchMagnetMetadata` (L790–798): If `!TorrentEngineAvailability.isAvailable()` or `torrentEngine == null`, immediately invoke `onResult(null)`.
  - `resumeTransfer` (L846–882), `resumeAll` (L924–945), `retryAllFailed` (L947–955), `applyScheduleWindowStart` (L1063–1085), `handleConstraintChange` (L1168–1213): For `TORRENT`/`MAGNET` items when `torrentEngine == null`, mark `TransferState.ERROR` with localized unavailable message (or skip on bulk resume/schedule) so HTTP items resume normally and torrent items never stick in `DOWNLOADING`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadManagerActivity.kt`
- **What:** Surface Torrent card unavailable state, display the `UFMStandard` glass notice dialog, and guard all `.torrent` / `magnet:` entry points.
- **Key details:**
  - Remove unused imports `org.libtorrent4j.swig.error_code` (L51) and `org.libtorrent4j.swig.libtorrent` (L52).
  - Add `applyTorrentAvailabilityUi()` called in `onCreate` after view binding: updates `cardTorrentDownloads` badge/subtitle (Mobile & TV) when `!TorrentEngineAvailability.isAvailable()`.
  - Add `showTorrentUnavailableDialog()`: inflates `dialog_torrent_unavailable` / `dialog_torrent_unavailable_tv`, selects message based on `TorrentEngineAvailability.unavailableReason()`, applies transparent window + TV `560dp` width + `btnDismiss?.requestFocus()`.
  - Guard `cardTorrentDownloads` click (L222), `torrentFilePickerLauncher` (L142–160), `handleIncomingIntent` (L623–705), `showTorrentInputDialog` (L894–1014), `startMagnetResolutionFlow` (L1016–1077), and `showMagnetTimeoutDialog` (L1079–1116) with `if (!TorrentEngineAvailability.isAvailable()) { showTorrentUnavailableDialog(); return }`.

### `app/src/main/res/layout/activity_download_manager.xml`
- **What:** Add view IDs and a compact `GONE`-by-default unavailable badge inside `cardTorrentDownloads` (L164–205).
- **Key details:**
  - Add `android:id="@+id/imgTorrentDownloadsIcon"` on the `ImageView` and `android:id="@+id/txtTorrentDownloadsTitle"` on the title `TextView`.
  - Add `@+id/txtTorrentUnavailableBadge` (`TextView`, `visibility="gone"`, `textSize="9.5sp"`, `fontFamily="sans-serif-bold"`, `textColor="@color/mobile_text_secondary"`, `maxLines="1"`, `ellipsize="end"`) directly below the title so it fits cleanly inside the `64dp` card when visible.

### `app/src/main/res/layout/activity_download_manager_tv.xml`
- **What:** Add view IDs to `cardTorrentDownloads` children (L214–277) so Kotlin can update the subtitle when BitTorrent is unavailable.
- **Key details:**
  - Add `android:id="@+id/imgTorrentDownloadsIcon"`, `android:id="@+id/txtTorrentDownloadsTitle"`, and `android:id="@+id/txtTorrentDownloadsSubtitle"`.
  - Keep `clickable="true"`, `focusable="true"`, `foreground="@drawable/selector_tv_card"`, and full `1.0f` alpha so TV focus & unfocused readability standards are preserved.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/RemoteDownloadManagerActivity.kt`
- **What:** Allow Android 8.0–8.1 mobile devices to dispatch torrents/magnets to a remote TV without invoking local `libtorrent4j` preview.
- **Key details:**
  - In `startMagnetResolutionFlow` (L458–516): if `!TorrentEngineAvailability.isAvailable()`, show a short Toast (`R.string.download_torrent_remote_preview_skipped`), dismiss `parentDialogToDismiss`, and call `dispatchMagnetDownload(magnetUri, saveDir)`.
  - In `handlePickedTorrentFile` (L563–588): if `!TorrentEngineAvailability.isAvailable()`, skip `TorrentInfo(file)` and call `dispatchTorrentDownload(bytes, selectedIndices = null)` directly.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/PairingServer.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/remote/FileServer.kt`
- **What:** Guard remote TV torrent/magnet HTTP endpoints when the TV host cannot load `libtorrent4j`.
- **Key details:**
  - `PairingServer.kt` (`handleTvDownloadAddMagnet` L1668–1685, `handleTvDownloadAddTorrent` L1687–1715) and `FileServer.kt` (`handleDownloadManagerAddMagnet` L4700–4717, `handleDownloadManagerAddTorrent` L4719–4746): check `TorrentEngineAvailability.isAvailable()` first and return HTTP `501` JSON error if unavailable; also ensure `LinkageError` cannot crash the server thread.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`
- **What:** Route all explicit internal `startActivity(Intent(...))` launches through `startActivitySafely(...)`.
- **Key details:**
  - Replaces bare `startActivity(Intent(this, ...))` calls across Settings rows (L269–1032, L2258, L3670) with `startActivitySafely(...)`. Existing system-settings implicit intent `try/catch` blocks remain intact.

### `app/src/main/res/values/strings.xml`
- **What:** Add localized string resources for the Torrent unavailable indicator, notice dialog, remote preview fallback toast, and Settings unavailable fallback toast.
- **Key details:**
  - New keys only (no existing keys modified): `download_torrent_android_9_badge`, `download_torrent_unavailable_badge`, `download_torrent_android_9_subtitle`, `download_torrent_unavailable_subtitle`, `download_torrent_unavailable_title`, `download_torrent_unavailable_android_9_msg`, `download_torrent_unavailable_native_msg`, `download_torrent_unavailable_short`, `download_torrent_remote_preview_skipped`, `error_screen_unavailable`.
  - Final implementation task will run `python -u translate_strings.py verify` to synchronize all locale files.

### `CHANGELOG.md`
- **What:** Add a single batched `### Fixed` entry under the current top version header (`## [2.3.8]`, no version bump) during `/implement`.

---

## Data Model
- No Room database schema changes (`ufm_downloads.db` untouched; existing `TORRENT`/`MAGNET` rows remain readable and manageable).
- No SharedPreferences changes (no Settings Backup changes needed).
- In-memory state only: `TorrentEngineAvailability.AvailabilityState` (`Available` | `Unavailable(UnavailableReason, detail)`).

---

## Dependencies
- Zero new third-party dependencies.
- Zero new ProGuard / R8 keep rules (preserves >80% R8 Optimization, Obfuscation, and Shrinking scores).

---

## Test Plan
1. **Automated Unit Tests (`./gradlew testMobileGoogleDebugUnitTest`)**:
   - `TorrentEngineAvailabilityTest`: Verifies API 26 & 27 short-circuit to `ANDROID_VERSION_TOO_OLD` without calling `nativeLoader`; API 28+ success returns `Available`; API 28+ `UnsatisfiedLinkError` / `LinkageError` / `ExceptionInInitializerError` returns `NATIVE_LOAD_FAILED`; `markUnavailable` latches state.
   - `SafeActivityLauncherTest`: Verifies resolvable launch succeeds, unresolvable intent invokes `onUnavailable` without launching, and `ActivityNotFoundException` / `SecurityException` are caught cleanly.
   - `SettingsManifestResolutionTest`: Verifies every explicit `*Activity::class.java` launched in `SettingsActivity.kt` is declared in `app/src/main/AndroidManifest.xml` and not removed in `app/src/foss/AndroidManifest.xml`.
   - Existing `app/src/test/java/za/kilowatch/ultimatefilemanager/download/*Test.kt` suite continues to pass.
2. **Build Verification**:
   - Compile Mobile Google Debug, Mobile FOSS Debug, and TV Google Debug (`./gradlew assembleMobileGoogleDebug assembleMobileFossDebug assembleTvGoogleDebug`) to verify all flavour manifests and layouts compile cleanly.
3. **Translation Verification**:
   - Run `python -u translate_strings.py verify` after adding new strings to `values/strings.xml`.
4. **Manual / Device Verification (in `/test`)**:
   - Android 8.0/8.1 (API 26–27) emulator or device: open Download Manager → no crash; Direct HTTP & Batch downloads work; Torrent card shows `"Android 9+"` indicator; tapping Torrent card or opening `.torrent`/`magnet:` shows the glass notice dialog cleanly.
   - Android TV: D-pad focus onto Torrent card and notice dialog button verifies yellow focus highlight + dark text (and Colorblind Palette), and crisp white text on frosted glass when unfocused.
   - Android 9+ device: verify `.torrent` file inspection, `magnet:` download, and background transfers work identically to before.

---

## Risks & Mitigations
- **Risk:** A missed `org.libtorrent4j.*` call site triggers static `<clinit>` of `libtorrent_jni` on API 26–27.
  - **Mitigation:** Audited every import of `org.libtorrent4j` across the entire repo (`TorrentEngine`, `DownloadTransferManager`, `DownloadManagerActivity`, `RemoteDownloadManagerActivity`, `TorrentFileNode`). `TorrentFileNode` only references `Priority` (pure Java enum) and `TorrentInfo` (only reachable if a `TorrentInfo` instance is already constructed). Every `TorrentInfo(...)` / `libtorrent.*` / `TorrentEngine(...)` call is gated behind `TorrentEngineAvailability.isAvailable()`.
- **Risk:** `DownloadManagerActivity` top cards (`64dp` height on mobile) clip text if the `"Android 9+"` badge is too tall.
  - **Mitigation:** When the badge is visible on Mobile, clamp `txtTorrentDownloadsTitle` to `maxLines = 1` with `ellipsize = end` and use `9.5sp` for the badge so icon (`20dp`) + title + badge fit comfortably inside `64dp`.
- **Risk:** Plain-JUnit tests fail with `Method w in android.util.Log not mocked`.
  - **Mitigation:** Keep `TorrentEngineAvailability.evaluate(...)` and `SafeActivityLauncher.launchSafely(...)` completely free of `android.util.Log` and Android framework calls.
