# Clarifications: Android 17 Local Network Access, Windows 11 NFS Compatibility & First-Run Setup Wizard Improvements

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** The First-Run Setup Wizard already has Step 1: View Density & Layout (`OnboardingViewDensityActivity`). For the new Appearance step, which options should it include?
**A:** All 4 theme modes (**System Default, Light, Dark, and AMOLED Black**) + **Material You (Dynamic Color)** toggle on Android 12+ mobile. (Layout/View remains in the existing dedicated View Density step.)

**Q2.** On Android TV, the app currently uses a fixed dark TV theme (`Theme.UltimateFileManager.Tv`). Should the new Appearance step be skipped on Android TV or shown with TV-specific options?
**A:** **Skip the Appearance step on Android TV** (same pattern as Left-Handed FAB and Edge Drawer), since TV uses a fixed dark theme.

### Navigation and Entry Points
**Q3.** Where in the First-Run Setup Wizard order should the new Appearance step be placed?
**A:** **Step 1** (before View Density), so the chosen theme applies immediately to the rest of the wizard. (Total steps: 11 on Mobile, 8 on Android TV.)

**Q4.** On Android 17, when Local Network Access is not yet granted and the user opens the Network Shares screen, should the rationale dialog pop up automatically on screen open or only after tapping an action?
**A:** **Auto-show the rationale dialog immediately on opening Network Shares** (when permission is not yet granted), plus display a **persistent permission-required banner** with a Grant / Open Settings action if the user declines.

### Business Logic and Edge Cases
**Q5.** How should the Windows 11 NFS server compatibility fix be scoped?
**A:** **Audit and fix all post-`v2.1.4` NFS regressions** across discovery, mount/NFSv3–v4 auto-fallback, and Windows export paths (supporting Windows Services for NFS, WinNFSd, and haneWIN NFS Server).

**Q6.** In Setup Wizard Reconfigure Mode (when an existing user re-opens the wizard from Settings), should the Hidden Files step load their currently saved setting?
**A:** **Yes** — load the user's current saved preference in Reconfigure Mode; pre-select **Show hidden files = ON** only on fresh installs (and when skipping remaining steps during a fresh install).

### Testing and Acceptance
**Q7.** What test environment will be available for `/test` verification?
**A:** **Unit tests** for Android 17 permission gating and Windows 11 NFS discovery/path/fallback logic + **standard Android device testing** (no Android 17 physical device locally).

### Anything Else
**Q8.** Dialog styling requirement confirmed by user.
**A:** **All dialogs** created or modified across this feature (Local Network rationale dialog, SMB/NFS/DLNA scan dialogs, permission-required states, and NFS error dialogs) must strictly follow `UFMStandard` (frosted glass container, transparent window background, embedded primary-over-secondary buttons, Mobile & TV button styles, and D-pad focus support on TV).

## Spec / Plan Impact
- **`.plans/spec.md`:** Updated to align FR-01, FR-16, NFR-01, NFR-02, and Success Criteria with Q1–Q4 and the explicit `UFMStandard` dialog compliance requirement (Q8).
- **`.plans/plan.md`:** Cross-checked against `.plans/spec.md` and all 8 clarifications. No open ambiguities or architectural conflicts remain. Note: reuse existing `item_banner_local_network_permission.xml` (plus a TV companion if needed) instead of duplicating a new mobile banner layout.

## Confirmed — Ready for /tasks
All 8 clarification items have been answered and cross-checked against `.plans/spec.md` and `.plans/plan.md`. No gaps remain — ready to proceed directly to `/tasks`.
