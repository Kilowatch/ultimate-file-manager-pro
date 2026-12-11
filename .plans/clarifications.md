# Clarifications: Android TV UFM Built-in Elevated Access (Direct Local ADB Without PIN)

## Status
Answers received — ready for `/plan` or `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** How should the connecting / awaiting TV approval state be shown on TV when UFM connects to local ADB on port 5555?
**A:** Inline on the UFM Built-in card & hero panel (status shows awaiting TV approval, action button switches to **Cancel**), so it does not compete with Android TV's native **"Allow USB/Network debugging?"** system dialog.

**Q2.** Should the left-column TV Setup Guide card (`cardSetupGuide`) be updated for UFM Built-in?
**A:** Yes — update the TV Setup Guide steps when UFM Built-in is the hero/featured option (1. Enable ADB / Network Debugging in Developer Options, 2. Select Connect on UFM Built-in, 3. Approve "Allow debugging?" on your TV).

### Data and State
**Q3.** Which buttons should appear on the TV UFM Built-in card once configured/connected?
**A:** 2 buttons: **Disable** (or **Reconnect** / **Enable**) + **Open Developer Options**, plus the **Allow App Access** toggle switch. Do not show a separate **Forget / Re-pair** or **Reset** button on TV since there is no PIN pairing to forget.

### Business Logic and Edge Cases
**Q4.** What timeout should apply to an interactive TV **Connect** attempt while waiting for the user to approve Android TV's "Allow debugging?" prompt?
**A:** 45 seconds (with **Cancel** and the TV remote **Back** button always aborting immediately). Silent background auto-reconnects remain fast (~5 seconds).

### Testing and Acceptance
**Q5.** Which TV devices/platforms will be used for verification?
**A:** Android TV / Google TV (Android 11–14+), while still supporting pre-Android 11 Android TV / Fire TV per spec FR-05.

## Spec / Plan Impact
- **FR-09 (`spec.md`):** Clarified by **Q3** — on Android TV, the UFM Built-in card exposes the **Allow App Access** switch plus 2 buttons (**Disable / Reconnect / Enable** and **Open Developer Options**), without a separate "Forget / Re-pair" or "Reset" button. (No contradiction with the core spec; this makes FR-09 concrete for TV.)
- **FR-07 (`spec.md`):** Clarified by **Q1** & **Q4** — inline connecting/awaiting-approval state on the card and hero panel, **Cancel** button + Back-button cancellation, and a 45-second interactive authorization timeout.
- **TV Setup Guide:** Clarified by **Q2** — left-column Setup Guide updates to TV ADB steps when UFM Built-in is the hero option.
- **No `plan.md` exists yet** for this feature — these clarifications will feed directly into `/plan` (or `/tasks`).

## Confirmed — Ready for Next Phase
All questions have been answered and recorded. No unresolved ambiguities remain.
