# Code Review: Restore Root Storage Access & Error Reporting Hotfix

## Summary
The implementation cleanly resolves all three root causes of the v2.2.7 Root Storage regression (`libsu` `FLAG_MOUNT_MASTER` silent non-root shell caching, Toybox 8-column `ls -la` / `stat %N` listing drops, and Android 11+ missing `<queries>` declarations for passive root detection) and adds a consistent centered error/retry state across Standalone, Tabbed, and Twin Window Mobile browsers. Architecture boundaries are respected: pure-Kotlin parsing lives in `RootListingParser.kt` with zero `android.util.Log` dependencies, `FileBrowserFragment` contains zero Activity casts, `RootPreferenceManager`'s Mobile-only SEC-POLICY is preserved, all three Mobile flavours compile cleanly, and all 17 locale translations passed verification. No Critical or Major issues were found; only minor polish items remain.

## Findings

### 🔴 Critical
None.

### 🟠 Major
None.

### 🟡 Minor
- ~~**[RootShellWrapper.kt:238–244]**~~ **Fixed** — `test -d` failure on an alive root shell now maps to `RootFailureReason.COMMAND_FAILED` unless stderr indicates `Permission denied`.
- ~~**[UfmApplication.kt:379] & [RootShellWrapper.kt:67,90]**~~ **Fixed** — Removed deprecated `Shell.FLAG_REDIRECT_STDERR` from `UfmApplication` and `RootShellWrapper`.
- ~~**[RootDetector.kt:241]**~~ **Fixed** — Removed redundant `(fsType == "overlay" && source == "ksu")` check and unused `fsType` variable.
- ~~**[FileBrowserFragment.kt:5035]**~~ **Fixed** — Switched Retry click coroutine to `viewLifecycleOwner.lifecycleScope.launch`.

### 🔵 Suggestions
- **[RootListingParser.kt:152](file:///F:/Share/UFM/app/src/main/java/za/kilowatch/ultimatefilemanager/storage/RootListingParser.kt#L152)** In the `ls -la` fallback (`parseLsOutput`), symlinks (`lrwxrwxrwx`) default to `isDir = false` since `ls -la` does not dereference targets (whereas the primary `stat` loop accurately marks directory symlinks via `[ -d "$f" ]`). Acceptable as a fallback since `stat` is primary on Android Toybox/BusyBox.

## Checklist Coverage
- **Kotlin Correctness:** Clean (no `!!`, sealed `RootListResult`, explicit nullability, no main-thread blocking).
- **Coroutines & Flow:** Clean (`Dispatchers.IO` for shell calls, `ensureActive()` / `isAdded` guards, no `GlobalScope` or `runBlocking`; minor `viewLifecycleOwner.lifecycleScope` suggestion in Fragment).
- **XML Views, Layouts & UFMStandard:** Clean (`imgRootErrorIcon` uses existing `ic_status_warning` & `?attr/colorError`, reuses `layoutEmpty` / `layoutProtectedPrompt` across Standalone, Tabbed, and Twin Window).
- **Android Lifecycle & Architecture:** Clean (zero concrete Activity casts in `FileBrowserFragment`; Mobile-only SEC-POLICY intact).
- **Performance:** Clean (lazy `ViewStub` for Lottie preserved; zero main-thread I/O).
- **UFM Conventions, Flavours & R8:** Clean (all 3 Mobile flavours compiled cleanly, no `foss/res` overrides broken, no new dependencies/icons/R8 rules, `CHANGELOG.md` updated without version bump, `translate_strings.py verify` passed for 17 languages).
- **Tests:** Clean (plain-JUnit `RootListingParserTest` with zero `android.util.Log` imports + Robolectric `RootShellWrapperTest` all pass).

## Verdict
**Approve** — All 4 Minor findings resolved and verified; zero Critical, Major, or Minor findings remain open. Proceed to `/securitycheck`.
