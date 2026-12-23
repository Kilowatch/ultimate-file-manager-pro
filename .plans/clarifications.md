# Clarifications: Background Tasks View Page

## Status
Answers received — ready for /tasks

## Questions and Answers

### Notifications & Services
**Q1.** How should persistent notifications behave for Downloads vs. other background tasks?
**A:** One unified ongoing notification via `BackgroundTaskService` (keep `TransferService` for external streaming keep-alive only; silence `DownloadService`'s duplicate ongoing notification while `BackgroundTaskService` is active).

### UI and Layout
**Q2.** When starting Copy, Move, Extract, or Compress inside the browser, should the existing in-app progress dialog still show?
**A:** Keep existing in-app progress dialogs with a **"Run in Background"** button that detaches them cleanly while the task continues running in `BackgroundTasksActivity`.

### Business Logic and Edge Cases
**Q3.** Where should file conflict resolution dialogs appear when a conflict occurs?
**A:** Show the conflict dialog immediately if the user is on the launching browser or `BackgroundTasksActivity`; otherwise pause the task in **`Waiting for Conflict`** with a notification action that opens directly into resolution.

**Q4.** What should **Retry** do on a failed Copy, Move, Extract, or Compress task?
**A:** Track and retry only failed items when available; otherwise re-run the operation cleanly without overwriting already-completed items.

### Security & Privacy (Vault)
**Q5.** How should Vault task details be displayed inside `BackgroundTasksActivity` vs. system notifications?
**A:** Redact Vault names/paths in system notifications always, **and** also redact them inside `BackgroundTasksActivity` (e.g., `"Encrypted Vault"`) unless the Vault is currently unlocked.

### Navigation, Entry Points & Icon Registration
**Q6.** Where should the new **Background Tasks** section sit in Settings, and what icon should it use?
**A:** Place the new **Background Tasks** section right after **Servers & Indexing** (immediately before **Security**) and **create a new vector icon** (`res/drawable/ic_background_tasks.xml`) registered across the icon-customization files per `CLAUDE.md`.

## Spec / Plan Impact
- **`plan.md` updated** to reflect:
  1. New vector icon `app/src/main/res/drawable/ic_background_tasks.xml` + full registration across `IconCustomizationManager`, `IconCustomizationActivity`, `SettingsActivity`, `ToolbarIconsActivity`, `IconPackExportActivity`, `ToolbarIconsPreferenceManager`, and `strings.xml`.
  2. Vault redaction rule tightened: redact Vault names/paths in both system notifications **and** `BackgroundTasksActivity` unless unlocked.
  3. Foreground vs. background conflict routing explicitly specified (show immediately on launching browser or `BackgroundTasksActivity`; otherwise pause as `WAITING_CONFLICT`).
  4. `DownloadService` duplicate ongoing notification silenced while `BackgroundTaskService` owns the unified summary notification.
  5. Retry semantics specified (retry failed items when tracked; otherwise re-run skipping already-completed items).
- **`spec.md`**: No breaking requirement changes; all answers refine existing FRs.

## Confirmed — Ready for /tasks
All clarification questions are answered and reflected in `.plans/plan.md`. No open questions remain before `/tasks`.
