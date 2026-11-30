# Clarifications: Interactive Mobile Browser Toolbar & More Menu Quick Guide

## Status
Answers received — ready for `/plan` (and `/tasks` once the plan is approved)

## Questions and Answers

### Strings and Localisation
**Q1.** On Local/SD the 5th toolbar icon re-indexes storage (`btnRefreshIndex`, visible only when indexed), whereas on Network/Online it refreshes the remote directory (`btnRefresh`). How should that step's title and description be worded?
**A:** Context-specific copy — **"Re-index Storage"** on Local/SD (when the index icon is visible) and **"Refresh Folder"** on Network/Online.

### Navigation and Entry Points
**Q2.** What label and placement do you want for the on-demand replay entry?
**A:** **"Quick Guide"** in the More menu only, placed right above **Settings** (matching the placement and icon style of "Tab Gestures Guide" in Tabbed Mode). No separate entry in Settings is needed.

### Business Logic and Interaction
**Q3.** On top-bar Steps 1–5 (Search, View Mode, Sort, New File / Folder, Refresh / Index), should tapping the highlighted icon act as a safe preview that advances the guide?
**A:** Yes — safe preview on Steps 1–5 (tapping the highlighted icon shows a brief checkmark confirmation and advances without opening sheets/dialogs or changing view mode). Step 6 (**More**) performs the live action of opening the real More menu, and all More-menu steps (**New Tab**, **Twin Window**, **Flat View**, **Copy Folder Path**, **Safely Remove Drive**, **Settings**) act as safe non-navigating, non-destructive previews that advance the guide.

### Data, State and Lifecycle
**Q4.** On first run, how should dismissing early (Back on Step 1) and screen rotation behave?
**A:** Both **Skip** and **Back on Step 1** mark the guide as seen (matching Tab Gestures Guide; during replay, dismissing never alters the persisted "seen" state). Screen rotation / window resize preserves the current active step — including keeping the More menu open and re-anchored if rotated during Phase 2.

### Rollout
**Q5.** Should existing users upgrading to this version also see the quick guide once on their next browser visit?
**A:** Yes — show once to all mobile users (both new installs and upgrading users) who have not yet seen this guide (default `false` in shared preferences).

## Spec / Plan Impact
- **spec.md:** All answers are fully aligned with [spec.md](file:///F:/Share/UFM/.plans/spec.md); no structural changes to `spec.md` are required. (Q1 refines the copy of FR-07 Step 5, Q2 locks the replay menu label/placement in FR-04, Q3–Q5 confirm exact behavior for FR-10/FR-11/FR-12/FR-02.)
- **plan.md:** Not yet created. All 5 confirmed answers will directly inform `/plan` and `/tasks`.

## Confirmed — Ready for Next Phase
All clarification questions are answered and recorded. No `spec.md` changes are outstanding. Proceed to `/plan` to design the architecture before `/tasks`.
