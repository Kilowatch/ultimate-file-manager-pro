# Clarifications: Fix 32-bit ARM Seccomp Crash (SIGSYS / Syscall 422) on Android 8–10 (Issue #68)

## Status
Answers received — ready for `/plan` (and `/tasks` once plan is approved)

## Questions and Answers

### Build Environment & Toolchain
**Q1.** Upgrade Go in WSL Ubuntu from 1.26.0 to the latest Go 1.26.x patch release (containing the `golang/go#78936` fix) to rebuild `rclone.aar`?
**A:** Yes — upgrade WSL Go from 1.26.0 to the latest Go 1.26.x patch release with the upstream fix.

### Business Logic & Scope
**Q2.** Scope of the fix — rebuild `rclone.aar` only, or also avoid eagerly loading `libgojni.so` on cold startup when no SMB sessions exist?
**A:** Fix `rclone.aar` AND guard `SmbSessionPool.closeAll()` so `libgojni.so` is not eagerly loaded on cold startup when no SMB sessions exist.

### Testing and Acceptance
**Q3.** How should runtime acceptance testing be performed?
**A:** Static binary verification (confirming syscall 422 is absent on `android/arm`) + runtime smoke testing on connected device(s).

## Spec / Plan Impact
- **Q2 (Startup Lazy-Loading):** Adds a minor functional requirement beyond the initial `spec.md`: cold startup must not eagerly load the native Go library when no SMB sessions have been opened yet (e.g., guarding `SmbSessionPool.closeAll()` on initial network connectivity callbacks). This improves cold-start speed and memory footprint on all devices in addition to eliminating unnecessary early native initialization.
- **Q3 (Acceptance):** Success criterion #4 in `spec.md` (runtime verification on a 32-bit ARM API 26–29 device) will be satisfied via static binary disassembly verification confirming syscall 422 (`futex_time64`) is not called on `android/arm`, paired with runtime smoke testing (launch, SMB, and cloud storage) on connected device(s).

## Confirmed — Ready for Next Phase
All clarification questions are answered and recorded. Because `.plans/plan.md` has not yet been written for Issue #68, the next step is `/plan` (followed by `/tasks`).
