# Clarifications: UFM Media Player Standard-First Startup & Seamless MPV Upgrade

## Status
Answers received — spec.md update recommended for FR-02 and FR-06 before /plan and /tasks.

## Questions and Answers

### Data and State
**Q1.** How should Settings represent "start Standard, auto-upgrade to MPV" vs. "Standard-only"?
**A:** Add **Auto (Standard → MPV)** as the default, alongside **Standard** (Standard-only, never upgrades) and **MPV Pro** (explicit retry/upgrade, still starting on Standard first).

**Q2.** Should Standard-first startup apply to existing users with saved preferences?
**A:** Yes — apply Standard-first startup to **all users** (including existing installs).

### UI, Notifications, and Navigation
**Q3.** What visual/toast feedback should appear on MPV upgrade or unsupported detection?
**A:** **Silent upgrade & silent unsupported detection** (only update the engine badge if visible; no toast interruption).

**Q4.** How should the MPV chip in the Player Quick Menu behave when MPV was auto-disabled on the device?
**A:** **Disable/grey out** the MPV chip in the Quick Menu when the device is marked unsupported (re-enable/retry via **Settings** only).

### Business Logic and Edge Cases
**Q5.** When should the upgrade from Standard to MPV happen if the user is interacting with playback?
**A:** Upgrade as soon as MPV is ready, **unless the user is actively scrubbing** (wait until scrub/seek finishes before switching).

### Testing and Acceptance
**Q6.** Which devices, flavours, and sources should be prioritized in verification?
**A:** Android TV (both unsupported MPV TVs and MPV-capable TVs) + Mobile (MPV-capable devices) across local and network/SMB sources.

## Spec / Plan Impact
Two requirements in `.plans/spec.md` are affected by these clarifications:
1. **FR-02 (Default Engine Preference):** Update to state that **Auto (Standard → MPV)** is the default engine preference (starting on Standard and upgrading to MPV when supported), alongside explicit **Standard** (Standard-only) and **MPV Pro** (explicit retry/upgrade, still starting Standard-first).
2. **FR-06 (Manual Override / Retry):** Update to state that when MPV is auto-disabled on an unsupported device, the Quick Menu MPV chip is disabled/greyed out, and clearing the unsupported-device flag to retry MPV is done from **Player Settings**.

(No `.plans/plan.md` exists yet for this feature; these clarifications will feed directly into `/plan` and `/tasks`.)

## Confirmed — Ready for /tasks
Pending confirmation to apply the two updates above to `.plans/spec.md`, after which you can proceed to `/plan` and `/tasks`.
