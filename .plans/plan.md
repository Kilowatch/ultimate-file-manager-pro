# Implementation Plan: Fix 32-bit ARM Seccomp Crash (SIGSYS / Syscall 422) on Android 8–10 (Issue #68)

## Goals
Resolve [GitHub Issue #68](https://github.com/Kilowatch/ultimate-file-manager-pro/issues/68) and satisfy all success criteria in `.plans/spec.md` and `.plans/clarifications.md`:
1. Eliminate the `Fatal signal 31 (SIGSYS), code 1 (SYS_SECCOMP)` crash caused by disallowed 32-bit ARM syscall `422` (`futex_time64`) on Android 8.0–10 (API 26–29) devices (e.g., MiBox 3 International on Android 9).
2. Rebuild the unified `app/libs/rclone.aar` (binding all 4 Go packages: `gomobile`, `smbclient`, `webdavclient`, `gohttp`) with **Go 1.26.11** (which includes the upstream `golang/go#77621` / `#78936` fix backported in Go 1.26.3 to skip `futex_time64` probing on `android/arm`).
3. Preserve all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) and mandatory 16 KB ELF page-size alignment (`Align = 0x4000`) on `arm64-v8a`.
4. Guard `SmbSessionPool.closeAll()` so cold-startup network callbacks and `TRIM_MEMORY_COMPLETE` do not eagerly load `libgojni.so` when no SMB sessions have been opened.
5. Verify statically via `llvm-objdump` / `llvm-readelf` and via Gradle build + unit tests + device smoke testing.

## Architecture Overview

### Root Cause
- The current `app/libs/rclone.aar` (last built 2026-09-26) was compiled in WSL using **Go 1.26.0** (`/usr/bin/go -> ../lib/go-1.26/bin/go`).
- Go 1.26.0 introduced a startup `futex_time64` (ARM syscall `422` / `0x1a6`) probe on 32-bit ARM Linux. On Android 8–10 (API 26–29), Zygote's seccomp filter does not whitelist syscall `422` and terminates the process with `SIGSYS` instead of returning `ENOSYS`.
- Disassembly of `jni/armeabi-v7a/libgojni.so` at the exact crash PC from Issue #68 (`0x0094a0c8`) confirms:
  ```arm
  94a0c0: e30071a6   movw r7, #0x1a6   ; SYS_futex_time64 (422)
  94a0c4: ef000000   svc  #0x0
  94a0c8: e58d001c   str  r0, [sp, #0x1c]
  ```
- Upstream Go fixed this in `golang/go#77621` / `#78936` (backported to `go1.26.3`). The latest stable Go 1.26.x release is **`go1.26.11`**.

### Fix Strategy
1. **WSL Go Toolchain Upgrade (`go1.26.0` → `go1.26.11`):**
   - Download and install official `go1.26.11.linux-amd64.tar.gz` into `/usr/local/go` inside WSL Ubuntu.
   - `build_rclone_aar.py` line 79 already prioritizes `/usr/local/go/bin` ahead of `/usr/bin` in `PATH`, so all `go` and `gomobile` invocations automatically use `go1.26.11`.
   - Rebuild `gomobile` and `gobind` with `go1.26.11` and re-run `python build_rclone_aar.py` to regenerate `app/libs/rclone.aar` with all 4 packages (`gomobile`, `smbclient`, `webdavclient`, `gohttp`), all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`), and `CGO_LDFLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"`.
2. **Cold-Startup Lazy-Loading Guard (`SmbSessionPool`):**
   - Add an `AtomicBoolean` (`hasActiveSession`) and `markUsed()` to `SmbSessionPool.kt` (no `android.util.Log` calls so it stays plain-JUnit friendly).
   - Call `SmbSessionPool.markUsed()` from `SmbShareClient.kt`, `SmbDiscovery.kt`, `SmbParallelDownload.kt`, and `SmbParallelUpload.kt` before invoking `smbclient.Smbclient.*`.
   - Short-circuit `SmbSessionPool.closeAll()` when `!hasActiveSession.getAndSet(false)` so `smbclient.Smbclient.smbCloseAll()` (and thus `System.loadLibrary("gojni")`) is never invoked on cold startup or `TRIM_MEMORY_COMPLETE` if SMB was never used.

## Files to Create
### `app/src/test/java/za/kilowatch/ultimatefilemanager/network/SmbSessionPoolTest.kt` — Unit test for `SmbSessionPool` lazy-load guard
- **What:** Plain-JUnit unit test verifying that `SmbSessionPool.closeAll()` is a safe no-op when no SMB session has been marked active (never invoking JNI `Smbclient.smbCloseAll()`), and that calling `markUsed()` enables the next `closeAll()` call and resets the flag.
- **Key details:** Uses an injectable internal/visible-for-testing close action hook so tests run on the JVM without loading `libgojni.so`.

## Files to Modify
### `app/libs/rclone.aar` — Unified native Go engine (RClone + SMB + WebDAV + GoHTTP)
- **What:** Rebuilt with Go `1.26.11` via `python build_rclone_aar.py`.
- **Key details:**
  - Must bind all 4 packages: `rclone.wrapper/gomobile`, `rclone.wrapper/smbclient`, `rclone.wrapper/webdavclient`, `rclone.wrapper/gohttp`.
  - Must include all 4 ABIs: `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`.
  - `jni/arm64-v8a/libgojni.so` must have `LOAD` segment alignment `0x4000` (16 KB).
  - `jni/armeabi-v7a/libgojni.so` must report Go `1.26.11` and must NOT execute `movw r7, #0x1a6` (`futex_time64`) during Android runtime init.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/SmbSessionPool.kt` — Lazy-load guard on `closeAll()`
- **What:** Track whether any native SMB session has been opened before calling `smbclient.Smbclient.smbCloseAll()`.
- **Key details:**
  - Add `private val hasActiveSession = AtomicBoolean(false)`
  - Add `internal var closeAction: () -> Unit = { smbclient.Smbclient.smbCloseAll() }` (testable seam)
  - Add `fun markUsed() { hasActiveSession.set(true) }`
  - In `closeAll()`: `if (!hasActiveSession.getAndSet(false)) return; runCatching { closeAction() }`

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/SmbShareClient.kt` — Mark SMB pool active
- **What:** Call `SmbSessionPool.markUsed()` before native `smbclient.Smbclient.*` calls (`listFiles`, `openInputStream`, `stat`, `readRange`, `openOutputStream`, `mkdir`, `remove`, `removeAll`, `rename`, `testConnection`).
- **Key details:** Ensures `SmbSessionPool.closeAll()` always tears down active Go SMB connections on network change or `TRIM_MEMORY_COMPLETE`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/SmbDiscovery.kt` — Mark SMB pool active
- **What:** Call `SmbSessionPool.markUsed()` before `smbclient.Smbclient.smbListShares(...)` (around line 144).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/SmbParallelDownload.kt` — Mark SMB pool active
- **What:** Call `SmbSessionPool.markUsed()` before opening parallel SMB handles in `downloadFileParallel`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/SmbParallelUpload.kt` — Mark SMB pool active
- **What:** Call `SmbSessionPool.markUsed()` before `Smbclient.smbOpenFile(...)` in `uploadFileInParallel`.

### `CHANGELOG.md` — Document bug fix (during `/implement`, no version bump)
- **What:** Add an entry under `## [2.2.9]` → `### Fixed` describing the Issue #68 32-bit ARM Android 8–10 `SIGSYS` (`SYS_SECCOMP` syscall 422 / `futex_time64`) crash fix and `SmbSessionPool` cold-startup lazy-load guard.

## Data Model
No database, SharedPreferences, or schema changes.

## Dependencies
- **Go 1.26.11 (WSL host build toolchain only):** Upgrades WSL Go from `1.26.0` to `1.26.11` in `/usr/local/go`. No new Android or third-party app dependencies; no `licenses.json` or privacy policy changes required.

## Test Plan
1. **Static Binary Verification (NFR-05, FR-01):**
   - Inspect `jni/armeabi-v7a/libgojni.so` inside `app/libs/rclone.aar`:
     - Verify Go toolchain version string is `go1.26.11` (no `go1.26.0`).
     - Disassemble with NDK `llvm-objdump -d` and verify `runtime.futex_time64` / `movw r7, #0x1a6` is NOT called on the `android/arm` startup/futex path (or is absent from `libgojni.so`).
   - Verify all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) exist in `app/libs/rclone.aar`.
   - Verify `jni/arm64-v8a/libgojni.so` `LOAD` segments have `Align = 0x4000` via `llvm-readelf -l` (NFR-02).
   - Verify all 4 bound Java packages (`gomobile`, `smbclient`, `webdavclient`, `gohttp`) exist in `classes.jar` inside `app/libs/rclone.aar` (FR-04).
2. **Unit Tests:**
   - Run `./gradlew testMobileFossDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.network.SmbSessionPoolTest"` to confirm `SmbSessionPool` guard behavior.
3. **Build Verification (FR-05):**
   - Run `./gradlew assembleTvFossRelease assembleMobileGoogleDebug` (or target release/debug variants) to verify clean compilation and packaging across flavours.
4. **Runtime Smoke Testing (per Q3):**
   - Install and launch on connected device(s); verify clean startup, SMB share browsing, WebDAV/HTTP requests (`UfmHttpClient`), and RClone cloud storage listing.

## Risks & Mitigations
- **Risk:** Missing one of the 4 Go packages (`gomobile`, `smbclient`, `webdavclient`, `gohttp`) when rebuilding `rclone.aar`.
  → **Mitigation:** Use the existing `python build_rclone_aar.py` script (which binds all 4 packages) and explicitly verify `classes.jar` inside `rclone.aar` contains all 4 package namespaces.
- **Risk:** WSL `build_rclone_aar.py` picking up `/usr/bin/go` (`1.26.0`) instead of `/usr/local/go/bin/go` (`1.26.11`), or stale `gomobile`/`gobind` built with `1.26.0`.
  → **Mitigation:** Verify `which go && go version` inside the exact `PATH` used by `build_rclone_aar.py`, and force-reinstall `gomobile` and `gobind` under `go1.26.11` before running `gomobile bind`.
- **Risk:** Missing a `markUsed()` call site in an SMB helper, causing `closeAll()` to skip closing an open session.
  → **Mitigation:** Audit every `smbclient.Smbclient.*` reference in the codebase (only 4 files: `SmbShareClient`, `SmbDiscovery`, `SmbParallelDownload`, `SmbParallelUpload`) and add `SmbSessionPool.markUsed()` to all entry points.
- **Risk:** `go get @latest` in `build_rclone_aar.py` pulling unexpected breaking changes in `go-smb2` or `gowebdav`.
  → **Mitigation:** Check `go.mod` diff after `go mod tidy` and verify clean compilation + SMB/WebDAV smoke tests.
