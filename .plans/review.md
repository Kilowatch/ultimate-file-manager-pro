# Code Review: Resilient Missing-File Handling Across Background Local-File Read Workflows

## Summary
Audited all 39 modified Kotlin/XML files and 3 newly created files (`LocalFileErrorClassifier.kt`, `LocalFileErrorClassifierTest.kt`, `MissingFileResilienceTest.kt`) against `.plans/spec.md`, `.plans/plan.md`, `.plans/clarifications.md`, Kotlin/coroutine best practices, and the `/securitycheck` checklist.

## Findings & Resolutions

### Critical
- None.

### Major
- **M1 (`FileServer.kt` — `handleDownloadFolderStart` empty ZIP entry on vanished local file):** `zos.putNextEntry(ZipEntry(entryPath))` was invoked prior to `LocalFileErrorClassifier.openLocalInputStreamOrNull`, which would leave a 0-byte entry in the generated ZIP if a local file vanished.
  - **Resolved:** Moved `zos.putNextEntry`/`zos.closeEntry` inside the `localStream.use { ... }` block and incremented `job.skippedCount` when skipped.

### Minor
- **m1 (`NetworkBrowserActivity.kt` — unused local variable `skippedUploadCount`):** `skippedUploadCount` was declared inside the inner archive loop without being read.
  - **Resolved:** Removed the unused local counter to eliminate compiler warning.
- **m2 (`FileServer.kt` — `ZipJob.skippedCount` field):** Added `@Volatile var skippedCount: Int = 0` to `ZipJob` and incremented it in both folder and batch ZIP skip paths, and removed a pre-existing duplicate `ShareType.WEBDAV` branch in `handleDownloadFolderStart`.

### Security Check (`/securitycheck`)
- **Secrets / Credentials:** Pass (no hardcoded secrets, tokens, or credentials added).
- **Cryptography & Vault Integrity:** Pass (`VaultCrypto.encryptFile` now opens input before creating output/writing IV and deletes partial output on error; Vault batch loops only delete originals after successful encryption and always persist `metadata.json` for succeeded files).
- **Path / URI / Network Safety:** Pass (all single-file existence checks execute on `Dispatchers.IO`, no new exported components, no new WebView/Intent surfaces, no blanket R8 keep rules).
- **Cancellation Safety:** Pass (`LocalFileErrorClassifier.rethrowIfCancellation` ensures cooperative coroutine cancellation is never swallowed).
- **Git Hygiene:** Noted pre-existing unrelated dirty entries (`.plans/reddit-post.md`, `app/src/main/cpp/libnfs`) to exclude from the final commit.

## Verdict
**APPROVED** — All findings resolved; ready for `## Polish & Testing` (unit tests, single-variant builds, `CHANGELOG.md`, and git commit).
