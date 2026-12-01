# Clarifications: Configurable Index Indicator & Automatic Everywhere Indexing

## Status
Answers received — ready for `/plan` (and `/tasks` once the plan is approved)

## Questions and Answers

### UI and Layout
**Q1.** Quick Setup Wizard UI: Include a live mini preview of the lightning bolt badge?
**A:** Yes — include a live mini file/folder row preview that toggles the lightning bolt badge on/off as the user switches between Hide and Show.

**Q2.** Settings card icon: How should the lightning bolt icon be registered?
**A:** Reuse `ic_lightning` and register it as a customizable Settings card icon in Icon Customization (following the Icon Registration Checklist for settings card icons).

### Navigation and Entry Points
**Q3.** Quick Setup Wizard placement: Where should the Index Indicator step appear?
**A:** Right after Hidden Files (Step 10 of 12 on Mobile, Step 7 of 9 on TV).

### Business Logic & Automatic Indexing
**Q4.** External/background change sync strategy when UFM is closed?
**A:** Live OS monitoring while UFM is running + fast incremental reconciliation on every app launch/resume (no periodic background WorkManager job while closed).

**Q5.** Sync UX & open folder refresh behavior when automatic indexing runs?
**A:** Run silently (no toasts/dialogs) and auto-refresh the currently open folder's list, index badges, and folder sizes when changes affect it.

## Spec / Plan Impact
- **spec.md:** No breaking changes required — all 5 answers refine existing functional and non-functional requirements (FR-05, FR-07, FR-08, FR-13, FR-15, NFR-02).
- **plan.md:** Not yet created. These confirmed answers will directly guide `/plan` architecture and `/tasks` breakdown.

## Confirmed — Ready for /plan & /tasks
All clarification questions have been answered and recorded. No spec changes are outstanding. Run `/plan` next to design the implementation architecture, then `/tasks` to generate the ordered task checklist.
