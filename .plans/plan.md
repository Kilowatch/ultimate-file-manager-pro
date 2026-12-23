# Implementation Plan: Reliable Protected Directory Listing Under Elevated Access

## Goals
Satisfy every requirement and success criterion in `.plans/spec.md`:
1. Ensure elevated access (`UFM Internal` built-in Local Wireless ADB, `Shizuku`, `Porter`, `Shevery`) selects the most complete readable storage mount view for `Android/data` and `Android/obb` (internal, SD/USB, and multi-user profiles) instead of blindly caching the first mount returning exit code `0`.
2. Ensure entering any accessible app folder inside `Android/data` or `Android/obb` accurately lists files, subfolders, hidden dot-entries, and metadata (size, modified time, type) without silent truncation or false empty results.
3. Never silently swallow elevated listing errors as empty folders — distinguish **genuinely empty**, **permission/OS-ROM restricted**, **elevated access disconnected/unavailable**, and **listing command failed**.
4. Reuse the existing `lastRootError` empty-state UX pattern (`layoutProtectedPrompt` + `imgRootErrorIcon`) in both `FileBrowserActivity` and `FileBrowserFragment` (covering Standalone, Tabbed, and Twin Window modes on Mobile and Android TV) to show an honest diagnostic/status state with **Retry** and **Manage / Copy Diagnostics** actions.
5. Invalidate cached mount prefixes whenever the user switches elevated providers, reconnects, or taps Retry.

## Architecture Overview
- **Mount-prefix scoring & cache invalidation (`ShizukuShellWrapper`):**
  - Replace the first-`exitCode == 0`-wins loop in `resolvePrimaryPrefix(userId)` and `resolveSdPrefix(uuid, userId)` with a scoring probe that counts readable entries in `<cand>/Android/data` (or `<cand>/Android/obb`) via `ls -1A`, scoring all candidates once per session/user and caching the one with the highest entry count.
  - Track the active elevated backend identity alongside `cachedPrimaryPrefixes` / `cachedSdPrefixes` via `invalidateMountCaches()` so switching between UFM Internal and Shizuku/Porter/Shevery (or reconnecting) automatically forces fresh mount resolution.
  - On `listFilesDetailed(path)`, when a protected directory listing fails with `PermissionDenied` or `Error` (or returns `0` entries directly on the `Android/data` / `Android/obb` root itself), clear the cached prefix for that user/volume and retry once against the next-best mount candidate before returning the final result.
- **Structured Elevated List Result (`ShizukuShellWrapper.ShizukuListResult`):**
  - Introduce a pure, `android.util.Log`-free enum `ElevatedFailureReason` (`PERMISSION_DENIED`, `NOT_CONNECTED`, `PATH_NOT_FOUND`, `COMMAND_FAILED`) and enrich `ShizukuListResult.Error` with `reason`, `workingPath`, `exitCode`, and `detail` (plus active backend label).
  - Update `classifyListFailure(...)` to detect disconnected/unavailable elevated sessions (`exitCode == -1` with empty detail or not-connected state), missing paths (`No such file or directory`), permission/SELinux blocks (`Permission denied`, `Operation not permitted`, `EACCES`), and generic failures.
  - Fix the `stat` + `ls -1Ap` pipeline so stderr from failed `stat` calls is preserved when no valid entries are parsed (preventing `stat` permission errors from being silently dropped before fallback).
- **Consistent UI & Recovery Across All 3 Browser Modes:**
  - Mirror the existing `lastRootError` field and `updateEmptyState()` branch in both `FileBrowserActivity.kt` (Standalone) and `FileBrowserFragment.kt` (Tabbed + Twin Window — zero Activity casts).
  - Add `lastElevatedError: ShizukuShellWrapper.ElevatedListError? = null`, cleared on every successful listing and whenever navigating to a non-protected path or tapping Retry.
  - When `isEmpty && lastElevatedError != null`, show `layoutProtectedPrompt` with `imgRootErrorIcon` (hiding the Lottie empty-folder animation), a localized title/description matched to `ElevatedFailureReason`, a concise diagnostic line (active backend, reason, exit code, and short detail/working path), and two actions:
    - Primary: **Retry** (invalidates mount cache for the path's user/volume and reloads the directory; or opens `ElevatedAccessActivity` when `NOT_CONNECTED`).
    - Secondary: **Copy Diagnostics** (copies a structured plain-text report to clipboard with toast confirmation), or **Manage Elevated Access** / **Grant Folder Permission** where supported.
- **Provider-switch cache invalidation:**
  - Call `ShizukuShellWrapper.invalidateMountCaches()` in `ElevatedAccessPreferenceManager.setManagerEnabled(...)` and when `LocalElevatedAdbManager` transitions to `CONNECTED` or disconnects/forgets pairing.

## Files to Create
None — all changes fit cleanly into existing elevated-access storage helpers, browser classes, string resources, and plain-JUnit tests.

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/ShizukuShellWrapper.kt`
- **What:** Improve mount prefix resolution, add cache invalidation, enrich `ShizukuListResult`, eliminate silent `stat` error dropping, and retry alternate mount candidates once on protected-path failure or suspiciously empty `Android/data` / `Android/obb` roots.
- **Key details:**
  - Add `enum class ElevatedFailureReason { PERMISSION_DENIED, NOT_CONNECTED, PATH_NOT_FOUND, COMMAND_FAILED }`.
  - Add `data class ElevatedListError(val reason: ElevatedFailureReason, val workingPath: String, val exitCode: Int, val detail: String, val backendLabel: String)`.
  - Add `fun getActiveBackendLabel(context: Context? = null): String` returning `"UFM Internal"`, `"Porter"`, `"Shizuku"`, `"Shevery"`, or `"None"`.
  - Add `fun invalidateMountCaches()` clearing `cachedPrimaryPrefixes` and `cachedSdPrefixes`.
  - Add pure helper `internal fun selectBestMountCandidate(scores: List<Pair<String, Int>>): String?` (highest entry count `>= 0`; prefers strictly positive count over `0`).
  - Update `resolvePrimaryPrefix(userId, excludePrefixes)` and `resolveSdPrefix(uuid, userId, excludePrefixes)` to score all candidates (including `/mnt/runtime/read/emulated/$userId`, `/storage/emulated/$userId`, and dynamic `/proc/mounts` matches for `emulated/$userId`, `fuse`, `sdcardfs`, or `esdfs`) via `ls -1A` line count in Kotlin, caching only the candidate with the highest entry count and tracking `lastMountBackend`.
  - Add multi-strategy listing command fallbacks inside `listFilesDetailed(path)`:
    1. `stat -L -c` / `stat -c` glob loop (direct children including dotfiles, full metadata).
    2. `ls -1Ap '$safeWorkingPath' 2>&1`.
    3. `find '$safeWorkingPath' -mindepth 1 -maxdepth 1 2>&1` (handles ROMs where `ls` returns filtered/empty output).
    4. `toybox ls -1Ap '$safeWorkingPath' 2>&1` (bypasses any custom shell alias/wrapper).
  - Add `fun buildDiagnosticReport(context: Context, path: String, error: ElevatedListError): String` including backend label, reason, exit code, working path, device model/Android SDK, stderr snippet, and ready-to-run ADB verification commands (`id`, `mount`/`/proc/mounts` check, `ls -1A` across mount candidates, `find -maxdepth 1`, `ls -la` on the failing path, and `appops set za.kilowatch.ultimatefilemanager MANAGE_EXTERNAL_STORAGE allow`).
  - Update `classifyListFailure(workingPath, exitCode, output, isAuthorized, backendLabel)` to map `NOT_CONNECTED`, `PERMISSION_DENIED`, `PATH_NOT_FOUND`, and `COMMAND_FAILED` accurately.
  - Update `listFilesDetailed(path)`:
    1. If `!isAuthorized()`, return `ShizukuListResult.Error(ElevatedFailureReason.NOT_CONNECTED, path, -1, "", getActiveBackendLabel())`.
    2. Run the `stat -L -c` / `stat -c` listing command; capture stderr only if needed (or run `ls -1Ap` fallback when `results.isEmpty()`).
    3. If `fbCode != 0`, classify via `classifyListFailure(...)`, then if not yet retried, invalidate the cached prefix for this user/volume, resolve an alternate candidate excluding the failed prefix, and retry once.
    4. If `fbCode == 0 && results.isEmpty()` and `path` ends with `/Android/data` or `/Android/obb` (the root itself should rarely be empty if elevated access works), probe one alternate mount candidate excluding the current prefix; if the alternate yields entries, update the cache and return them.
    5. Verify `stat` fallback: if `fbOutput` returns `0` entries while `stat` reported permission errors, treat as `PermissionDenied` rather than `Success(emptyList())`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ElevatedAccessPreferenceManager.kt`
- **What:** Invalidate elevated mount caches whenever a manager is enabled or disabled.
- **Key details:** Call `ShizukuShellWrapper.invalidateMountCaches()` inside `setManagerEnabled(...)`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LocalElevatedAdbManager.kt`
- **What:** Invalidate mount caches on pairing forget / disconnect / fresh daemon attach so stale mount prefixes never persist across reconnects.
- **Key details:** Call `ShizukuShellWrapper.invalidateMountCaches()` in `forgetPairing(...)`, `disconnect(...)` (if present), and when daemon state transitions into `CONNECTED`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt`
- **What:** Surface `lastElevatedError` in Standalone browser instead of swallowing `ShizukuListResult.Error` as an empty folder.
- **Key details:**
  - Add `private var lastElevatedError: ShizukuShellWrapper.ElevatedListError? = null`.
  - Change `listNonRootDirectoryFiles(targetDir)` (line 6132) to return `NonRootListOutcome(files: List<File>, elevatedError: ShizukuShellWrapper.ElevatedListError? = null)` instead of `Pair<List<File>, Boolean>`.
  - Update both call sites (lines ~6023 and ~6064) to assign `lastElevatedError = outcome.elevatedError` and stop auto-popping `showRomRestrictedProtectedDialog` so only the inline `layoutProtectedPrompt` error/restriction state is shown.
  - Update `updateEmptyState(isEmpty)` (line ~7531) to handle `lastElevatedError != null` right after the `lastRootError != null` branch, reusing `layoutProtectedPrompt`, `imgRootErrorIcon`, `txtProtectedTitle`, `txtProtectedDesc`, `btnEnableElevated` (Retry / Open Elevated Access), and `btnGrantSaf` (Copy Diagnostics).
  - Clear `lastElevatedError = null` when a non-empty list loads, when navigating away to a non-protected path, or on successful retry.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt`
- **What:** Mirror the exact same `lastElevatedError` handling in Tabbed and Twin Window browsers (zero Activity casts).
- **Key details:**
  - Add `private var lastElevatedError: ShizukuShellWrapper.ElevatedListError? = null`.
  - Change `listNonRootDirectoryFiles(targetDir)` (line 3491) to return `NonRootListOutcome`.
  - Update both call sites (lines ~3400 and ~3433) and `updateEmptyState(isEmpty)` (line ~5253), using `requireContext()`/`ctx` and launching `ElevatedAccessActivity` directly (no Activity cast).
  - Ensure `updateEmptyState(sorted.isEmpty())` runs cleanly for both empty and error states in Twin Window panes independently.

### `app/src/main/res/values/strings.xml`
- **What:** Add translatable string resources for elevated access listing errors, restriction feedback, diagnostic summary, retry, and copy-diagnostics labels.
- **Key details:**
  - `elevated_error_title_restricted`, `elevated_error_title_disconnected`, `elevated_error_title_failed`
  - `elevated_error_desc_restricted`, `elevated_error_desc_disconnected`, `elevated_error_desc_not_found`, `elevated_error_desc_failed`
  - `elevated_error_diag_summary` (`Backend: %1$s | Reason: %2$s | Exit: %3$d`)
  - `elevated_error_retry`, `elevated_error_manage`, `elevated_copy_diagnostics`, `elevated_diagnostics_copied`
  - Check `app/src/foss/res/` and `app/src/tv/res/` for any overrides before adding.
  - Note: per repo rules, final implementation task must run `python -u translate_strings.py verify`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/ShizukuShellListClassifierTest.kt`
- **What:** Expand plain-JUnit tests to cover new failure reasons (`NOT_CONNECTED`, `PATH_NOT_FOUND`, `PERMISSION_DENIED`, `COMMAND_FAILED`) and `selectBestMountCandidate(...)` scoring logic (preferring non-empty mount over `0`-entry mount, picking highest count, empty input returns `null`).

## Data Model
```kotlin
enum class ElevatedFailureReason {
    PERMISSION_DENIED,
    NOT_CONNECTED,
    PATH_NOT_FOUND,
    COMMAND_FAILED
}

data class ElevatedListError(
    val reason: ElevatedFailureReason,
    val workingPath: String,
    val exitCode: Int,
    val detail: String,
    val backendLabel: String
)
```
And inside `FileBrowserActivity` / `FileBrowserFragment`:
```kotlin
private data class NonRootListOutcome(
    val files: List<File>,
    val elevatedError: ShizukuShellWrapper.ElevatedListError? = null
)
```

## Dependencies
No new third-party dependencies required.

## Test Plan
- **Unit tests (plain JUnit + Robolectric):**
  - Run `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.storage.ShizukuShellListClassifierTest" --tests "za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapperTest"`.
  - Verify `classifyListFailure` covers `PERMISSION_DENIED`, `NOT_CONNECTED`, `PATH_NOT_FOUND`, and `COMMAND_FAILED`.
  - Verify `selectBestMountCandidate` prefers mounts with more readable entries over `0`-entry mounts.
  - Verify existing main-thread non-blocking tests in `ShizukuShellWrapperTest` continue to pass.
- **Build verification:**
  - `./gradlew assembleMobileGoogleDebug` (and verify no resource/flavour issues).
- **Manual verification (Mobile + Android TV, Standalone + Tabbed + Twin Window):**
  - Open `Android/data` and `Android/obb` with UFM Internal active and verify all accessible app folders and their contents appear (not just 1–2 folders).
  - Enter an app folder containing files and dot-prefixed hidden items; verify files, sizes, and modified times display accurately.
  - Repeat with Shizuku / Porter / Shevery active and verify consistent results after switching providers.
  - Disconnect elevated access mid-browse and open a subfolder; verify the UI shows the **disconnected** state with Retry / Manage buttons instead of a blank empty folder.
  - Open a genuinely empty protected subfolder; verify the normal empty-folder state appears (not an error).
  - Verify Copy Diagnostics copies backend, reason, exit code, and working path.
  - Verify on Android TV that the Retry / Manage / Copy Diagnostics buttons in `layoutProtectedPrompt` obey yellow focus highlight with dark text, visible unfocused frosted glass readability, and Colorblind Palette support.

## Risks & Mitigations
- **Risk:** Probing multiple mount candidates on every folder open could add latency.
  - **Mitigation:** Probe only once per user/volume (cached in memory), scoring all candidates once to guarantee the fullest mount view, and re-probe only on explicit failure, suspiciously empty root (`Android/data` / `Android/obb`), Retry, or provider switch.
- **Risk:** `wc -l` might not exist or behave inconsistently on minimal Toybox ROMs.
  - **Mitigation:** Count output lines in Kotlin from `ls -1A` directly (`lines.count { it.isNotBlank() }`) instead of piping to `wc -l` — simpler, zero extra process, and immune to Toybox quirks.
- **Risk:** Duplicate `listNonRootDirectoryFiles` changes between `FileBrowserActivity` and `FileBrowserFragment` could drift.
  - **Mitigation:** Keep both using the exact same `ShizukuShellWrapper.ShizukuListResult` and `ElevatedListError` contract, with zero Activity casts in `FileBrowserFragment`.
- **Risk:** Android TV focus/readability regressions in `layoutProtectedPrompt`.
  - **Mitigation:** Reuse the existing `btnEnableElevated` and `btnGrantSaf` buttons in `layoutProtectedPrompt` (which already carry the app's TV/Mobile styles) without inventing new unstyled views.
