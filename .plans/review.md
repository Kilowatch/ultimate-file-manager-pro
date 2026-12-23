# Code Review: Background Tasks View Page (`T001`–`T023`)

## Summary
Three parallel review passes audited the core tasks package, Mobile/TV UI & XML layouts, and all subsystem integrations (`TransferManager`, `LocalPasteEngine`, `NetworkPasteEngine`, `DeleteFlowDialogHelper`, `ArchiveManager`, `TwinWindowActivity`, `TabbedBrowserActivity`, `VaultActivity`, `VaultBrowserActivity`, `DownloadService`). The architecture and visual structure are sound, and `ic_background_tasks.xml` + icon registration passed cleanly, but several concrete compile errors, concurrency/lifecycle races, Vault redaction gaps, and Android TV/UFMStandard issues were found and are queued for immediate remediation before `T024`.

## Findings

### 🔴 Critical
- **[BackgroundTaskRegistry.kt:515, 558-563, 573]** Compile errors in `DownloadTransferManager` bridge (`TransferPreflight.Result` vs `StoragePreflightValidator.ValidationResult`, `fileName`/`url`/`addedAt` vs `title`/`sourceUriOrUrl`/`createdAt`, `targetFolder: File` vs `String`).
- **[BackgroundTasksActivity.kt:29]** Wrong import `util.LocaleHelper` instead of `settings.LocaleHelper`.
- **[activity_background_tasks.xml:7 & activity_background_tasks_tv.xml:7]** Undefined `@color/mobile_bg_primary` and `@color/tv_bg_dark` — replace with `@drawable/bg_mobile_gradient` and `@drawable/bg_tv_gradient`.
- **[BackgroundTaskService.kt:439-448]** `ProcessLifecycleOwner.get().lifecycle.currentState` throws `IllegalStateException` off the main thread and is swallowed, preventing the service from starting.
- **[BackgroundTaskRegistry.kt:32, 134-395, 615-626]** Unsynchronized `TaskEntry.state` read-modify-write can resurrect terminal/paused tasks back to `RUNNING`; `markCompleted`/`markFailed`/`markCancelled` lack `isTerminal` guards.
- **[BackgroundTaskService.kt:44-53, 126, 165-223]** `notificationExecutor.shutdownNow()` race (`RejectedExecutionException`) and unsynchronized `lastPostedConflictIds`.
- **[BackgroundTaskModels.kt:289-352]** `BackgroundTaskPauseGate` race between `resume()`/`requestCancel()`/`requestPause()` and `onPausedStateChanged`.
- **[BackgroundTaskModels.kt:249-264]** `BackgroundTaskRedactor` does not redact `errorMessage` (leaks Vault paths/filenames).
- **[ArchiveManager.kt:305-413, 672-770]** `pauseGate` unused, no `onCancel` hook, 7 formats in `extract()` bypass wrappers, and `wrappedProgress` vs `wrappedArchiveProgress` tug-of-war snaps progress to 100%.
- **[TwinWindowActivity.kt:2552-2556 & TabbedBrowserActivity.kt:2248-2263]** Cancelled/failed transfers can fall through to `markCompleted(...)`.
- **[DeleteFlowDialogHelper.kt:559-671]** `deleteNetworkItemsWithRules` lacks outer `try/catch` for `CancellationException`, leaking tasks in `RUNNING`/`PAUSED`.
- **[VaultActivity.kt:951, 1087 & VaultBrowserActivity.kt:163, 295]** `catch (e: Exception)` swallows `CancellationException` as `FAILED` instead of `CANCELLED` + rethrowing.

### 🟠 Major
- **[BackgroundTaskRegistry.kt:622-624 & BackgroundTaskService.kt:76-97, 173-176]** Calling `startOrUpdate` every 66ms bypasses notification throttling; `collectLatest` drops trailing state-transition updates.
- **[BackgroundTaskService.kt:105-120, 198-203, 333-334]** Orphaned conflict notifications on `onTimeout()`, hashCode collisions in `PendingIntent` request codes, parameterless `stopSelf()`, locks held while idle, `PAUSING` average edge case.
- **[BackgroundTaskRegistry.kt:167-171, 218-226, 269-273, 349-355, 373-395]** `updateProgress` clears `indeterminate`, `markResumed` doesn't close `conflictDeferred`, `resume` overwrites synchronous state transitions, `retry` lacks job tracking & completion fallback.
- **[TransferManager.kt:92-97, 111-116, 593-595, 673-683]** Misclassifies non-extract tasks as `COPY`, missing `cancelled = true` on external cancellation, unguarded `TransferService.update` in `withFileRetry`, per-file byte clamping to 100%.
- **[activity_background_tasks_tv.xml:19-28, 95-107 & item_background_task_tv.xml:139-147]** TV danger buttons use dark text on red; TV back button white-on-yellow tint; disabled bulk buttons still focusable; TV double safe-area padding (`27dp` + `54dp`).
- **[activity_background_tasks.xml:81-122 & item_background_task.xml:130-144]** Mobile `MaterialButton` heights `<48dp` clip interiors without `insetTop/insetBottom="0dp"`.
- **[BackgroundTasksActivity.kt:150-157, 190-289]** Dialog windows missing `FLAG_SECURE` for Vault tasks, dialogs not dismissed in `onDestroy()`, duplicate dialogs possible, stale dialogs not auto-dismissed on terminal state.
- **[VaultActivity.kt & VaultBrowserActivity.kt]** Vault tasks don't report incremental `updateProgress(...)`.
- **[ArchiveTaskRunner.kt & DeleteTaskRunner.kt]** Unused dead code with unsafe `var jobRef` publication and post-completion cancel race.

### 🟡 Minor
- **[BackgroundTaskRegistryTest.kt:17-22, 64-65, 85-121]** Placeholder `"placeholder"` ID in retry test, missing status assertion, timing-dependent `delay(30)`, missing `@After` cleanup, trivial Vault redaction test.
- **[BackgroundTaskModels.kt:146-150, 244-245]** `sortTasks` uses `updatedAtMs` (causes active cards to swap positions during progress); hardcoded English redaction strings.
- **[BackgroundTasksAdapter.kt:80-93, 169-256, 312-321, 345-363]** Missing `accessibilityHeading`, missing task context in button `contentDescription`, duplicate subtitle text, hardcoded `"h"/"m"/"s"`, `getChangePayload` missing `type`/`isVaultSensitive`, `btnPrimary` listener not cleared when hidden.
- **[activity_background_tasks.xml & activity_background_tasks_tv.xml]** Missing `toolbar` / `layoutToolbar` IDs, `maxLines="1"` + `ellipsize="end"` on TV header text.
- **[dialog_background_conflict.xml & dialog_background_cancel_confirm.xml]** Glass frame scrolls inside `ScrollView` instead of fixed card wrapping `NestedScrollView`; missing `NestedScrollView` on cancel confirm dialog; accessibility state description on `cardApplyAll`.
- **[BackgroundTasksActivity.kt]** Missing `updateSecureFlag` call in `onCreate` and `onSaveInstanceState` for `pendingFocusTaskId`/`hasShownFocusedConflict`.

### 🔵 Suggestions
- Split `dialog_background_conflict` and `dialog_background_cancel_confirm` or use fixed glass card + inner `NestedScrollView` with proper TV button text contrast.
- Use localized `R.string.background_tasks_vault_redacted_title` / `_subtitle` in UI and notification layers.
- Pair `ColorblindPalette.statusIconOr(...)` on status badges.
- Keep `DeleteTaskRunner` and `ArchiveTaskRunner` safe with `AtomicReference` + `CoroutineStart.LAZY` so future direct callers cannot hit races.
- Add `UfmApplication` `DefaultLifecycleObserver` for thread-safe foreground tracking used by `BackgroundTaskService.startOrUpdate`.

## Checklist Coverage
- **Clean:** `ic_background_tasks.xml` vector & registration checklist, `AndroidManifest.xml`, `SettingsActivity.kt` integration & layouts, pure-Kotlin zero-`android.util.Log` discipline in `BackgroundTaskModels.kt`.
- **Findings fixed below:** All Critical, Major, Minor, and Suggestion items approved by user.

## Verdict
**Needs fixes before `T024`** — proceeding immediately to apply all approved fixes.
