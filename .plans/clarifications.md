# Clarifications: IDM-Level Download Manager

## Status
Answers received — ready for `/plan` (and then `/tasks`)

## Questions and Answers

### Business Logic and Edge Cases
**Q1.** What default values should be used for the multi-segment engine, concurrency, and auto-retry?
**A:** 8 segments default (1–16 configurable range), 2 MB minimum split size, 3 maximum concurrent downloads (1–5 configurable range), and 3 auto-retries with exponential backoff (5s / 15s / 45s).

**Q2.** Should any IDM-level Download Manager features be gated behind Pro/Premium, or available to all users?
**A:** Free for all users across Google Play, Amazon, and FOSS/F-Droid (matching the existing Download Manager).

**Q3.** How should Auto-Categorization behave by default and how configurable should the rules be?
**A:** OFF by default (opt-in so existing users' download folder stays unchanged), with customizable extension-to-folder rules when enabled.

### UI and Layout
**Q4.** Where should the new IDM settings (threads, concurrency, speed limit, auto-retry, categorization, duplicate policy, constraints, scheduler) live?
**A:** A dedicated **Download Settings** screen (with both mobile and Android TV layouts, following `attachBaseContext`, `EdgeToEdge`, and `UFMStandard`) launched from the Download Manager toolbar, plus a quick **Scheduler** button and **Speed Limit** pill directly in the Download Manager toolbar.

### Navigation and Entry Points
**Q5.** What should tapping a download item in the list do?
**A:** Tapping a **Completed** item opens the file directly; tapping an **Active / Paused / Queued / Failed** item opens the **Download Details** dialog (per-segment progress bars, live telemetry, Refresh URL, per-download speed cap, priority, checksum). An overflow menu / long-press exposes all actions (Open, Reveal in Folder, Details, Verify Checksum, Refresh URL, Priority, Delete) on any item.

### Data and State
**Q6.** How should scheduled downloads and auto-resume behave across app restarts and device reboots (especially on Android 15+)?
**A:** Use Android-15-safe background scheduling (WorkManager) for time-window schedules; interrupted downloads stay `Paused` on app/device restart unless the user enables **Auto-resume on app open**.

**Q7.** How should download destinations work with multi-segment random-access writing?
**A:** Require direct writable local storage paths (Internal Storage / writable SD paths, matching the existing Folder Picker) for direct random-access segment writing.

## Spec / Plan Impact
- **Minor refinement to FR-28 in `.plans/spec.md`:** Q6 clarifies that "Auto-resume on launch/boot" scopes specifically to **Auto-resume on app open** for interrupted downloads (avoiding Android 15+ background `dataSync` FGS boot-start restrictions), while time-window schedules persist and trigger via Android-15-safe background scheduling (WorkManager).
- **UI scope confirmation:** Q4 introduces a dedicated Download Settings screen (mobile + TV layouts) in addition to the existing Download Manager screen.
- **Plan status:** `.plans/plan.md` has not yet been generated for this feature, so all confirmed answers above will feed directly into `/plan`.

## Confirmed — Ready for `/plan`
All 7 clarification questions have been answered by the user. No blocking ambiguities remain. Proceed to `/plan` to design the architecture before breaking into `/tasks`.
