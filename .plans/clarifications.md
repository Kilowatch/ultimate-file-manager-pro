# Clarifications: Reliable Protected Directory Listing Under Elevated Access

## Status
Answers received — ready for /tasks

## Questions and Answers

### Business Logic and Edge Cases
**Q1.** How should mount-prefix probing choose between candidate storage views for `Android/data` and `Android/obb`?
**A:** (Recommended) Score all mount candidates once per session/user and cache the one with the highest entry count (guarantees the fullest view).

### UI and Layout / Error Handling
**Q2.** When a protected folder hits `PermissionDenied` under active elevated access, how should the UI present it?
**A:** (Recommended) Show only the inline error/restriction state inside the browser (no interrupting popup dialog on top of it).

### Data and State / Diagnostics
**Q3.** What details should the "Copy Diagnostics" report include?
**A:** (Recommended) Match the existing Root diagnostics format: backend name, reason, exit code, working path, device model/Android version, and short stderr snippet.

### UI and Layout / Recovery Actions
**Q4.** Which action buttons should appear on the inline elevated-access error/restriction state?
**A:** (Recommended) Both buttons reuse existing `layoutProtectedPrompt` actions (Retry / Manage Elevated Access + Copy Diagnostics); also offer SAF grant only when Android < 14 and picker is available.

## Spec / Plan Impact
- **spec.md:** Fully aligned — no changes required.
- **plan.md:** Two minor refinements confirmed:
  1. Remove the `>= 10` early-exit heuristic in `resolvePrimaryPrefix` / `resolveSdPrefix` and instead score all candidate mounts once per session/user, caching the candidate with the highest entry count.
  2. Remove the automatic `showRomRestrictedProtectedDialog(...)` popup call from the `ShizukuListResult.PermissionDenied` branch in `FileBrowserActivity.kt` and `FileBrowserFragment.kt` so only the inline `layoutProtectedPrompt` error/restriction state is shown.

## Confirmed — Ready for /tasks
All questions are answered and plan refinements have been applied to `.plans/plan.md`.

### Additional Requirement — Multi-Strategy ADB Fallbacks & Diagnostic Commands
**Q5.** Ensure we try all legitimate ADB shell (`uid=2000`) commands/mount views possible to gain access to `Android/data` and `Android/obb`, and include useful ADB verification commands in diagnostics.
**A:** Added to `.plans/plan.md`:
- Expanded mount candidate scoring to include `/mnt/runtime/read/emulated/$userId`, `/storage/emulated/$userId`, and dynamic `/proc/mounts` matches (`emulated/$userId`, `fuse`, `sdcardfs`, `esdfs`), plus equivalent SD/USB candidates.
- Multi-strategy listing fallback chain in `listFilesDetailed`: `stat -L -c` / `stat -c` → `ls -1Ap` → `find -mindepth 1 -maxdepth 1` → `toybox ls -1Ap`, plus alternate-mount retry on failure or empty `Android/data` / `Android/obb` root.
- Include ready-to-run ADB diagnostic/verification commands in `buildDiagnosticReport(...)`.
