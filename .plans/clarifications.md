# Clarifications: Protected Data Folder Access & File Opening (Fix EACCES Permission Denied)

## Status
All answers received (Pass 1 & Pass 2) and `spec.md` aligned — ready for `/plan` and `/tasks`

## Questions and Answers

### Error Handling and Loading States
**Q1.** For large protected files that need preparation before viewing or external handoff, how should progress feedback and storage limits work?
**A:** Show a cancellable UFM glass progress dialog only when preparation takes >300ms (or file >5 MB), bounded by available free storage (requiring file size + 100 MB safety margin).

### Data and State
**Q2.** When should temporary staged copies of protected files be automatically cleaned up?
**A:** Clean up built-in viewer/editor temp files immediately on close (after save-back); clean up external-app temp files on next app resume after a 24h TTL or 250 MB LRU cap.

### Business Logic and Edge Cases
**Q3.** UFM's existing Root staging already auto-syncs edits made in external editors (like QuickEdit) on resume. Should `Android/data` & `Android/obb` follow the same behavior?
**A:** Yes — also sync back modifications made by external editors on app resume for Shizuku/Porter/Shevery & SAF (matching existing Root staging behavior).

### UI and Layout & TV-Specific
**Q4.** What UI should appear when opening a protected file fails due to missing, stopped, or revoked Elevated Access / SAF / Root?
**A:** UFMStandard glass dialog (mobile + `_tv.xml` with TV focus/unfocused standards) explaining the missing/revoked permission with direct action buttons (Elevated Access Setup / Grant SAF / Enable Root) and Dismiss.

### Error Handling and Save-Back Failure
**Q5.** If saving an edited file back to a protected data folder fails (e.g., service stopped or read-only file), how should the built-in editor respond?
**A:** Keep editor open with unsaved edits intact and show a UFMStandard dialog offering Retry, Re-authorize Access, and Save As (to an accessible folder).

### Navigation and Entry Points
**Q6.** How should inaccessible protected folders vs inaccessible protected files present permission guidance?
**A:** Keep the existing inline Protected Folder card/banner when entering an inaccessible protected folder, and show the actionable permission guidance dialog when opening a file or when permission is revoked mid-session.

### Built-in Elevated Access (Added Scope)
**Q7.** Should UFM include its own Built-in Elevated Access backend (local Wireless Debugging) placed 1st in Elevated Access ahead of Porter/Shizuku/Shevery, replicating Shizuku's automatic pairing-code detection and inline notification code entry?
**A:** Yes — add UFM Built-in (Wireless ADB) as the 1st option in Elevated Access (above Porter, Shizuku, Shevery), with automatic detection when the Wireless Debugging pairing code dialog is shown and an inline Direct Reply notification to enter the 6-digit pairing code without leaving Settings (plus a D-pad-friendly pairing flow on Android TV).

### Elevated Access UI, Lifecycle & UFM Conventions (Pass 2)
**Q8.** In the Elevated Access screen, how should the "Recommended" badge be placed now that UFM Built-in is 1st?
**A:** Move the "Recommended" badge to UFM Built-in (since no third-party app is needed) and remove it from Porter.

**Q9.** Once paired, how should UFM Built-in manage its local Wireless Debugging connection?
**A:** Connect on-demand (lazily when opening a protected folder or Elevated Access) and keep the session pooled while active — no permanent status-bar notification.

**Q10.** How should the UFM Built-in card behave on devices running Android 10 or lower (API < 30)?
**A:** Hide the UFM Built-in card on Android 10 and below (API < 30), since Wireless Debugging pairing requires Android 11+ and `Android/data` is already directly accessible.

**Q11.** If the user starts Wireless Debugging pairing on Mobile and leaves Settings without completing it, how should the background pairing listener behave?
**A:** Auto-stop after 5 minutes if no pairing completes, plus an explicit "Cancel" action button directly on the pairing notification.

**Q12.** How should UFM Built-in settings and pairing state interact with Settings Backup and re-pairing?
**A:** Include the enabled/disabled preference in `SettingsBackupManager`, keep ADB pairing keys device-local, and provide a "Forget / Re-pair" action on the card.

**Q13.** Should UFM Built-in Elevated Access and protected folder file opening be available to all users or gated behind Pro?
**A:** Free for all users (Free & Pro), matching existing Elevated Access (Porter / Shizuku / Shevery) and core file browsing.

## Spec / Plan Impact
- **Spec updated (`spec.md` — Overview, User Stories, FR-01..FR-12, Edge Cases, Out of Scope, Success Criteria):**
  - Incorporated **Q3** (external-editor auto-sync-back on app resume across Root, UFM Built-in, Porter/Shizuku/Shevery, and SAF).
  - Incorporated **Q7** (UFM Built-in Elevated Access placed 1st in Elevated Access, Shizuku-style automatic pairing service detection + Direct Reply notification code entry on Mobile, D-pad pairing on Android TV, and local auto-connect).
  - **Q8–Q13** resolve all implementation specifics for FR-10..FR-12 with no further changes needed to `spec.md`.
- **Plan note:** `.plans/plan.md` currently contains a previous feature's plan (DLNA Media Server) and has not yet been generated for this specification.

## Confirmed — Ready for /plan and /tasks
All clarification questions are answered and `spec.md` is aligned. Run `/plan` to generate the implementation plan for this feature, then `/tasks`.
