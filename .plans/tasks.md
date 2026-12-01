# Task List: Fix 32-bit ARM Seccomp Crash (SIGSYS / Syscall 422) on Android 8–10 (Issue #68)

## Setup
- [x] [T001] [P] Upgrade Go in WSL Ubuntu to `go1.26.11` (`/usr/local/go`) — blocking prerequisite for rebuilding `rclone.aar` with the upstream `golang/go#77621` / `#78936` fix. Verify `PATH=/usr/local/go/bin:$PATH go version` reports `go1.26.11`.

## Foundation
- [x] [T002] [P] Rebuild unified `app/libs/rclone.aar` via `python build_rclone_aar.py` using `go1.26.11` — binds all 4 packages (`gomobile`, `smbclient`, `webdavclient`, `gohttp`) across all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) with 16 KB ELF page alignment (`CGO_LDFLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"`).
- [x] [T003] [P] Statically verify rebuilt `app/libs/rclone.aar`:
  - Confirm all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) and all 4 bound Java packages (`gomobile`, `smbclient`, `webdavclient`, `gohttp`) are present.
  - Confirm `jni/armeabi-v7a/libgojni.so` reports `go1.26.11` and `llvm-objdump -d` confirms syscall `422` (`0x1a6` / `futex_time64`) is no longer invoked on Android startup.
  - Confirm `llvm-readelf -l` on `jni/arm64-v8a/libgojni.so` shows `Align = 0x4000` (16 KB) on all `LOAD` segments.

## Feature Implementation
- [x] [T004] Add lazy-load `AtomicBoolean` guard (`hasActiveSession`), `markUsed()`, and testable `closeAction` hook to `app/src/main/java/za/kilowatch/ultimatefilemanager/network/SmbSessionPool.kt` so `closeAll()` is a no-op when no SMB session has been opened.
- [x] [T005] Call `SmbSessionPool.markUsed()` before native `smbclient.Smbclient.*` invocations in `app/src/main/java/za/kilowatch/ultimatefilemanager/network/SmbShareClient.kt`.
- [x] [T006] Call `SmbSessionPool.markUsed()` before `smbclient.Smbclient.smbListShares(...)` in `app/src/main/java/za/kilowatch/ultimatefilemanager/network/SmbDiscovery.kt`.
- [x] [T007] Call `SmbSessionPool.markUsed()` before opening parallel SMB file handles in `app/src/main/java/za/kilowatch/ultimatefilemanager/network/SmbParallelDownload.kt`.
- [x] [T008] Call `SmbSessionPool.markUsed()` before `Smbclient.smbOpenFile(...)` in `app/src/main/java/za/kilowatch/ultimatefilemanager/network/SmbParallelUpload.kt`.

## Polish & Testing
- [x] [T009] Create plain-JUnit test `app/src/test/java/za/kilowatch/ultimatefilemanager/network/SmbSessionPoolTest.kt` verifying `closeAll()` skips native teardown before `markUsed()`, invokes it once after `markUsed()`, and resets cleanly; verify the test fails if the guard is bypassed (red-to-green check) and passes with the guard in place.
- [x] [T010] Run Gradle unit tests (`testMobileFossDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.network.SmbSessionPoolTest"`) and compile verification builds (`assembleTvFossRelease assembleMobileGoogleDebug`) to confirm zero regressions across flavours.
- [x] [T011] Update `CHANGELOG.md` under the current `## [2.2.9]` → `### Fixed` section (no version bump) documenting the Issue #68 32-bit ARM Android 8–10 `SIGSYS` / syscall 422 fix and `SmbSessionPool` cold-startup lazy-load guard.
