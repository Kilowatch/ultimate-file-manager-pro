# Specification: Suppress Unactionable Android System-Server Death (`DeadSystemException`) Crash Reports

## Overview

When the Android operating system's core system server (`system_server`) dies unexpectedly (due to a soft reboot, low-memory/thermal kill, OEM firmware crash, or device shutdown), active apps receive `android.os.DeadSystemException` or its unchecked wrapper `android.os.DeadSystemRuntimeException` (such as during activity launch size-configuration reporting seen in `error.txt` on Android 13 / SDK 33). Because the OS itself is dying and restarting, the failure is completely outside the application's control and unrecoverable. Currently, UFM records these events as app crashes and prompts the user on next launch to submit a crash report. This specification defines requirements to recognize all `DeadSystemException` and `DeadSystemRuntimeException` failures across the app, prevent them from being recorded or surfaced as app crash reports, and allow the dying process to terminate cleanly.

## Platform & Flavour Scope

- **Platforms:** Both (Android Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon Appstore, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A — applies process-wide across all screens, background tasks, and browser modes (Standalone, Tabbed, Twin Window)

## User Stories

- As a **UFM user whose device experiences an OS soft reboot or system-server crash**, I want the app not to nag me with a misleading crash-report popup on next launch so that I am only asked to report genuine UFM bugs.
- As a **UFM developer triaging incoming crash reports**, I want `DeadSystemException` and `DeadSystemRuntimeException` failures filtered out automatically so that crash reports remain actionable and free of unfixable OS-death noise.
- As a **UFM user encountering a real app crash**, I want genuine application exceptions (including other Binder or runtime errors unrelated to system-server death) to continue being captured and offered for reporting with zero regressions.

## Functional Requirements

- **FR-01 (Universal System-Server Death Detection):** Detect any uncaught exception caused by Android system-server death across all threads (main thread and background threads) and all Android API levels supported by the app, including:
  - Direct `android.os.DeadSystemRuntimeException` (Android 13+ / API 33+).
  - Direct `android.os.DeadSystemException` (Android 7.0+ / API 24+).
  - Any wrapper exception (such as `RuntimeException` or framework transaction wrappers) whose cause chain contains `DeadSystemException` or `DeadSystemRuntimeException` at any nesting depth.
- **FR-02 (Suppress Crash Report Recording):** When an uncaught exception is identified as a system-server death, do not write a crash report to local storage and do not mark or pollute crash-reporting deduplication history.
- **FR-03 (Clean Process Termination):** When a system-server death occurs, do not attempt to swallow the exception or keep the main event loop running. Allow the dying process to terminate cleanly via standard OS process teardown (since the Android system server is already dead and subsequent OS IPC calls cannot succeed).
- **FR-04 (Discard Pre-Existing Pending Reports on Next Launch):** If a previously saved pending crash report on disk (for example, captured by an older app version before updating) represents a `DeadSystemException` or `DeadSystemRuntimeException`, silently discard it before showing any crash-report prompt on launch.
- **FR-05 (Preserve Genuine Crash & ANR Reporting):** All other uncaught exceptions — including unrelated `DeadObjectException` failures from non-system services, generic `RemoteException` errors, `RuntimeException` crashes, and genuine app bugs — must continue to be captured and presented to the user exactly as before.
- **FR-06 (Diagnostic Logging):** Emit a concise warning log entry when a system-server death crash report is suppressed so developers inspecting live device logs can still see why no report was written.

## Non-Functional Requirements

- **NFR-01 (API-Level Safety):** Detection must work safely on all supported Android versions (including API levels below API 33 where `DeadSystemRuntimeException` does not exist in the Android framework) without causing class-loading errors (`NoClassDefFoundError` / `ClassNotFoundException`).
- **NFR-02 (Zero Overhead on Normal Execution):** The check runs only on the uncaught-exception path and when evaluating pending crash reports at launch, adding zero runtime CPU, memory, or battery overhead during normal app usage.
- **NFR-03 (Cycle & Depth Safety):** Cause-chain inspection must safely handle deeply nested or self-referencing/cyclic exception chains without hanging or causing stack overflow.
- **NFR-04 (No UI Regressions):** No new UI screens or dialogs are introduced; existing Mobile and Android TV crash-report dialogs, settings toggles, and Android TV D-pad focus/readability behaviors remain unchanged.
- **NFR-05 (Automated Verification):** Detection and filtering behavior must be verifiable via automated unit tests covering direct, wrapped, multi-level nested, cyclic, and negative (non-`DeadSystem`) exception cases.

## Edge Cases & Error States

- **Wrapped in `RuntimeException` or transaction exceptions:** On Android 7–12 (API 24–32), `RemoteException.rethrowFromSystemServer()` wraps `DeadSystemException` in a generic `RuntimeException` rather than `DeadSystemRuntimeException`; detection must still match via the cause chain.
- **Unrelated `DeadObjectException`:** A `DeadObjectException` from a third-party app, content provider, or media service (not `DeadSystemException`) is NOT a system-server death and must NOT be suppressed.
- **Background thread system-server death:** A background worker or coroutine invoking a system service (e.g., storage, connectivity, notification, or package manager) when `system_server` dies must be suppressed identically to main-thread activity launch failures.
- **Cyclic or deep cause chains:** Malformed or self-referencing `Throwable.cause` chains must terminate safely within a bounded traversal without infinite loops.
- **Pre-existing report saved before upgrade:** A user who experienced the `error.txt` crash on an earlier version and updates UFM before reopening the app must not be prompted to submit that stale `DeadSystemRuntimeException` report.
- **Crash reporting disabled by user:** If the user has disabled Crash & ANR Reporting in Settings, existing disabled behavior continues unchanged.

## Out of Scope

- Attempting to recover from or keep the application process alive after `system_server` dies.
- Suppressing unrelated `DeadObjectException` or generic `RemoteException` crashes from non-system services.
- Changing the user-facing crash report dialog design, submission endpoint, or Settings UI.
- Modifying how unrelated framework crash guards or ANR watchdog filters behave.

## Success Criteria

- [ ] A main-thread `DeadSystemRuntimeException` caused by `DeadSystemException` during activity launch (matching `error.txt`) writes no crash report to disk, shows no crash dialog on next launch, and allows the process to terminate cleanly.
- [ ] A `DeadSystemException` or `RuntimeException(DeadSystemException)` on any thread (main or background) and on any supported Android API level (including below API 33) writes no crash report and causes no class-loading errors.
- [ ] Any pre-existing pending crash report on disk for `DeadSystemException` or `DeadSystemRuntimeException` is silently discarded on launch without displaying the crash report dialog.
- [ ] Unrelated exceptions (including non-system `DeadObjectException`, `NullPointerException`, `IllegalStateException`, and other `RuntimeException`s) continue to be recorded and prompted normally.
- [ ] Automated unit tests pass covering all positive, negative, nested-cause, and cyclic-cause cases.
