# Implementation Plan: System-Wide HTTP/HTTPS Download Interception

## Goals
Implement all functional and non-functional requirements from `.plans/spec.md` and confirmed decisions from `.plans/clarifications.md`:
- HTTP/HTTPS download interception is **disabled by default** on fresh installs and upgrades; UFM does not appear in system link or share choosers until opted in.
- Inline `UFMStandard` glass toggle card inside the Download Manager on both **Mobile** and **Android TV**.
- Switching the toggle from off to on always displays a `UFMStandard`-compliant glass confirmation popup explaining what enabling it will do, with stacked **Enable** / **Cancel** buttons.
- When enabled, UFM intercepts downloadable HTTP/HTTPS file links and `"Download with UFM"` Share intents even when UFM is completely closed, with **zero background service overhead**.
- Intercepted links open Download Manager and pre-fill the existing Direct Download dialog (URL + destination folder, auto-detected filename), respecting the mandatory Legal Gate, network policy, and storage preflight checks.
- Strict URL validation (`http://`/`https://` only), clean cold-launch error handling, state persistence across restarts/reboots, Settings Backup & Restore integration, and full localization across all store flavours (`google`, `amazon`, `foss`).

---

## Architecture Overview

### 1. Zero-Overhead Closed-App Interception via `<activity-alias>`
Android's `PackageManager` resolves `<intent-filter>` declarations statically even when an app process is completely stopped. To make interception opt-in and toggleable at runtime without affecting `DownloadManagerActivity` (which must remain enabled for in-app launches, `magnet:`, and `.torrent` links):

- Declare an `<activity-alias>` named `.download.HttpDownloadInterceptAlias` targeting `.download.DownloadManagerActivity`:
  - `android:enabled="false"` (disabled by default on fresh install and upgrade).
  - `android:exported="true"`
  - `android:label="@string/download_intercept_chooser_label"` (`"Download with UFM"`).
- Toggle its enabled state at runtime via `PackageManager.setComponentEnabledSetting(..., DONT_KILL_APP)` inside `HttpDownloadInterceptManager`.
- Because Android's `PackageManager` handles routing natively, **zero** background services, wake locks, or clipboard watchers are required.

```mermaid
flowchart LR
    Browser["Browser / External App"] -->|"Tap .zip/.apk/.pdf/... or Share URL"| OS["Android PackageManager"]
    OS -->|"Alias enabled=false (default)"| Ignored["UFM hidden from choosers"]
    OS -->|"Alias enabled=true"| Alias["HttpDownloadInterceptAlias\n(label: Download with UFM)"]
    Alias --> DMA["DownloadManagerActivity\n(singleTop)"]
    DMA --> Gate{"Legal Gate\nAccepted?"}
    Gate -->|"No"| LegalDialog["DownloadLegalGateHelper"]
    LegalDialog -->|"Accepted"| Extract["HttpDownloadUrlExtractor"]
    LegalDialog -->|"Declined"| Close["Finish cleanly"]
    Gate -->|"Yes"| Extract
    Extract -->|"Valid http(s) URL"| DirectDialog["Direct Download Dialog\n(Pre-filled URL + Folder)"]
    Extract -->|"Invalid / Missing URL"| ErrToast["Toast Error\n(+ finish if cold-launched)"]
```

### 2. Scoped Intent Filters (Preventing Web Page Hijacking)
Attach three `<intent-filter>` blocks to `HttpDownloadInterceptAlias`:
1. **`ACTION_VIEW` by downloadable MIME type (`http` / `https`)**: Matches archive, installer/package, document, media (`video/*`, `audio/*`), disk image, and binary (`application/octet-stream`) MIME types. Explicitly omits `text/html` and `*/*`.
2. **`ACTION_VIEW` by downloadable file extension (`http` / `https`, `host="*"`)**: Matches common downloadable file extensions (`.zip`, `.rar`, `.7z`, `.tar`, `.gz`, `.bz2`, `.xz`, `.apk`, `.apks`, `.xapk`, `.exe`, `.msi`, `.dmg`, `.deb`, `.rpm`, `.pdf`, `.doc`, `.docx`, `.xls`, `.xlsx`, `.ppt`, `.pptx`, `.epub`, `.csv`, `.mp4`, `.mkv`, `.avi`, `.mov`, `.webm`, `.mp3`, `.flac`, `.wav`, `.ogg`, `.m4a`, `.iso`, `.img`, `.bin`) using `pathPattern` patterns that account for Android `PATTERN_SIMPLE_GLOB` multi-dot filenames (e.g., `app-v1.2.apk`).
3. **`ACTION_SEND` (`text/plain`)**: Enables `"Download with UFM"` in the Android Share sheet for any URL (including links without extensions or browsers that handle downloads internally).

### 3. Pure-Kotlin URL Extraction & Validation
Isolate URL extraction and validation into `HttpDownloadUrlExtractor.kt` with **zero Android framework imports** (`no android.util.Log`, `no android.net.Uri`) so it is 100% unit-testable in plain JUnit tests (`./gradlew testMobileGoogleDebugUnitTest`).

### 4. `UFMStandard` UI (Mobile & Android TV)
- **Inline Toggle Card**: Matches existing glass card design in `activity_download_manager.xml` (below Direct/Torrent cards) and `activity_download_manager_tv.xml` (left sidebar below Torrent card). Uses `SwitchMaterial` with `clickable="false"` and `focusable="false"` so the parent card handles clicks/D-pad presses cleanly without listener re-entrancy.
- **Explanatory Confirmation Popup**: Dedicated `UFMStandard` glass dialogs (`dialog_http_intercept_explain.xml` and `dialog_http_intercept_explain_tv.xml`) using `@drawable/bg_dialog_glass`, `R.style.UFM_Dialog`, transparent window background, 3 structured explanation points reusing existing drawables (`ic_download`, `ic_link`, `ic_share`, `ic_shield_check`), and stacked embedded buttons (**Enable** on top, **Cancel** below).

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/HttpDownloadUrlExtractor.kt` — Pure-Kotlin URL Extraction & Security Validator
- **What:** Extracts and validates `http://` / `https://` URLs from raw URLs or shared text payloads.
- **Key details:**
  - `const val MAX_SHARED_TEXT_LENGTH = 8192`
  - `const val MAX_URL_LENGTH = 4096`
  - `fun extractHttpUrl(rawText: String?): String?`: Rejects null/blank/oversized input, finds the first `http://` or `https://` token, trims trailing sentence punctuation (`.,;:!?)"]>'`), and validates via `isValidHttpUrl()`.
  - `fun isValidHttpUrl(url: String?): Boolean`: Validates scheme is strictly `http` or `https`, length <= 4096, no whitespace or control characters, parses via `java.net.URI`, and confirms non-blank host.
  - Pure JVM Kotlin — no `android.*` imports.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/HttpDownloadInterceptManager.kt` — Interception State & Component Coordinator
- **What:** Coordinates persisted preference state in `DownloadPreferencesManager` with Android's `PackageManager` component state for `HttpDownloadInterceptAlias`.
- **Key details:**
  - `const val ALIAS_CLASS_NAME = "za.kilowatch.ultimatefilemanager.download.HttpDownloadInterceptAlias"`
  - `fun isEnabled(context: Context): Boolean`
  - `fun setEnabled(context: Context, enabled: Boolean)`: Persists flag and calls `PackageManager.setComponentEnabledSetting(componentName, state, PackageManager.DONT_KILL_APP)`.
  - `fun syncComponentState(context: Context)`: Reconciles `PackageManager` enabled state with saved preference (invoked on backup restore and `DownloadManagerActivity.onCreate()`).

### `app/src/main/res/layout/dialog_http_intercept_explain.xml` — Mobile Explanatory Confirmation Dialog (`UFMStandard`)
- **What:** Frosted glass confirmation dialog shown every time the user switches HTTP download interception from off to on (Mobile).
- **Key details:**
  - Root `LinearLayout` with `android:background="@drawable/bg_dialog_glass"`, `padding="24dp"`.
  - 56dp frosted icon badge (`@drawable/bg_btn_icon_frosted` + `@drawable/ic_download`), title (`20sp`, `sans-serif-black`), subtitle (`13sp`).
  - Frosted `MaterialCardView` (`@color/mobile_glass_card`, `16dp` corner radius, `1dp` `@color/mobile_glass_stroke`) containing 3 icon+title+description rows (`ic_link`, `ic_share`, `ic_shield_check`).
  - Stacked embedded buttons: `btnInterceptEnable` (`@style/Widget.Material3Expressive.Button`, 48dp, `app:backgroundTint="?attr/colorPrimary"`, 12dp radius) above `btnInterceptCancel` (`@style/Widget.Material3Expressive.Button.TextButton`, 44dp, `@color/mobile_text_secondary`).

### `app/src/main/res/layout/dialog_http_intercept_explain_tv.xml` — Android TV Explanatory Confirmation Dialog (`UFMStandard`)
- **What:** TV-optimized glass confirmation dialog shown when enabling HTTP download interception on Android TV.
- **Key details:**
  - Root `LinearLayout` with `android:layout_width="650dp"`, `android:background="@drawable/bg_dialog_glass"`.
  - Compact horizontal header (40dp frosted badge + title/subtitle) + `NestedScrollView` with the 3 explanation points styled with `@color/tv_glass_white_10`, `@color/tv_glass_border_strong`, and `@color/tv_accent` icons so it fits 480dp/540dp TV heights cleanly.
  - Stacked embedded TV buttons with explicit D-pad focus wiring:
    - `btnInterceptEnable` (`@drawable/selector_tv_button_yellow`, `app:backgroundTint="@null"`, `@color/tv_button_focused_yellow_text`, `focusable="true"`).
    - `btnInterceptCancel` (`@drawable/selector_tv_button`, `app:backgroundTint="@null"`, `@color/tv_button_text_selector`, `focusable="true"`).

### `app/src/test/java/za/kilowatch/ultimatefilemanager/download/HttpDownloadUrlExtractorTest.kt` — Unit Tests
- **What:** Plain-JUnit unit tests covering URL extraction, security validation, and edge cases.
- **Key details:** Tests valid `http://` & `https://` URLs, query parameters, URLs embedded in shared text, trailing punctuation stripping, rejection of `file://`, `content://`, `javascript:`, `ftp://`, blank/malformed strings, control characters, and oversized payloads.

---

## Files to Modify

### `app/src/main/AndroidManifest.xml` (around lines 1422–1450)
- **What:** Add `android:launchMode="singleTop"` to `DownloadManagerActivity` and declare `<activity-alias android:name=".download.HttpDownloadInterceptAlias">`.
- **Key details:**
  - `android:targetActivity=".download.DownloadManagerActivity"`
  - `android:enabled="false"`
  - `android:exported="true"`
  - `android:label="@string/download_intercept_chooser_label"`
  - Three `<intent-filter>` blocks: downloadable HTTP/HTTPS MIME types (`ACTION_VIEW`), downloadable HTTP/HTTPS path patterns (`ACTION_VIEW`), and `ACTION_SEND` (`text/plain`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadPreferencesManager.kt` (lines 15–86)
- **What:** Add persistence for the HTTP download interception toggle.
- **Key details:**
  - Expose `const val PREFS_NAME = "ufm_download_prefs"`.
  - Add `private const val KEY_HTTP_INTERCEPT_ENABLED = "key_http_intercept_enabled"`.
  - Add `fun isHttpInterceptEnabled(context: Context): Boolean` (default `false`).
  - Add `fun setHttpInterceptEnabled(context: Context, enabled: Boolean)`.

### `app/src/main/res/layout/activity_download_manager.xml` (lines 186–205)
- **What:** Add the inline `UFMStandard` glass toggle card (`cardHttpIntercept`) between `layoutTopCards` and `txtTransfersHeader`.
- **Key details:**
  - Compact `MaterialCardView` (`@color/mobile_glass_card`, `14dp` radius, `1dp` `@color/mobile_glass_stroke`, `clickable="true"`, `focusable="true"`).
  - Contains 38dp frosted `ic_download` badge, title (`@string/download_intercept_title`), status subtitle (`txtHttpInterceptStatus`), and `SwitchMaterial` (`switchHttpIntercept`, `clickable="false"`, `focusable="false"`).
  - Update `txtTransfersHeader` top constraint to `@id/cardHttpIntercept`.

### `app/src/main/res/layout/activity_download_manager_tv.xml` (lines 172–272)
- **What:** Add the inline `UFMStandard` TV glass toggle card (`cardHttpIntercept`) in the left sidebar below `cardTorrentDownloads`.
- **Key details:**
  - `MaterialCardView` (`@color/tv_glass_white_10`, `14dp` radius, `1dp` `@color/tv_glass_border`, `foreground="@drawable/selector_tv_card"`, `clickable="true"`, `focusable="true"`).
  - Contains frosted icon badge, title, `txtHttpInterceptStatus`, and `SwitchMaterial` (`switchHttpIntercept`, `clickable="false"`, `focusable="false"`).
  - Update D-pad focus chain: `cardTorrentDownloads` ↔ `cardHttpIntercept` ↔ `rowDownloadLocation`, and `nextFocusRight="@id/recyclerDownloads"`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadManagerActivity.kt` (lines 55–410)
- **What:** Wire up the inline toggle card, explanatory confirmation popup, warm/cold external HTTP & Share intent handling, and dialog deduplication.
- **Key details:**
  - Sync component state on `onCreate()` via `HttpDownloadInterceptManager.syncComponentState(this)`.
  - Bind `cardHttpIntercept`, `switchHttpIntercept`, `txtHttpInterceptStatus` and update visual state via `updateHttpInterceptToggleUi()`.
  - On card click:
    - If currently enabled → call `HttpDownloadInterceptManager.setEnabled(this, false)` and update UI immediately.
    - If currently disabled → call `showHttpInterceptExplanationDialog()` (shows `dialog_http_intercept_explain` or `_tv`, `R.style.UFM_Dialog`, transparent window). Confirming calls `HttpDownloadInterceptManager.setEnabled(this, true)` and updates UI; cancelling/dismissing leaves it disabled.
  - Track `private var activeDirectDownloadDialog: Dialog? = null` and dismiss any existing instance before showing a new one.
  - Enhance `handleIncomingIntent(intent: Intent?)`:
    - Handle `Intent.ACTION_SEND` (`text/plain`): check `HttpDownloadInterceptManager.isEnabled(this)`, extract URL via `HttpDownloadUrlExtractor.extractHttpUrl(...)`; if valid, open `showDirectDownloadInputDialog(preselectedUrl = url)`; if invalid/missing, show toast (`R.string.download_intercept_invalid_url`) and call `finish()` if `isTaskRoot` (cold-launched).
    - Handle `Intent.ACTION_VIEW` with `http`/`https`: check `HttpDownloadInterceptManager.isEnabled(this)` (unless launched internally with an explicit internal extra if ever added), validate via `HttpDownloadUrlExtractor.isValidHttpUrl(...)`; if valid, open `showDirectDownloadInputDialog(preselectedUrl = url)`; if invalid, show toast and finish if `isTaskRoot`.
  - In `onNewIntent(intent)`: run through `DownloadLegalGateHelper.checkAndGate(this) { handleIncomingIntent(intent) }` so warm launches also enforce the Legal Gate.
  - Also clean up any dismissed `activeDirectDownloadDialog` reference in `onDismissListener` / `onDestroy()`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` (lines 256–295, 596–655, 769–774)
- **What:** Register `ufm_download_prefs` in Settings Backup & Restore and sync component state on restore.
- **Key details:**
  - In `getAvailableBackupItems()`: `add(DownloadPreferencesManager.PREFS_NAME, context.getString(R.string.backup_pref_download_manager))`
  - In `parseBackupContent()` `prefsMapping`: `DownloadPreferencesManager.PREFS_NAME to R.string.backup_pref_download_manager`
  - In `performRestore()` after restoring `shared_preferences`: call `HttpDownloadInterceptManager.syncComponentState(context)` so the alias enabled state immediately matches the restored preference.

### `app/src/main/res/values/strings.xml`
- **What:** Add translatable English string resources (no existing keys modified).
- **Key details:**
  - `download_intercept_chooser_label`: `"Download with UFM"`
  - `download_intercept_title`: `"Intercept HTTP downloads"`
  - `download_intercept_subtitle_on`: `"Active — captures file links & Share URLs"`
  - `download_intercept_subtitle_off`: `"Disabled — tap to capture browser links"`
  - `download_intercept_dialog_title`: `"Intercept HTTP Downloads"`
  - `download_intercept_dialog_subtitle`: `"Let UFM handle downloadable web links even when closed"`
  - `download_intercept_point_links_title`: `"Downloadable File Links"`
  - `download_intercept_point_links_desc`: `"UFM will appear as a download option when you tap HTTP/HTTPS file links (such as ZIP, APK, PDF, MP4, or ISO) in browsers and other apps — even when UFM is closed."`
  - `download_intercept_point_share_title`: `"Share from Any App"`
  - `download_intercept_point_share_desc`: `"UFM will also appear in the Share menu as \"Download with UFM\" so you can send any link directly to the Download Manager, including links without file extensions or from browsers with built-in downloaders."`
  - `download_intercept_point_confirm_title`: `"Always Confirm First"`
  - `download_intercept_point_confirm_desc`: `"Every intercepted link opens the pre-filled Download dialog so you can review the URL and save folder before starting. You can disable this anytime."`
  - `download_intercept_btn_enable`: `"Enable"`
  - `download_intercept_invalid_url`: `"No valid HTTP or HTTPS download link found"`
  - `download_intercept_disabled_notice`: `"HTTP download interception is disabled in Download Manager"`
  - `backup_pref_download_manager`: `"Download Manager Settings"`
- Note: Verified no overrides exist in `app/src/foss/res/` or `app/src/tv/res/` for any download layouts or strings.

### `CHANGELOG.md`
- **What:** Batched `### Added` entry under the current top version header at the end of `/implement` (no version bump).

---

## Data Model
No Room database schema changes. One new boolean preference in existing SharedPreferences file `ufm_download_prefs`:

| Prefs File | Key | Type | Default | Backed Up |
|---|---|---|---|---|
| `ufm_download_prefs` | `key_http_intercept_enabled` | `Boolean` | `false` | Yes (`SettingsBackupManager`) |

---

## Dependencies
- **No new third-party dependencies.** Uses existing Android SDK (`PackageManager`, `ComponentName`, `Intent`), Material Components (`MaterialCardView`, `MaterialButton`, `SwitchMaterial`), and existing drawables (`ic_download`, `ic_link`, `ic_share`, `ic_shield_check`).
- **R8 / ProGuard impact:** None. `HttpDownloadInterceptAlias` is declared in `AndroidManifest.xml` (automatically kept by AAPT2 generated ProGuard rules). No custom keep rules needed.

---

## Test Plan
1. **Unit Tests (`./gradlew testMobileGoogleDebugUnitTest`):**
   - `HttpDownloadUrlExtractorTest`: Valid `http`/`https` URLs, query strings, embedded URLs in shared text, trailing punctuation cleanup, rejection of `file://`, `content://`, `javascript:`, `ftp://`, blank/malformed inputs, control characters, and oversized strings (>8192 chars).
   - `DownloadPreferencesManagerTest`: Existing tests continue passing.
2. **Build Verification:**
   - `./gradlew assembleMobileGoogleDebug` and `./gradlew assembleTvGoogleDebug` (and `foss` check) compile cleanly with zero resource/manifest errors.
3. **Localization Verification:**
   - `python -u translate_strings.py verify` passes with all new strings synced across all locale `strings.xml` files.
4. **Device / Manual Verification (Mobile & Android TV):**
   - **Fresh/Default state:** Confirm toggle is OFF by default and UFM does not appear in browser link choosers or Share sheet.
   - **Explanatory popup:** Toggle ON → glass popup appears (`UFMStandard`), Cancel/Back keeps toggle OFF; toggle ON again → popup appears again → tap Enable → toggle turns ON.
   - **Closed-app link interception:** Force-stop UFM → tap a `.zip`/`.apk`/`.pdf` HTTP/HTTPS link → choose `"Download with UFM"` → Download Manager opens with Direct Download dialog pre-filled.
   - **Closed-app Share interception:** Force-stop UFM → Share a URL (and text containing a URL) to `"Download with UFM"` → pre-filled dialog opens. Share plain text without a URL → toast shown and app closes back to previous app.
   - **Warm launch:** With Download Manager already open, share another URL → updates dialog cleanly without stacking activities or dialogs.
   - **Disable immediately:** Toggle OFF → verify UFM disappears from system choosers without restarting the app.
   - **Legal Gate & Backup/Restore:** Verify first-use Legal Gate preserves intercepted URL on acceptance; verify Settings Backup export/import restores toggle and syncs alias state.
   - **Android TV:** Verify D-pad navigation across sidebar toggle card, glass confirmation dialog, and pre-filled Direct Download dialog.

---

## Risks & Mitigations
- **Risk:** Android `PATTERN_SIMPLE_GLOB` (`android:pathPattern`) fails to match URLs containing multiple dots before the extension (e.g., `/releases/app-1.2.3.apk` with `.*\\.apk`).
  - **Mitigation:** Declare both `.*\\.<ext>` and multi-dot patterns (`.*\\..*\\.<ext>`, `.*\\..*\\..*\\.<ext>`) alongside the MIME-type `ACTION_VIEW` filter and `"Download with UFM"` `ACTION_SEND` fallback.
- **Risk:** Overly broad intent filters could cause UFM to appear for ordinary web browsing links (`https://example.com/page`).
  - **Mitigation:** Never register `text/html` or `*/*` on `ACTION_VIEW` HTTP/HTTPS filters; only match explicit downloadable MIME types and downloadable file extensions.
- **Risk:** Some mobile browsers (e.g., Chrome) handle HTTP downloads internally without firing an Android `ACTION_VIEW` chooser.
  - **Mitigation:** Support `ACTION_SEND` (`"Download with UFM"`) in the Share menu and explicitly explain this in the confirmation popup so users know they can share any link directly to UFM.
- **Risk:** Restoring a Settings Backup on a new device writes `ufm_download_prefs` directly to SharedPreferences without invoking the UI toggle, leaving `HttpDownloadInterceptAlias` disabled in `PackageManager`.
  - **Mitigation:** Call `HttpDownloadInterceptManager.syncComponentState(context)` at the end of `SettingsBackupManager.performRestore()` and also in `DownloadManagerActivity.onCreate()`.
- **Risk:** Untrusted external apps sending malformed, non-HTTP, or huge `EXTRA_TEXT` payloads to the exported alias.
  - **Mitigation:** Strictly cap input length (8 KB text / 4 KB URL), validate scheme is exclusively `http`/`https` with a valid host via `HttpDownloadUrlExtractor`, and reject everything else gracefully.
