# Clarifications: Restore Root Storage Access & Error Reporting Hotfix

## Status
Answers received — `spec.md` updated to Mobile-only scope & passive-gate detail; ready for `/plan` & `/tasks`

## Questions and Answers

### Android & UFM-Specific Conventions / Platform Scope
**Q1.** Existing code enforces a Mobile-only SEC-POLICY for Root Access (hiding Root Storage and the Root Settings card on Android TV), whereas `spec.md` lists Both Mobile and Android TV. Which should apply?
**A:** Keep Root Access Mobile-only (matching existing `RootPreferenceManager` SEC-POLICY and Main Menu tile behavior).

### Business Logic and Edge Cases / Root Detection
**Q2.** Some root solutions (KernelSU / APatch mountless root, repackaged/hidden Magisk) can evade passive file/package checks. How should Settings handle root detection?
**A:** Keep passive `RootDetector` as the strict gate to show/enable the Settings toggle, and expand its known binaries, packages, and markers (including Android 11+ package visibility `<queries>`).

### Data and State / Root Shell Strategy
**Q3.** What should the root shell mount-namespace strategy be?
**A:** Prefer global mount namespace (`--mount-master`) when supported, and automatically fall back to standard `su` whenever mount-master fails or returns a non-root shell (never caching a broken non-root shell).

### UI and Layout / Error Handling
**Q4.** How should the root enumeration error & Retry state be displayed inside the file browser?
**A:** Reuse the browser pane's centered empty-state area: show a warning icon, localized root-error message, and a **Retry** button right below it.

## Spec / Plan Impact
- **`spec.md` update needed (Q1 — Platform Scope):** Update `Platform & Flavour Scope` from `Both (Mobile and Android TV)` to `Mobile only` (preserving the existing Mobile-only `RootPreferenceManager` SEC-POLICY), remove the Android TV User Story, `FR-09`, and TV Success Criterion, and clarify that Android TV remains intentionally excluded from Root Access.
- **`spec.md` refinement (Q2 — Root Detection Gate):** Clarify in `FR-01` that passive detection remains the strict gate for surfacing/enabling Root Access in Settings (zero `su` calls at startup), expanded to cover broader binaries, root manager packages, and markers.
- **`plan.md`:** No `plan.md` exists yet for this hotfix; Q1–Q4 will directly guide `/plan` once `spec.md` is updated.

## Confirmed — Ready for /tasks
All clarification questions are answered and `spec.md` has been updated to match Q1 (Mobile-only) and Q2 (passive-gate). Proceed to `/plan` and `/tasks`.
