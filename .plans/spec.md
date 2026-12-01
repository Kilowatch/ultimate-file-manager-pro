# Specification: Fix 32-bit ARM Seccomp Crash (SIGSYS / Syscall 422) on Android 8–10 (Issue #68)

## Overview
GitHub Issue #68 reports an immediate crash on launch on a 32-bit ARM Android TV device (MiBox 3 International, Android 9 / API 28, v2.2.7-FOSS) with `Fatal signal 31 (SIGSYS), code 1 (SYS_SECCOMP): seccomp prevented call to disallowed arm system call 422` (`futex_time64`). Verification against the current v2.2.9 codebase confirms this defect is **still present and unresolved**. The app must launch and operate without triggering disallowed `time64` system calls under the Android seccomp sandbox on all supported 32-bit devices (Android 8.0 / API 26 and above).

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon Appstore, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (process-wide native runtime initialization affecting app startup and all network/cloud storage features)

## User Stories
- As an Android TV user on a 32-bit ARM device running Android 8.0–10 (such as MiBox 3 on Android 9), I want Ultimate File Manager Pro to launch cleanly without crashing so that I can use the app normally.
- As a Mobile or Android TV user on a 32-bit ARM device running Android 8.0–10, I want to browse SMB shares and cloud storage providers without triggering a `SIGSYS` seccomp termination so that all network and cloud features work reliably.
- As a user on modern 64-bit Android devices (including Android 15+ with 16 KB memory pages), I want all existing cloud storage and SMB features to remain fully functional and compliant with platform requirements without regressions.

## Functional Requirements
- **FR-01:** On 32-bit ARM devices running Android 8.0–10 (API 26–29), launching the app must complete without terminating due to `SIGSYS` / `SYS_SECCOMP` (specifically disallowed ARM syscall 422 / `futex_time64` or any other `time64` syscall not permitted by Android's API 26–29 seccomp policy).
- **FR-02:** On 32-bit ARM devices running Android 8.0–10 (API 26–29), initializing and using native SMB networking (discovery, browsing, and file transfers) must succeed without triggering a seccomp violation.
- **FR-03:** On 32-bit ARM devices running Android 8.0–10 (API 26–29), initializing and using cloud storage backends must succeed without triggering a seccomp violation.
- **FR-04:** All currently supported cloud storage backends and native SMB functionality must remain intact across all supported ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`).
- **FR-05:** The fix must apply uniformly across all build flavours (Mobile/TV × Google/Amazon/FOSS).

## Non-Functional Requirements
- **NFR-01 (Platform Compatibility):** Maintain full backward compatibility from `minSdk` 26 (Android 8.0) through `targetSdk` 37 (Android 17), including devices with restrictive vendor/Android 8–10 seccomp filters.
- **NFR-02 (16 KB Page Size Compliance):** All 64-bit native binaries must remain compliant with Android 15+ 16 KB memory page alignment requirements.
- **NFR-03 (ABI Coverage):** All four target ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) must be present and verified after the fix.
- **NFR-04 (No Performance or Feature Regression):** Startup time, SMB throughput, and cloud storage operations must not regress on 64-bit or newer Android devices.
- **NFR-05 (Binary Verification):** The resulting 32-bit ARM native binary must be statically verified to confirm it does not execute the disallowed `futex_time64` (syscall 422) probe on Android.

## Edge Cases & Error States
- **Android 8.0 / 8.1 / 9 / 10 on 32-bit ARM (`armeabi-v7a`):** Devices running vendor kernels with strict Zygote seccomp whitelists that kill the process immediately on syscall 422 (`SIGSYS`) instead of returning `ENOSYS`.
- **64-bit hardware running a 32-bit Android OS:** TV boxes (such as MiBox 3 and many Amlogic/Rockchip Android TV boxes) that have 64-bit CPUs but run a 32-bit `armeabi-v7a` userspace.
- **32-bit x86 emulators / devices on Android 8–10:** Must also not trigger disallowed `time64` syscalls under seccomp.
- **Background worker initialization on launch:** Any background task invoked immediately after app launch (including on coroutine dispatcher threads) must not crash the process when native initialization occurs.
- **No SMB or cloud profiles configured:** Fresh installs (as reported in Issue #68) must launch cleanly without crashing even if the user has not configured any network or cloud shares.

## Out of Scope
- Adding new cloud storage providers or changing existing SMB/cloud user-facing UI or protocols.
- Supporting Android versions below `minSdk` 26 (Android 8.0).
- Modifying Android OS seccomp policies or requiring root/privileged workarounds.

## Success Criteria
- [ ] Static binary inspection confirms the 32-bit ARM native library no longer invokes the disallowed `futex_time64` (syscall 422) probe on Android startup.
- [ ] All four ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) are packaged and 64-bit ARM passes 16 KB page-size alignment verification.
- [ ] Both cloud storage backends and native SMB functionality remain present and operational.
- [ ] App launches cleanly without `SIGSYS` (`SYS_SECCOMP`) crash on a 32-bit ARM Android 8–10 (API 26–29) device or emulator.
- [ ] Release builds succeed across flavours with no regressions.
