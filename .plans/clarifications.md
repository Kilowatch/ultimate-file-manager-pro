# Clarifications: Suppress Unactionable Android System-Server Death (`DeadSystemException`) Crash Reports

## Status
Answers received — ready for /tasks (no remaining gaps)

## Review Summary

Reviewed [spec.md](spec.md) and [plan.md](plan.md) against all clarification categories (UI/Layout, Navigation, Data/State, Business Logic/Edge Cases, Error Handling, Strings/Localisation, UFM/Android Conventions, TV-Specific, and Testing):

- **Core scope & process behavior:** Explicitly confirmed during `/specify` — cover all `DeadSystemException` / `DeadSystemRuntimeException` crashes across any thread and any supported Android API level; suppress crash report recording and next-launch prompts while letting the dying process terminate cleanly via the default uncaught exception handler.
- **API-level & inheritance safety:** Class-name hierarchy matching (`android.os.DeadSystemException` and `android.os.DeadSystemRuntimeException`) guarantees zero compile-time API-33 dependency on API 26–32 and never matches unrelated `DeadObjectException` or `RemoteException` crashes.
- **Stale pending reports:** `CrashReportDialogHelper` silently discards pre-existing `DeadSystem` crash report JSON files using a `seenPaths`-guarded drain loop so genuine pending reports behind them are still shown.
- **UI, TV, Strings, Flavours, Dependencies:** Zero UI/layout/string/dependency/R8 changes; `CrashReportManager` and `CrashReportDialogHelper` live in `app/src/main` and apply identically to Mobile and Android TV across Google Play, Amazon Appstore, and FOSS flavours.

No ambiguous requirements or unstated assumptions remain.

## Spec / Plan Impact
None — both `spec.md` and `plan.md` are complete and aligned.

## Confirmed — Ready for /tasks
All requirements and edge cases are confirmed with no open questions. Proceed directly to `/tasks`.
