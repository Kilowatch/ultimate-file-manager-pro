# Implementation Plan: Restore Root Storage Access & Error Reporting Hotfix

## Goals
Restore reliable **Root Storage** (`/`) detection, directory listing, navigation, and file operations on all rooted Mobile devices (across Standalone, Tabbed, and Twin Window modes and all store flavours: Google, Amazon, FOSS), and replace misleading *"This folder is empty"* screens with an actionable error and **Retry** state whenever root enumeration fails.

Directly satisfies [spec.md](file:///F:/Share/UFM/.plans/spec.md) (`FR-01`–`FR-08`, `NFR-01`–`NFR-04`) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md) (`Q1`–`Q4`).

---

## Root Cause Analysis (Why v2.2.7 Broke Root Storage)

Three compounding defects were identified in the existing codebase:

1. **Silent Non-Root Shell Caching on `FLAG_MOUNT_MASTER` (`UfmApplication.kt` + `RootShellWrapper.kt` + `RootPreferenceManager.kt`):**
   - Commit `4793966a` (v2.2.7) switched `UfmApplication.kt:267` from `Shell.FLAG_REDIRECT_STDERR` to `Shell.FLAG_MOUNT_MASTER`.
   - In `libsu`, when `su --mount-master` fails or is unsupported (KernelSU, APatch, older SuperSU, certain Magisk/ROM builds), `Shell.getShell()` does **not** throw an exception — it silently falls back to a **non-root `/system/bin/sh` shell** (`shell.isRoot == false`) and caches it permanently as the global main shell.
   - `RootShellWrapper.getActiveShell()` (`RootShellWrapper.kt:33–60`) only placed its fallback inside `catch (e: Exception)`, so the fallback never executed, `getActiveShell()` returned `null`, every `runCommand()` returned `Pair(-1, emptyList())`, `listFiles("/")` returned `emptyList()`, and the browser rendered *"This folder is empty"*.
   - Furthermore, calling `Shell.setDefaultBuilder()` after `Shell.getShell()` throws `IllegalStateException` in `libsu`.
   - `RootPreferenceManager.requestRootAccess()` (`RootPreferenceManager.kt:81`) also called `Shell.getShell()` directly, bypassing any fallback.
2. **Shell Enumeration & Toybox Parsing Failures (`RootShellWrapper.kt:169–272`):**
   - `listFiles("/")` builds `for f in '/'/* '/'/.*; do` (`//*` and `//.*`), and its `stat -c "...|%N"` command fails on BusyBox/older Toybox builds lacking `%N`, falling back to `ls -ld` (which has no `|` delimiters and is silently dropped).
   - The `ls -la` fallback (`RootShellWrapper.kt:235–236`) splits into `limit = 9` and discards any line with `tokens.size < 9`. On modern Android Toybox, `ls -la` outputs ISO dates (`YYYY-MM-DD HH:MM`, 2 tokens instead of 3), so entries without spaces have only **8 tokens** and are **100% dropped**!
   - `listFiles()` returns `List<File>`, making it impossible for callers to distinguish a genuinely empty directory from a shell/permission failure.
3. **Android 11+ Package Visibility & Narrow Passive Markers (`AndroidManifest.xml` + `RootDetector.kt`):**
   - `AndroidManifest.xml:102–169` declares no root manager packages inside `<queries>`, causing `PackageManager.getPackageInfo()` in `RootDetector.kt:175` to fail with `NameNotFoundException` on Android 11+ (API 30+).
   - `RootDetector.kt` also omits newer root manager packages/forks (Kitsune Mask, SukiSU Ultra, KernelSU Next forks, APatch Next) and newer binary/mount markers (`/debug_ramdisk/su`, `/data/adb/ksu/bin/su`, `/proc/self/mounts` Magisk/KSU markers).

---

## Architecture Overview

```mermaid
flowchart TD
    A["FileBrowserActivity / FileBrowserFragment (Standalone / Tabbed / Twin Window)"] --> B["RootShellWrapper.listFilesDetailed(path)"]
    B --> C{"RootShellWrapper.getActiveShell()"}
    C -- "1. Try isolated Shell.Builder(FLAG_MOUNT_MASTER | FLAG_REDIRECT_STDERR)" --> D{"isAlive && isRoot?"}
    D -- "Yes" --> E["Cache managedShell (isMountMasterActive = true)"]
    D -- "No / Exception" --> F["Close non-root shell immediately"]
    F -- "2. Try isolated Shell.Builder(FLAG_REDIRECT_STDERR)" --> G{"isAlive && isRoot?"}
    G -- "Yes" --> H["Cache managedShell (isMountMasterActive = false)"]
    G -- "No / Exception" --> I["Close & return null (never cache non-root)"]
    E --> J["Run stat loop / ls -la fallback"]
    H --> J
    I --> K["Return RootListResult.Failure(SHELL_UNAVAILABLE)"]
    J --> L["RootListingParser (pure Kotlin: stat + Toybox 8-col + BusyBox 9-col + symlinks)"]
    L --> M["Return RootListResult.Success(files) or Failure(reason)"]
    M -- "Success(non-empty)" --> N["Render file list"]
    M -- "Success(empty)" --> O["Render 'This folder is empty'"]
    M -- "Failure" --> P["Render centered Warning Icon + Localized Error + Retry Button"]
```

Key architectural decisions:
- **Isolated, Synchronized Shell Management:** `RootShellWrapper` owns its own `@Volatile private var managedShell: Shell?` built via `Shell.Builder.create()...build()` under a dedicated `shellLock`. Failed or non-root shells are closed immediately and **never** cached. `UfmApplication` keeps the default global builder on `FLAG_REDIRECT_STDERR` (no global `FLAG_MOUNT_MASTER` poisoning).
- **Pure-Kotlin Listing Parser (`RootListingParser.kt`):** All command construction, `stat` parsing, Toybox 8-column & BusyBox 9-column `ls -la` parsing, symlink resolution, and `RootListResult` types live in a pure-Kotlin file with zero `android.util.Log` imports so plain-JUnit tests run cleanly without Robolectric overhead.
- **Mobile-Only SEC-POLICY Preserved:** Root Access stays strictly Mobile-only (`!DeviceUtils.isTvDevice`), with zero TV layout changes needed.
- **Zero-Regression Empty-State Reuse:** The root error/retry UI reuses the existing centered `layoutEmpty` + `layoutProtectedPrompt` container across `activity_file_browser.xml`, `fragment_file_browser.xml`, and `fragment_file_browser_compact.xml` (Standalone, Tabbed, Twin Window) with an existing drawable (`ic_status_warning` + `ic_refresh`), adding zero new icon assets.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/RootListingParser.kt` — Pure-Kotlin root listing contract & parser
- **What:** Defines `RootFailureReason`, `RootListResult`, shell command builders, and parsers for `stat` and `ls -la` output (Toybox 8-column ISO, BusyBox/GNU 9-column, device nodes, symlinks, spaces/special characters).
- **Key details:**
  - `enum class RootFailureReason { NOT_AUTHORIZED, SHELL_UNAVAILABLE, PERMISSION_DENIED, COMMAND_FAILED, TIMEOUT }`
  - `sealed class RootListResult`:
    - `data class Success(val files: List<File>) : RootListResult()`
    - `data class Failure(val reason: RootFailureReason, val exitCode: Int = -1, val detail: String = "") : RootListResult()`
  - `fun normalizeRootPath(path: String): String`
  - `fun escapeShellPath(path: String): String`
  - `fun buildStatListCommand(normPath: String): String` — handles `/` cleanly (`/* /.*` instead of `//*`), supports `stat` with or without `%N`, and checks `[ -d "$f" ]` so directory symlinks at `/` (e.g., `/sdcard`, `/bin`, `/etc`) are marked navigable (`isDir = true`).
  - `fun parseStatOutput(normPath: String, lines: List<String>): List<RootFile>`
  - `fun parseLsOutput(normPath: String, lines: List<String>, nowMs: Long = System.currentTimeMillis()): List<RootFile>` — handles both 8-column Toybox ISO (`YYYY-MM-DD HH:MM`) and 9-column BusyBox/GNU (`Mon DD HH:MM` / `Mon DD YYYY`) plus `major, minor` device nodes and filenames with spaces.
  - Zero `android.util.Log` imports (plain-JUnit safe).

### `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/RootListingParserTest.kt` — Plain-JUnit unit tests for listing & parsing
- **What:** Comprehensive plain-JUnit tests covering `buildStatListCommand("/")` vs subdirectories, `parseStatOutput` (normal files, directories, symlinks, directory symlinks, filenames with spaces/quotes/pipes, broken symlinks), `parseLsOutput` (Toybox 8-column ISO dates, BusyBox 9-column dates, device nodes, spaces in filenames, `total` header and `.`/`..` filtering), and `RootDetector` mount-marker parsing.

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt` — Prevent global `FLAG_MOUNT_MASTER` poisoning
- **What:** Revert `Shell.setDefaultBuilder(...)` (`UfmApplication.kt:265–269`) from `Shell.FLAG_MOUNT_MASTER` back to `Shell.FLAG_REDIRECT_STDERR` (timeout 15s).
- **Key details:** `RootShellWrapper` handles `--mount-master` probing and fallback on its own managed `Shell` instances so global `Shell.getShell()` is never poisoned with a cached non-root shell.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/RootShellWrapper.kt` — Managed shell fallback & detailed listing API
- **What:**
  1. Replace `Shell.getShell()` / `Shell.setDefaultBuilder()` in `getActiveShell()` (`lines 33–60`) with a synchronized `managedShell` lifecycle (`getActiveShell(forceRefresh: Boolean = false): Shell?`):
     - Tries isolated `Shell.Builder.create().setFlags(Shell.FLAG_MOUNT_MASTER or Shell.FLAG_REDIRECT_STDERR).setTimeout(15).build()`.
     - If `!shell.isAlive || !shell.isRoot` (or throws), closes that shell immediately and retries with `Shell.Builder.create().setFlags(Shell.FLAG_REDIRECT_STDERR).setTimeout(15).build()`.
     - Only caches a shell when `shell.isAlive && shell.isRoot`; sets `isMountMasterActive` accurately; never caches non-root shells.
  2. Add `closeShell()` to cleanly close and clear `managedShell` and `Shell.getCachedShell()`.
  3. Update `isAuthorized(context)` (`lines 66–79`) to check `managedShell` first (non-blocking on main thread; active probe on IO thread).
  4. Add `listFilesDetailed(path: String): RootListResult` using `RootListingParser` and distinguishing `Success(emptyList())` (genuinely empty directory) from `Failure(reason, exitCode, detail)` (unavailable shell, denied permission, non-zero exit, or timeout).
  5. Keep `listFiles(path: String): List<File>` delegating to `listFilesDetailed(path)` for backward compatibility with `RootFile.listFiles()`.
  6. Update `openInputStream()` / `openOutputStream()` (`lines 433–485`) to ensure `getActiveShell()` has initialized `isMountMasterActive` before spawning `ProcessBuilder`, avoiding the racy immediate `!p.isAlive` check.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/RootPreferenceManager.kt` — Route authorization & cleanup through `RootShellWrapper`
- **What:**
  - In `requestRootAccess()` (`lines 72–100`), acquire the shell via `RootShellWrapper.getActiveShell(forceRefresh = true)` instead of `Shell.getShell()` so Settings benefits from the `--mount-master` → standard `su` fallback.
  - In `closeShell()` (`lines 105–110`), delegate to `RootShellWrapper.closeShell()`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/util/RootDetector.kt` — Expand passive root detection
- **What:**
  - Expand `KNOWN_BINARY_PATHS` (`lines 73–91`) with `/debug_ramdisk/su`, `/sbin/.magisk`, `/dev/.magisk`, `/vendor/bin/su`, `/odm/bin/su`, `/product/bin/su`, `/data/adb/ksu/bin/su`, `/data/adb/ap/bin/apd`, `/data/adb/magisk/magisk`.
  - Expand `KNOWN_ROOT_PACKAGES` (`lines 93–104`) with `io.github.huskydg.magisk` (Kitsune Mask), `com.shirkneko.ksu.next`, `com.sukisu.ultra` (SukiSU Ultra), and `me.garfieldhan.apatch.next` (APatch Next).
  - Add passive `/proc/self/mounts` marker check (using pure-Kotlin `parseMountMarkers(lines: List<String>): RootType` for Magisk/KernelSU/APatch mount artifacts — zero `su` execution).

### `app/src/main/AndroidManifest.xml` — Declare root manager `<queries>` for Android 11+
- **What:** Add `<package android:name="..." />` entries inside `<queries>` (`lines 102–169`) for all packages in `RootDetector.KNOWN_ROOT_PACKAGES` so `PackageManager.getPackageInfo()` succeeds on Android 11–17 without requiring `QUERY_ALL_PACKAGES`.

### `app/src/main/res/layout/activity_file_browser.xml`, `fragment_file_browser.xml`, `fragment_file_browser_compact.xml` — Add warning icon to `layoutEmpty`
- **What:** Add `<ImageView android:id="@+id/imgRootErrorIcon" android:layout_width="64dp" android:layout_height="64dp" android:src="@drawable/ic_status_warning" android:visibility="gone" app:tint="?attr/colorError" android:contentDescription="@null" />` inside `layoutEmpty` right above `txtEmptyFolder` in all three Mobile browser layouts (Standalone, Tabbed, Twin Window).
- **Flavour sweep:** Verified no `app/src/foss/res/` overrides exist for these layouts or `strings.xml`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` — Root error & retry state (Standalone)
- **What:**
  - Add `private var lastRootError: RootListResult.Failure? = null`.
  - Clear `lastRootError = null` at the start of non-root loads and on `RootListResult.Success`.
  - In `isRootDir` load block (`lines 5974–5992`), call `RootShellWrapper.listFilesDetailed(targetDir.absolutePath)`:
    - On `Success`: submit sorted visible files and call `updateEmptyState(sorted.isEmpty())`.
    - On `Failure`: log structured diagnostic info (`Log.w`), store `lastRootError`, submit `emptyList()`, and call `updateEmptyState(true)`.
  - In `updateEmptyState(isEmpty: Boolean)` (`lines 7573–7646`):
    - When `isEmpty && lastRootError != null`: hide `lottieEmptyFolder` and `txtEmptyFolder`, show `imgRootErrorIcon` and `layoutProtectedPrompt`, set `txtProtectedTitle` to `R.string.root_error_title`, set `txtProtectedDesc` based on `lastRootError.reason`, configure `btnEnableElevated` as **Retry** (`R.string.root_error_retry`, `ic_refresh`) that clears `lastRootError`, forces `RootShellWrapper.getActiveShell(forceRefresh = true)` on `Dispatchers.IO`, and reloads `currentDir`; hide `btnGrantSaf`.
    - In all other branches, ensure `imgRootErrorIcon` is `GONE` and `lottieEmptyFolder` is `VISIBLE`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt` — Root error & retry state (Tabbed & Twin Window)
- **What:** Mirror the exact same `lastRootError`, `listFilesDetailed()`, and `updateEmptyState()` error/retry handling (`lines 3202–3215` and `4983–5027`) in `FileBrowserFragment`, keeping it 100% self-contained (zero Activity casts, preserving Twin Window & Tabbed pane independence).

### `app/src/main/res/values/strings.xml` — Localized root error & retry strings
- **What:** Add new English strings:
  - `root_error_title` — `"Root access failed"`
  - `root_error_desc_denied` — `"Superuser permission was denied or revoked. Grant root access to Ultimate File Manager Pro in your root manager and try again."`
  - `root_error_desc_timeout` — `"The root shell timed out while reading this folder. Try again or check your root manager."`
  - `root_error_desc_generic` — `"Could not read this folder with root privileges. Check your root manager and try again."`
  - `root_error_retry` — `"Retry"`
- **Post-edit requirement:** Run `python -u translate_strings.py verify` as the final implementation task.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/RootShellWrapperTest.kt` — Update & expand existing root tests
- **What:** Keep existing path/RootFile/mount-master assertions passing and add coverage for `RootShellWrapper.closeShell()` / `RootListResult` behavior.

---

## Data Model
No Room database or SharedPreferences schema changes. Introduces two in-memory Kotlin types in `RootListingParser.kt`:
- `RootFailureReason` enum (`NOT_AUTHORIZED`, `SHELL_UNAVAILABLE`, `PERMISSION_DENIED`, `COMMAND_FAILED`, `TIMEOUT`)
- `RootListResult` sealed class (`Success(files: List<File>)` | `Failure(reason: RootFailureReason, exitCode: Int, detail: String)`)

---

## Dependencies
No new third-party dependencies. Uses existing `com.github.topjohnwu.libsu:core` (`Shell.Builder.create()...build()`).

---

## Test Plan
1. **Plain-JUnit (`RootListingParserTest`):**
   - `buildStatListCommand("/")` emits clean `/* /.*` globs (no `//*`) and handles paths with spaces/single quotes.
   - `parseStatOutput` parses directories, files, symlinks, directory symlinks, special characters, and skips `.` / `..` / malformed lines.
   - `parseLsOutput` parses modern Android Toybox 8-column ISO format, BusyBox/GNU 9-column format, `/dev` device nodes, symlinks, and filenames with spaces.
   - `RootDetector.parseMountMarkers` detects Magisk/KernelSU/APatch mount lines without false positives on standard stock Android mounts.
2. **Existing Robolectric Suite (`RootShellWrapperTest`):**
   - Run `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.storage.Root*"`.
3. **Compile Verification (All Flavours):**
   - `./gradlew compileMobileGoogleDebugKotlin compileMobileFossDebugKotlin compileMobileAmazonDebugKotlin`
4. **Translation Sync:**
   - `python -u translate_strings.py verify`
5. **Manual Device Verification (during `/test`):**
   - Open Root Storage (`/`) on rooted device (Magisk / KernelSU / APatch) in Standalone, Tabbed, and Twin Window → verify all root folders/symlinks list immediately.
   - Navigate into `/data`, `/data/data`, `/system`, `/vendor` and perform open/copy/rename/properties.
   - Revoke root grant mid-session and refresh → verify warning icon + error message + **Retry** button appear (never *"This folder is empty"*); re-grant and tap **Retry** → verify recovery.
   - Open a genuinely empty directory under `/data/local/tmp/` → verify *"This folder is empty"* still displays.

---

## Risks & Mitigations
- **Risk:** `Shell.Builder.create().build()` opening a new `su` process per fallback attempt could hang if a broken `su` binary never responds.
  - **Mitigation:** Set `.setTimeout(15)` on both builders and execute strictly off the main thread (`Dispatchers.IO`).
- **Risk:** Symlinks at `/` (like `/sdcard -> /storage/self/primary` or `/bin -> /system/bin`) treated as files instead of directories, preventing tap-to-open navigation.
  - **Mitigation:** In `buildStatListCommand`, test `[ -d "$f" ]` (which follows symlinks) so directory symlinks report `isDir = true` while preserving `isSymlink = true` and `symlinkTarget`.
- **Risk:** `layoutProtectedPrompt` views are shared with Restricted Storage and Protected Folder (`Android/data`) states.
  - **Mitigation:** Explicitly reset `imgRootErrorIcon` (`GONE`), `lottieEmptyFolder` (`VISIBLE`), button visibility, text, icons, and click listeners in every branch of `updateEmptyState()` in both `FileBrowserActivity` and `FileBrowserFragment`.
- **Risk:** Expanding passive `RootDetector` mount markers could cause false positives on unrooted devices.
  - **Mitigation:** Match only explicit root-specific mount signatures (e.g., `magisk`, `ksu`, `apatch`, `/data/adb/`) and verify with negative unit tests against stock Android `/proc/self/mounts` samples.
