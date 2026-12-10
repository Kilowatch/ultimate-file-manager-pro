# Implementation Plan: Root Storage Reliability on Android 17+ & Rooted Emulator Test Environment

## Goals
Deliver every requirement from `.plans/spec.md` and `.plans/clarifications.md`:
1. **Fix Root Storage empty-folder & Android 17+ listing failures** across Magisk, KernelSU/KSU-Next, APatch, and standard `su` (fixing silent `Success(emptyList())` on unparseable `ls -la`, discarded entries on partial SELinux exit codes, uncaptured `stderr`, directory-symlink listing, `stat` BusyBox `%N` traps & per-file fork storms, and `SafFile.cleanSafPath("/") == ""`).
2. **Make Root Storage file operations & container navigation reliable** across Mobile Standalone, Tabbed, and Twin Window modes (copy, move, delete bypassing Recycle Bin, rename, create, open/stage without hardcoded `su` or 0-byte truncation, chmod/properties, breadcrumbs, drive picker, and tab session preservation).
3. **Accurate 3-state Root Status & Diagnostics**:
   - Distinguish **Not Rooted**, **Root Detected (Not Granted)**, and **Rooted (Access Granted)** passively on About open, with tap-to-probe on Mobile and passive-only TV Root Status on Android TV About (preserving Mobile-only Root Storage `SEC-POLICY`).
   - Add concise technical diagnostics + **Copy Diagnostics** button in About Root Status dialog and Root Storage error state.
   - Allow requesting & auto-enabling Root Access directly from the Root Storage error state when the Settings toggle is OFF, and stop locking out KernelSU/APatch/hidden-Magisk users in Settings.
4. **Provision a repeatable Android 17 rooted emulator environment** in `F:\Share\UFM\Emulator` using the local Android Studio SDK (`system-images;android-37.0;google_apis;x86_64` with `adb root` + grant/deny test toggles + optional Magisk `rootAVD` patch script), with large AVD/image artifacts excluded in `.gitignore`.

---

## Architecture Overview

```mermaid
flowchart TD
    UI["FileBrowserActivity / FileBrowserFragment\n(Standalone, Tabbed, Twin Window - Mobile Only)"]
    About["AboutActivity (nonfoss + foss)\nMobile (passive + tap-to-probe) & TV (passive only)"]
    Settings["SettingsActivity (Mobile Only)\nRoot Toggle + Never Lock Out Hidden Root"]

    Engine["RootShellWrapper\n- libsu Shell (mount-master -> standard fallback)\n- Separate stdout/stderr capture (.to(out, err))\n- Batched stat -> command ls -la / fallback\n- Partial-error tolerance + parse-failure detection\n- Resolved su path + safe stream wrapper"]
    Parser["RootListingParser (Pure Kotlin / JUnit)\n- Batched stat builder (no %N trap)\n- Resilient ls -la parser (Toybox/BusyBox/SELinux/ANSI)\n- Symlink-dir resolution + real timestamps\n- Parse-failure vs genuinely-empty detection"]
    Detector["RootDetector + RootAccessState\n- 3 states: NOT_ROOTED / DETECTED_NOT_GRANTED / GRANTED\n- No busybox false positive\n- RootDiagnostics snapshot for UI & Copy"]

    UI --> Engine
    UI --> Detector
    About --> Detector
    Settings --> Detector
    Settings --> Engine
    Engine --> Parser
```

### Key Architectural Decisions
1. **Separate `stdout` & `stderr` capture in `RootShellWrapper`**: Use `shell.newJob().add(cmd).to(stdout, stderr).exec()` (never `FLAG_REDIRECT_STDERR` globally) so `stat`/`ls` stdout stays unpolluted while `stderr` accurately drives `PERMISSION_DENIED`, `TIMEOUT`, and `RootDiagnostics`.
2. **Fast, resilient 2-tier root listing**:
   - **Tier 1 (Primary):** Single batched `stat` invocation (passing glob matches or `find -maxdepth 1` without per-file `$()` subshells, avoiding BusyBox literal `%N` by printing `$f` directly + `readlink "$f"` only for symlinks, and resolving `[ -d "$f" ]` for directory symlinks).
   - **Tier 2 (Fallback):** `LC_ALL=C command ls -la '<safePath>/'` (trailing `/` so symlinked directories like `/etc`, `/bin`, `/vendor` list their contents; `command ls` bypasses color aliases; strip ANSI escapes defensively; parse both ISO and classic dates + partial `?` lines).
   - **Partial-error tolerance:** If stdout yields valid parsed entries even when exit code is non-zero (common on Android 14–17 `/` or `/proc` due to 1–2 SELinux-restricted mounts), return `RootListResult.Success(parsed)`.
   - **Never fake empty on parse failure:** If `ls -la` returns non-empty output (excluding `total ...`, `.`, `..`) yet 0 entries parse, return `RootListResult.Failure(RootFailureReason.PARSE_FAILED, ...)` with a sanitized stdout/stderr sample instead of `Success(emptyList())`.
3. **Preserve `SafFile.cleanSafPath("/") == "/"`**: Fix `SafFile.kt:103` so root path `/` is never stripped to `""`, resolving Tabbed Mode, Twin Window, and Drive Picker silent fallbacks to Internal Storage.
4. **Safe Root Streams & Staging**: Resolve the active `su` executable path (via `which su` inside the active root shell or known paths fallback) instead of hardcoded `"su"`, check stream process exit codes & drain stderr on close, and wait for process exit in `RootStagingManager` before `mv` to eliminate 0-byte truncation and write/rename races.
5. **Preserve Mobile-Only Root Storage `SEC-POLICY` (Q1)**: Keep `RootPreferenceManager.isRootEnabled` returning `false` on Android TV; add passive-only Root Status card to both `activity_about_tv.xml` files (`main` and `foss`) using standard TV card/dialog focus styling (`dialog_support_message_tv.xml`, `selector_tv_card`, `selector_tv_button_yellow`, `ColorblindPalette`).
6. **Self-Contained Emulator Workspace in `F:\Share\UFM\Emulator`**: Store AVD data under `F:\Share\UFM\Emulator\avd` via `ANDROID_AVD_HOME`, target `system-images;android-37.0;google_apis;x86_64` (Android 17, verified available in local SDK), provide PowerShell scripts for setup, launch, root grant/deny simulation, UFM APK deployment/testing, and optional `rootAVD` Magisk patching.

---

## Files to Create

### `F:\Share\UFM\Emulator\setup-emulator.ps1` — Provision Android 17 Rooted AVD
- **What:** Checks Android Studio SDK (`ANDROID_HOME` / `LOCALAPPDATA\Android\Sdk`), installs `system-images;android-37.0;google_apis;x86_64` (with fallback flag for `android-36`), accepts licenses, and creates AVD `UFM_Root_API37` inside `F:\Share\UFM\Emulator\avd` (`ANDROID_AVD_HOME=F:\Share\UFM\Emulator\avd`) with hardware profile `pixel_8`, 4GB RAM, 8GB userdata.

### `F:\Share\UFM\Emulator\launch-emulator.ps1` — Launch & Verify Rooted Emulator
- **What:** Launches `UFM_Root_API37` with `ANDROID_AVD_HOME=F:\Share\UFM\Emulator\avd`, `-writable-system` (optional switch for Magisk/remount tests), waits for `sys.boot_completed=1`, runs `adb root`, verifies `su 0 id` / `uid=0(root)`, and prints ADB status.

### `F:\Share\UFM\Emulator\toggle-root-test.ps1` — Simulate Root Granted / Denied & Deploy UFM
- **What:** Helper script supporting `-Mode granted|denied|status` to test both root-granted and root-denied flows on the emulator, plus `-InstallApk <path>` to build/install and launch UFM directly for verification.

### `F:\Share\UFM\Emulator\patch-magisk-rootavd.ps1` — Optional Magisk Patching Helper
- **What:** Optional repeatable helper that downloads/runs `rootAVD` against the `android-37.0;google_apis;x86_64` ramdisk in `F:\Share\UFM\Emulator\tmp\rootAVD` and installs Magisk Manager APK so developers can also test real interactive Magisk superuser grant/deny popups.

### `F:\Share\UFM\Emulator\README.md` — Emulator Testing Guide
- **What:** Step-by-step guide for creating, launching, toggling root-granted vs. root-denied, optional Magisk patching, and verifying all UFM Root Storage acceptance criteria on Android 17.

---

## Files to Modify

### 1. Root Engine & Data Model
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/RootListingParser.kt`
- **What:** Upgrade `RootFailureReason`, `RootListResult`, command builder, and `stat`/`ls` parsers.
- **Key details:**
  - Add `PARSE_FAILED` and `ROOT_DISABLED` to `RootFailureReason`.
  - Add `data class RootDiagnostics(...)` (pure Kotlin, zero `android.util.Log` imports so plain JUnit runs cleanly).
  - Refactor `buildStatListCommand(path)` (lines 66–89): avoid BusyBox literal `%N` trap by never relying on `%N` for filenames (print `$f` directly, and for symlinks append `readlink "$f"`), use `[ -d "$f" ]` for directory symlinks, handle empty directories cleanly without printing unexpanded globs.
  - Fix `parseStatOutput` (lines 95–163): do not strip legitimate filename quotes unconditionally; only split `" -> "` when `isSymlink` is true; ignore literal `%N`.
  - Upgrade `parseLsOutput` (lines 40–50, 169–220): strip ANSI escape sequences; tolerate missing link count or `?` metadata columns on partial SELinux errors; parse actual ISO & classic timestamps instead of hardcoding `nowMs`; accept optional symlink-dir resolution map so directory symlinks are marked `isDir = true`.
  - Add `hasUnparsedNonTrivialLines(lines: List<String>, parsedCount: Int): Boolean` to distinguish genuinely empty directories from parse failures.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/RootShellWrapper.kt`
- **What:** Fix shell execution, stderr capture, listing fallback, `isAuthorized`, `isRootPath`, stream safety, and diagnostics.
- **Key details:**
  - Add `CommandResult(code: Int, stdout: List<String>, stderr: List<String>)` and `runCommandDetailed(shell, cmd)` using `shell.newJob().add(cmd).to(out, err).exec()`.
  - Track `lastDiagnostics: RootDiagnostics` (active shell state, mount-master vs standard `su`, resolved `su` path, last exit code, last stderr/stdout sample).
  - Fix `getActiveShell` (lines 41–111): avoid double-prompting on explicit user denial (only fall back from `FLAG_MOUNT_MASTER` to standard `su` when mount-master flag is unsupported/fails cleanly, not when root itself was denied, or record reason clearly); resolve and cache `resolvedSuPath` (via `command -v su` / known paths) once shell is acquired.
  - Fix `isAuthorized(context)` (lines 128–144): when `context == null`, never spawn `su` passively (check cached `managedShell` only, respecting SEC-POLICY #2); add `isShellActive(): Boolean` (strictly non-blocking, main-thread safe).
  - Fix `isRootPath(path)` (lines 149–172): fix boundary checks (`path == "/storage" || path.startsWith("/storage/")`, `path == "/sdcard" || path.startsWith("/sdcard/")`, etc.), stop excluding `/mnt/media_rw` (requires root on Android 11–17), and exclude app's entire internal `cacheDir` & `filesDir` safely with boundary checks.
  - Fix `listFilesDetailed(path)` (lines 240–303):
    - Check `RootPreferenceManager.isRootEnabled` when context is provided (or return `ROOT_DISABLED`).
    - On `stat` and `LC_ALL=C command ls -la '$lsTarget'` (with trailing `/` for directory symlinks), tolerate non-zero exit codes whenever valid stdout entries were parsed.
    - When `ls` runs as fallback and symlink entries exist, batch-resolve directory symlinks (`[ -d "$p" ]`) in a single shell command so `/etc`, `/bin`, `/vendor`, `/sdcard` open as folders.
    - If `ls` outputs non-trivial lines that yield 0 parsed entries, return `RootListResult.Failure(RootFailureReason.PARSE_FAILED, ...)` with diagnostics — NEVER `Success(emptyList())`.
  - Fix `openInputStream` / `openOutputStream` (lines 475–517): use `resolvedSuPath` (not hardcoded `"su"`), wrap returned streams to drain `errorStream` on a background reader, wait for exit code on `close()`, throw `IOException` on non-zero exit (eliminating silent 0-byte truncation), and destroy process on error.
  - Fix `chmod` / `chown` (lines 392–407) to validate/quote `mode`, `owner`, `group`; fix `remount` (lines 412–417) to skip unnecessary remounts on `/data` and resolve actual mount point via `df` / `stat`; fix `readText` (lines 522–526) to use `openInputStream`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/RootFile.kt`
- **What:** Normalize trailing slashes in `parentPath` (lines 23, 31–35) so `posixPath` never contains `//`, and ensure `listFiles()` returns `null` on `RootListResult.Failure` instead of empty array (matching `java.io.File` contract).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/RootStagingManager.kt`
- **What:** Ensure `openOutputStream(tempPath).use { ... }` awaits process exit & verifies exit code `0` before `mv -f` (lines 305–330), and never sets `writeSuccess = true` when the write fails (e.g. `EROFS`).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/SafFile.kt`
- **What:** Preserve `"/"` in `cleanSafPath` (line 103) and handle `cleanParent == "/"` in `combineSafPath` (line 109) so `/` is never stripped to `""`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/util/RootDetector.kt`
- **What:**
  - Remove `"busybox"` from `targets` (line 164) so unrooted devices with BusyBox are not falsely marked as rooted.
  - Add `enum class RootAccessState { NOT_ROOTED, ROOT_DETECTED_NOT_GRANTED, ROOTED_GRANTED }` and passive `getAccessState(context): RootAccessState` (zero `su` calls: checks `RootPreferenceManager.isRootEnabled` + `RootShellWrapper.isShellActive()` + `detect(context).isRooted` + `getLastGrantedTime`).
  - Add `buildDiagnosticReport(context, failure: RootListResult.Failure? = null): String` combining device model, Android API/release, UFM version, detected root type/binaries/packages, access state, mount-master mode, and last failure exit code/stderr/sample.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/RootPreferenceManager.kt`
- **What:** Keep Mobile-only `SEC-POLICY` (`isTvDevice` -> `false`); add `requestAndEnableRootAccess(context, callback)` helper that requests `su` via `RootShellWrapper.getActiveShell(forceRefresh = true)`, enables `KEY_ROOT_ENABLED = true` on grant, records `KEY_ROOT_LAST_GRANTED`, and returns structured failure reason/diagnostics on denial.

---

### 2. Browser Containers & File Operations (Mobile: Standalone, Tabbed, Twin Window)
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt`
- **What:**
  - Fix `badgeStorageType` (lines 5737–5748) to show `"ROOT"` when `isRootStorage || currentDir is RootFile || RootShellWrapper.isRootPath(currentDir.absolutePath)`.
  - Fix `loadDirectory` (lines 5805–5838): if `isRootDir` and `!RootPreferenceManager.isRootEnabled(this)`, set `lastRootError = RootListResult.Failure(RootFailureReason.ROOT_DISABLED, ...)` and show the actionable Root Error state (Q4) instead of silently listing or showing empty.
  - Upgrade `updateEmptyState` root error branch (lines 7440–7471):
    - Handle `ROOT_DISABLED`, `NOT_AUTHORIZED`, `SHELL_UNAVAILABLE`, `PERMISSION_DENIED`, `TIMEOUT`, `PARSE_FAILED`, `COMMAND_FAILED` with clear user-friendly guidance (including Magisk/KernelSU/APatch DenyList/umount hints).
    - Wire `btnEnableElevated` to `RootPreferenceManager.requestAndEnableRootAccess(...)` (so granting root auto-enables Settings toggle per Q4) and reload directory on success.
    - Wire secondary button (`btnGrantSaf` repurposed when in root error state, or dedicated `btnCopyRootDiagnostics`) to **Copy Diagnostics** to clipboard with Toast confirmation (Q3).
  - Fix `performDelete` (lines 4376–4452): bypass Recycle Bin for root files (`RootFile` / `RootShellWrapper.isRootPath`) and permanently delete via `RootShellWrapper.delete()` (with clear confirmation/warning since Recycle Bin cannot store root system files).
  - Fix health check (lines 7984–7985): skip `File(rootPath).canRead()` check when `isRootStorage`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt`
- **What:**
  - Mirror all `FileBrowserActivity` improvements for Tabbed Mode and Twin Window (zero Activity casts!):
    - Fix `onViewCreated` (lines 466–546) & `showDrivePicker` (lines 4922–4929) to construct `RootFile("", "")` for `"/"` and work seamlessly with fixed `SafFile.cleanSafPath("/")`.
    - Fix `loadDirectory` (lines 3115–3273) to check `RootPreferenceManager.isRootEnabled(ctx)` -> `ROOT_DISABLED` error state when OFF.
    - Upgrade `updateEmptyState` (lines 5087–5119) with the same actionable Root Error state, **Request Root / Retry** (auto-enabling Root Access on grant), concise diagnostic summary, and **Copy Diagnostics** button.
    - Fix Vault encrypt-move delete (lines 5964–5974) to use `RootShellWrapper.delete()` for root files.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TabbedBrowserActivity.kt` & `TabSessionManager.kt`
- **What:**
  - `TabbedBrowserActivity.resolveStorageMountRoot` (lines 1016–1045): recognize `"/"` and `RootShellWrapper.isRootPath(path)` and return `"/"` instead of `internalRoot`.
  - `TabbedBrowserActivity.updateBreadcrumbs` (lines 1066–1070): preserve leading `/` when `tab.rootPath == "/"` so clicking breadcrumb segments passes `"/system"` instead of `"system"`.
  - `TabSessionManager.validateAndPrune` (lines 132–141): when `tab.rootPath == "/"` or `RootShellWrapper.isRootPath(tab.path)`, keep the tab if `RootPreferenceManager.isRootEnabled(context)` instead of failing on unprivileged `File("/").canRead()`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowActivity.kt`
- **What:**
  - `isPathAccessible` (lines 175–180): allow root paths when `RootPreferenceManager.isRootEnabled(this)` (do not require `isFullStoragePermissionGranted()` or unprivileged `File(path).exists()`).
  - `onCloseTwinWindow` (lines 490–497): pass `EXTRA_IS_ROOT_STORAGE = true` when closing to Standalone on a root path.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/DeleteFlowDialogHelper.kt`
- **What:** In `deleteLocalItemsWithRules` (lines 253–271), route `RootFile` / `RootShellWrapper.isRootPath` items directly to permanent delete via `RootShellWrapper.delete()` instead of `RecycleBinManager.moveToTrash()`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FilePropertiesBottomSheet.kt`
- **What:** Wire an optional **Edit Permissions (chmod)** action on the existing POSIX permissions row for root files (using a clean `UFMStandard` glass dialog with octal/rwx validation calling `RootShellWrapper.chmod`), fulfilling FR-05.

---

### 3. About Screen (Mobile + TV, Non-FOSS + FOSS) & Settings Screen (Mobile)
#### `app/src/nonfoss/java/za/kilowatch/ultimatefilemanager/settings/AboutActivity.kt` & `app/src/foss/java/za/kilowatch/ultimatefilemanager/settings/AboutActivity.kt`
- **What:**
  - Call `setupRootStatus()` on **both Mobile and TV** (removing `if (!isTv)` gate), keeping it **100% passive on open** (Q2):
    - Mobile shows all 3 states: **Not Rooted**, **Root Detected (Not Granted)**, **Rooted (Access Granted)** using `RootDetector.getAccessState(this)`.
    - TV shows passive detection state (**Not Rooted** vs **Root Detected (Mobile-only)** / passive type) without invoking `su`.
  - Upgrade `showRootDiagnosticsDialog()`:
    - Inflate `R.layout.dialog_support_message_tv` on TV and `R.layout.dialog_support_message` on Mobile, with full TV Focus & Button Readability styling (`selector_tv_button_yellow`, `selector_tv_button`, `ColorblindPalette.focusFillText`, `btnPositive.requestFocus()`).
    - Display concise diagnostic summary (`RootDetector.buildDiagnosticReport(this)`).
    - Include **Copy Diagnostics** button (Q3).
    - On **Mobile only**, include **Test / Request Root** button that actively invokes `RootPreferenceManager.requestAndEnableRootAccess(...)` and refreshes both the dialog and About screen Root Status immediately (FR-03, Q2).

#### `app/src/main/res/layout/activity_about_tv.xml` & `app/src/foss/res/layout/activity_about_tv.xml`
- **What:** Add a passive `cardRootStatus` `MaterialCardView` in the TV About screen matching the exact TV card styling (`selector_tv_card`, `tv_glass_white_10`, `tv_glass_border`, `bg_glass_card`, bright `tv_text_primary` / `tv_text_secondary`, D-pad focusable).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`
- **What:**
  - Lines 1763–1796: Do NOT hard-disable `switchRootAccess` when passive `RootDetector.isRooted()` is `false` — instead show a helpful subtitle (e.g. "No root binary detected passively — tap to test KernelSU / APatch / hidden Magisk") so hidden-root users can still trigger `requestRootPermission()`.
  - Lines 1854–1882: Include concise diagnostics + **Copy Diagnostics** in `showRootDeniedDialog(errorMsg)`.

---

### 4. Strings, `.gitignore`, & Documentation
#### `app/src/main/res/values/strings.xml` (and `values-*/strings.xml` cleanup if any existing key is modified)
- **What:** Add new English string keys for:
  - 3-state root status (`root_status_granted`, `root_status_detected_not_granted`, `root_status_tv_passive_note`)
  - Diagnostics & actions (`root_copy_diagnostics`, `root_diagnostics_copied`, `root_test_request_action`, `root_error_desc_disabled`, `root_error_desc_parse_failed`, `root_enable_and_retry`)
  - Settings unblocked hidden-root subtitle (`settings_root_access_try_hidden`)
  - Chmod dialog strings (`root_chmod_title`, `root_chmod_hint`, `root_chmod_invalid`, `root_chmod_success`, `root_chmod_failed`)
- **Rule:** If any existing English string key is modified, delete that key from all 18 `app/src/main/res/values-*/strings.xml` files per `.agents/AGENTS.md`. Prefer adding new keys to preserve existing translations.

#### `.gitignore`
- **What:** Add entries ignoring `Emulator/avd/`, `Emulator/tmp/`, `Emulator/*.img`, `Emulator/*.qcow2`, `Emulator/*.lock` while keeping `Emulator/*.ps1` and `Emulator/README.md` tracked.

#### `CHANGELOG.md`
- **What:** Batched entry under current top version header (no version bump) at end of `/implement`.

---

## Data Model

```kotlin
// Pure Kotlin (no android.util.Log) in RootListingParser.kt
enum class RootFailureReason {
    ROOT_DISABLED,
    NOT_AUTHORIZED,
    SHELL_UNAVAILABLE,
    PERMISSION_DENIED,
    COMMAND_FAILED,
    PARSE_FAILED,
    TIMEOUT
}

data class RootDiagnostics(
    val path: String = "",
    val mountMasterActive: Boolean = false,
    val suPath: String = "",
    val reason: RootFailureReason? = null,
    val exitCode: Int = 0,
    val stderrSummary: String = "",
    val stdoutSample: String = ""
)

// In RootDetector.kt
enum class RootAccessState {
    NOT_ROOTED,
    ROOT_DETECTED_NOT_GRANTED,
    ROOTED_GRANTED
}
```

---

## Dependencies
- **No new Gradle dependencies required.** Uses existing `libsu:6.0.0` (`com.github.topjohnwu.libsu:core`) and Android Studio SDK tools (`sdkmanager`, `avdmanager`, `emulator`, `adb`) already installed at `C:\Users\Nibiru\AppData\Local\Android\Sdk`.
- **R8 Compliance:** Zero new ProGuard/R8 rules needed; no blanket wildcards added.

---

## Test Plan

### Automated Unit Tests (`.\gradlew.bat testGoogleMobileDebugUnitTest`)
1. **`RootListingParserTest.kt`**:
   - BusyBox literal `%N` fallback does not name files `"%N"`.
   - Regular filename containing `" -> "` is not misclassified as symlink; filename with leading/trailing quotes is preserved.
   - `ls -la` with ANSI color codes, Android 17 / OxygenOS Toybox formats, SELinux `?` rows, and classic BusyBox dates parses accurately with real timestamps.
   - Directory symlinks (`/etc -> /system/etc`, `/bin -> /system/bin`) resolve to `isDir = true`.
   - Non-empty unparseable `ls -la` output triggers `hasUnparsedNonTrivialLines == true` (maps to `PARSE_FAILED`, never `Success(emptyList())`), while genuine empty directory (`total 0`, `.`, `..`) returns `false`.
2. **`RootShellWrapperTest.kt`**:
   - `isRootPath` boundary tests: `/`, `/data/data`, `/mnt/media_rw` (true); `/storage`, `/storage/emulated/0`, `/sdcard`, app `cacheDir`/`filesDir` (false); `/sdcard_backup` (true).
   - `RootFile` trailing-slash normalization (`"/system/"` + `"bin"` -> `"/system/bin"`).
   - `SafFile.cleanSafPath("/") == "/"` and `combineSafPath("/", "system") == "/system"`.
3. **`RootDetectorTest.kt`**:
   - `busybox` alone in `$PATH` does not mark unrooted device as rooted.
   - 3-state `RootAccessState` transitions (`NOT_ROOTED`, `ROOT_DETECTED_NOT_GRANTED`, `ROOTED_GRANTED`).
4. **`RootPreferenceManagerTest.kt`**:
   - TV device always returns `false` for `isRootEnabled` and `requestRootAccess`.

### Build Verification across All Store Flavours
- `.\gradlew.bat assembleGoogleMobileDebug assembleAmazonMobileDebug assembleFossMobileDebug assembleGoogleTvDebug assembleFossTvDebug`

### Android 17 Rooted Emulator Verification (`F:\Share\UFM\Emulator`)
1. Run `F:\Share\UFM\Emulator\setup-emulator.ps1` -> verify AVD `UFM_Root_API37` is created in `F:\Share\UFM\Emulator\avd`.
2. Run `F:\Share\UFM\Emulator\launch-emulator.ps1` -> verify Android 17 boots and `adb shell su 0 id` returns `uid=0(root)`.
3. Install UFM FOSS/Google Mobile debug APK and verify:
   - About screen passively shows **Root Detected (Not Granted)** before enabling, and **Rooted (Access Granted)** after tapping **Test / Request Root** or enabling Root Access.
   - Opening **Root Storage** in Standalone, Tabbed, and Twin Window lists `/`, `/system`, `/data`, `/etc`, `/bin` with `ROOT` badge (never `"This folder is empty"`).
   - Copy, move, create file/folder, rename, permanent delete (with Recycle Bin ON), open/view, and chmod work cleanly.
   - Run `toggle-root-test.ps1 -Mode denied` -> verify Root Storage shows actionable error state + **Request Root / Retry** + **Copy Diagnostics** instead of `"This folder is empty"`.
   - Verify genuinely empty folder in Root Storage still shows `"This folder is empty"`.
   - Verify TV About screen passive Root Status row & dialog comply with Android TV Focus & Button Readability Standard (Focused yellow + dark text, Unfocused frosted glass + bright white text).

---

## Risks & Mitigations
- **Risk:** `SafFile.cleanSafPath("/")` change affecting SAF tree URIs.
  - **Mitigation:** Only exempt exact `"/"` alongside existing `"saf://"` and `"saf:///"`; add unit tests covering both SAF URIs and `"/"`.
- **Risk:** Android 17 `google_apis` emulator `adb root` behavior differing from real Magisk/KernelSU `su` binary paths.
  - **Mitigation:** Verify `su` binary location on Android 17 `google_apis` image during emulator setup, and include the optional `patch-magisk-rootavd.ps1` script for real Magisk interactive testing.
- **Risk:** Modifying existing English strings in `strings.xml` leaving stale translations.
  - **Mitigation:** Add new keys where possible; if any existing key is edited, delete that key from all 18 `values-*/strings.xml` files and run `python -u translate_strings.py verify`.
- **Risk:** Dual `AboutActivity.kt` (`nonfoss` + `foss`) and 4 `activity_about*.xml` layouts drifting out of sync.
  - **Mitigation:** Update all 2 Kotlin files and all 4 XML layouts together and compile both `google` and `foss` Mobile & TV debug variants.
