# Clarifications: TV Connection Stability, Standby Reliability & Cold-Launch Fallback

## Status
Answers received — ready for /tasks (or /plan)

## Questions and Answers

### Data and State
**Q1.** What maximum timeout should the mobile app wait on cold launch when checking if a restored TV share is reachable before falling back to the Main Menu?
**A:** 2 seconds (fast fail so cold launch never feels hung).

### Business Logic and Edge Cases
**Q2.** On cold launch in Twin Window mode, if one pane is an unreachable TV share and the other pane is valid local storage, what should happen?
**A:** Keep the working pane intact and redirect/reset only the unreachable TV pane to local storage or Main Menu.

**Q5.** How should mobile-side TV rediscovery (when a paired TV wakes or changes local IP) be triggered?
**A:** Automatically on screen resume and on connection failure/Connect tap, silently updating the paired TV's saved IP when matched by device ID.

### UI and Layout / Error Handling
**Q3.** In the active browsing Connection Failed empty state (Standalone, Tabbed, Twin Window), should the Retry and Return to Main Menu buttons apply to TV shares only or all network/cloud connection failures?
**A:** Show Retry and Return to Main Menu buttons below the error message for all connection failures (TV and Network).

### Navigation, Entry Points & TV-Specific
**Q4.** When should the Android TV battery / energy-saver exemption prompt & Sony Bravia guidance be shown?
**A:** Show a one-time `UFMStandard` TV dialog when the background server is enabled and exemption is missing (with a "Don't ask again" option), plus a Settings action row to reopen it anytime.

## Spec / Plan Impact
- **FR-02 (Recoverable Error State During Browsing):** Broadened slightly from TV shares only to all connection failures (TV and Network) in `NetworkBrowserActivity` and `NetworkBrowserFragment` (Retry + Return to Main Menu buttons below the error message).
- **NFR-01 (Fast Cold-Launch Timeout):** Concrete timeout value confirmed as **2 seconds**.
- **FR-04 (Android TV Battery / Energy-Saver Exemption & Guidance):** Concrete UX confirmed as a one-time `UFMStandard` TV dialog (with "Don't ask again") when the TV background server is enabled and exemption is missing, plus a Settings action row to reopen it anytime.
- **FR-05 / FR-06 (Rediscovery):** Concrete triggers confirmed as automatic rediscovery on screen resume and on connection failure / Connect tap, silently updating the paired TV's saved IP when matched by device ID.
- **Affected Device Matrix (from `tv2.jpeg`, `tv3.jpeg`, `tv4.jpeg`):**
  - `LEAP-S1` — Android TV OS 14 (API 34), build `UKG3.240613.001.C1.4.1_20261106`
  - `NVIDIA SHIELD Android TV` — Android TV OS 11 (API 30), SW `9.2.4(33.2.0.400)`
  - `Sony BRAVIA 4K AE2` (Bravia 7) — Android TV OS 14 (API 34), build `BRAVIA_AE2_EU-user 14 UKN4.250422.001`
  - `/plan` must specifically audit Android 14 (API 34) foreground service, standby network, and wake/Wi-Fi lock behavior alongside Android 11 TV compatibility and Sony Bravia OEM standby restrictions.
- Note: `.plans/plan.md` does not exist yet; these clarifications will feed directly into `/plan` and `/tasks`.

## Confirmed — Ready for /tasks
All questions are answered and documented. Ready to proceed to `/plan` (if architecture planning is desired first) or `/tasks`.
