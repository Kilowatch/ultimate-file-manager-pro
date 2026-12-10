# Clarifications: Root Storage Reliability on Android 17+ & Rooted Emulator Test Environment

## Status
Answers received — `spec.md` update flagged for Q1 (Mobile-only Root Storage SEC-POLICY) before proceeding to `/plan` / `/tasks`.

## Questions and Answers

### Platform & Security Policy
**Q1.** Android TV Root Access Policy: Currently, `RootPreferenceManager` enforces a Mobile-only security policy (`if (DeviceUtils.isTvDevice(context)) return false`), disabling Root Access Settings and Root Storage on Android TV. Should we lift this restriction or keep Root Storage Mobile-only?
**A:** Keep Root Storage **Mobile-only** (preserve the existing TV `SEC-POLICY`), and only show passive **Root Status** on the Android TV About screen (maintaining Android TV Focus & Button Readability compliance on About).

**Q2.** Passive vs. Active Root Check on About Screen: Should opening the About screen stay passive or actively probe `su`?
**A:** Stay **passive** on About open (check active/cached grant and `RootPreferenceManager` state only, never triggering a `su` popup automatically), and invoke `su` only when the user explicitly taps the **Root Status** row (on Mobile).

### Error UX & Diagnostics
**Q3.** Diagnostic Details & Copyable Report on Root Failures: Should we include a technical diagnostic summary and a "Copy Diagnostics" button in the About Root Status dialog and in the Root Storage error state?
**A:** **Yes** — show a concise technical summary (detected root manager, mount-master vs. standard `su` mode, failure reason, exit code) plus a **Copy Diagnostics** button in both the About Root Status dialog and the Root Storage error state.

**Q4.** Root Storage Entry When Root Toggle Is OFF in Settings: What should happen if a rooted user opens Root Storage (e.g., via bookmark, restored tab, or path jump) while the Root Access toggle in Settings is OFF?
**A:** Show the actionable Root Error / Grant state with a **Request Root / Enable Root Access** button that requests `su` and automatically enables the Root Access setting upon grant.

### Rooted Emulator (`F:\Share\UFM\Emulator`)
**Q5.** Which root method should the `F:\Share\UFM\Emulator` setup provision?
**A:** Official Android `google_apis` (`userdebug`) system image with `adb root` + working `su` (fast, official SDK image, plus a grant/deny test toggle script), **with an optional Magisk `rootAVD` patch script** for testing real Magisk grant/deny UI popups.

## Spec / Plan Impact
- **Q1 (`spec.md` update required):** `spec.md` currently states full Root Storage browsing and file operations on **Both Mobile and Android TV** (Platform & Flavour Scope, FR-07, FR-10, and Success Criteria). Because Q1 preserves the existing Mobile-only `SEC-POLICY`, `spec.md` should be updated so that:
  - Root Storage browsing, file operations, and Root Access Settings are scoped to **Mobile** (Standalone, Tabbed, Twin Window).
  - **Android TV** scope is limited to passive **Root Status** display in the About screen (with full Android TV Focus & Button Readability compliance).
- **Q2–Q5 (`spec.md` refinements):** Clarify passive-by-default About check (active probe on tap only), Copy Diagnostics action in About & Root Error state, automatic Root Access enablement upon grant from Root Storage error state, and `google_apis` `userdebug` + optional `rootAVD` Magisk script in `F:\Share\UFM\Emulator`.
- **Plan impact:** `.plans/plan.md` has not been created for this feature yet; these answers will directly guide `/plan` and `/tasks`.

## Confirmed — Ready for Next Step
All 5 clarification questions are answered and recorded. Once you confirm whether to update `.plans/spec.md` to reflect Q1–Q5, you can proceed to `/plan` (and then `/tasks`).
