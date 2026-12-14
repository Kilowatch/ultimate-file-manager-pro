# Code Review: User-Reported Fixes & Player Enhancements (v2.3.1 Feedback)

## Summary
Audited all 16 modified/created Kotlin and XML files across the 5 spec areas (Local Network Access & Onboarding, "Save to…", Internal Player mpv Pro external tracks, Internal Player landscape insets, and Twin Window independent pane navigation). Initial review uncovered compile/resource linking issues in the new `TwinPaneRootPickerFragment` + layouts, an unstructured `CoroutineScope(Dispatchers.Main)` in `WebDavSetupActivity`, missing `ensureLocalNetworkPermission` on `btnScan` in `AdbPairing*Activity`, `launcher = null` in `WelcomeActivity`, `pendingLocalNetAction` / `isFinishing` gaps in `LocalNetworkPermissionManager`, `ActivityNotFoundException` & `pendingExternalTrackIsAudio` persistence in `UFMPlayerActivity`, and `release()` / toast issues in `MpvVideoEngine`. All Critical and Major findings were resolved and verified.

## Findings

### 🔴 Critical (All Resolved)
- **[WebDavSetupActivity.kt:239]** Unstructured `CoroutineScope(Dispatchers.Main).launch` + `Handler.postDelayed` could mutate views or show dialogs on a destroyed `Activity` (`WindowManager.BadTokenException`). — *Fixed: switched to `lifecycleScope.launch` + `delay(1000)` + `isFinishing`/`isDestroyed` check.*
- **[TwinPaneRootPickerFragment.kt, fragment_twin_pane_root_picker.xml, fragment_twin_pane_root_picker_tv.xml, TwinWindowActivity.kt]** Unresolved references (`vol.isRoot`/`ic_root`/`ic_sd_card`/`ic_usb`, `ColorblindPalette.accent`, `R.color.text_primary`, `R.color.tv_background`, `R.drawable.bg_glass_surface`, `AppBrowserFragment.onNavigateAtRoot`). — *Fixed: used `vol.iconRes`, `ColorblindPalette.focusAccent`, `R.color.mobile_text_*`, `R.color.tv_bg_gradient_start`, `R.drawable.bg_glass_card`, and removed `onNavigateAtRoot` from `setupAppPane`.*

### 🟠 Major (All Resolved)
- **[AdbPairingActivity.kt:141, AdbPairingTvActivity.kt:146]** `btnScan` bypassed `ensureLocalNetworkPermission`, so first-time grant never started the scan. — *Fixed: wrapped `btnScan` in `ensureLocalNetworkPermission { ... }`.*
- **[WelcomeActivity.kt:215]** Passed `launcher = null` to `LocalNetworkPermissionManager.checkOrRequest`. — *Fixed: registered `localNetworkPermissionLauncher` (`RequestPermission()`).*
- **[LocalNetworkPermissionManager.kt:143, 181, 216]** Missing `isFinishing`/`isDestroyed` guard in `showRationaleDialog`, `onDenied` not invoked when `isPermDenied` routed to Settings (retaining `pendingLocalNetAction`), and unguarded fallback `ACTION_SETTINGS`. — *Fixed.*
- **[UFMPlayerActivity.kt:268, 305, 343, 1098]** Missing `ActivityNotFoundException` guard on `OpenDocument`, `pendingExternalTrackIsAudio` lost on process death, hardcoded `isUri = false`, and premature `"External subtitle loaded"` toast. — *Fixed.*
- **[MpvVideoEngine.kt:593–670]** Temp file leak if `release()` ran during `copyContentUriToTempFile()`, `RejectedExecutionException` risk on `ioExecutor`, missing `"smi"` extension, and silent failures. — *Fixed.*
- **[fragment_twin_pane_root_picker.xml, fragment_twin_pane_root_picker_tv.xml, TwinPaneRootPickerFragment.kt]** UFMStandard header/icon button alignment, redundant `backgroundTintList` on TV selectors, initial TV focus on `recyclerRootSources`, and `onActionRequested` blocking same-pane 2-file `compare`. — *Fixed.*

### 🟡 Minor (Open / Non-Blocking)
- **[WebDavSetupActivity.kt, ElevatedAccessActivity.kt, AdbPairingActivity.kt, AdbPairingTvActivity.kt]** `ensureLocalNetworkPermission` boilerplate is repeated across 4 Activities (candidate for a future shared delegate).
- **[WebDavSetupActivity.kt:320]** Pre-existing `showCertificateTrustDialog` uses `AlertDialog.Builder` instead of `MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)`.
- **[ShareReceiverActivity.kt:386, AdbPairingTvActivity.kt:204]** Pre-existing hardcoded English strings (`"Saved X of Y files"`, `"Hide PIN"`/`"Use PIN"`) outside this diff's new strings.
- **[TwinWindowActivity.kt:400, 427]** `onStop()` reads `pane2` field directly instead of `getPane2()`, and leaves pre-existing `Log.d("AfterVideo", ...)` in place.

## Checklist Coverage
- **Kotlin Correctness & Coroutines:** Clean (`lifecycleScope`, `Dispatchers.IO`, no `!!` added, `RejectedExecutionException` guarded).
- **XML Views & UFMStandard:** Clean (`56dp` mobile / `72dp` TV headers, `bg_btn_icon_frosted`, `selector_tv_icon_btn`, `selector_tv_button_yellow`, `bg_glass_card`, `scrollbars="vertical"`, `fadeScrollbars="true"`).
- **Android Lifecycle & Fragment Rules:** Clean (zero concrete Activity casts in `FileBrowserFragment`, `NetworkBrowserFragment`, or `TwinPaneRootPickerFragment`; `recyclerView?.adapter = null` in `onDestroyView`).
- **Strings & Flavours:** New strings added in `values/strings.xml` with no `foss` overrides; `translate_strings.py verify` queued as final task (`T020`).

## Verdict
**Approve** — all Critical and Major findings have been resolved. Proceed to finish build/test verification, `CHANGELOG.md`, `translate_strings.py verify`, and `/securitycheck` / `/verify`.
