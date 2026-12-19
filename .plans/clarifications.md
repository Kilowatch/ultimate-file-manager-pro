# Clarifications: Android TV Media Player Control Focus Labels

## Status
Answers received — ready for /tasks (plan.md and tasks.md updated below to match)

## Questions and Answers

### TV Player Label Behavior
**Q1.** For Repeat and Shuffle on Android TV, what should the floating pill display?
**A:** Show static short action names only ("Repeat", "Shuffle").

### UI and Layout
**Q2.** Where in TV Media & Player Settings should the "Control Focus Labels" toggle row appear, and with which icon?
**A:** At the bottom of **Player Controls & Gestures**, using a **new icon** drawable (`ic_control_focus_labels.xml`).

## Spec / Plan Impact
- **`.plans/spec.md` (FR-05):** Clarification refines Repeat/Shuffle to static short action names (*Repeat*, *Shuffle*) instead of state-suffixed labels. Play/Pause (*Play* / *Pause*) and Skip Back / Skip Forward (configured duration) remain dynamic as previously confirmed.
- **`.plans/plan.md`:**
  1. `UFMPlayerActivity.kt`: Repeat and Shuffle use static short strings (`R.string.repeat`, `R.string.icon_media_shuffle`) instead of dynamic `player_toast_repeat_*` / `player_toast_shuffle_*`, and no longer need `refreshCurrent()` inside their click handlers.
  2. `activity_media_player_settings_tv.xml`: Place `cardTvPlayerFocusHints` at the **bottom** of `cardGroupPlayerControls` (instead of immediately below `cardPlayerButtonToasts`).
  3. **New Icon (`res/drawable/ic_control_focus_labels.xml`):** Triggers UFM's Icon Registration Checklist:
     - `app/src/main/res/drawable/ic_control_focus_labels.xml` (new vector icon)
     - `IconCustomizationManager.kt` (`ALL_BUILTIN_ICONS`)
     - `IconCustomizationActivity.kt` (`IconItemData` in Settings category)
     - `IconPackExportActivity.kt` (icon ID in Settings category)
     - `MediaPlayerSettingsActivity.kt` (`applySettingsCardIcons()` entry for `cardTvPlayerFocusHints`)
     - `strings.xml` (`icon_settings_tv_player_focus_hints`)
     - (Toolbar icons checklist items `ToolbarIconsActivity.kt` / `ToolbarIconsPreferenceManager.kt` are not applicable since this is a settings card icon, not a browsing toolbar action.)
- **`.plans/tasks.md`:** Updated to match the plan changes above (new icon creation + registration tasks, static Repeat/Shuffle labels, bottom placement in `cardGroupPlayerControls`).

## Confirmed — Ready for /tasks
All questions are answered and `.plans/plan.md` and `.plans/tasks.md` are synced with the confirmed decisions.
