# Code Review: FTPS / FTPES Support & FTP Listing Compatibility

## Summary
Overall architecture is clean and well-scoped: zero new third-party dependencies, unified `FtpTlsHelper` factory shared by `FtpShareClient` and `FtpSessionPool`, proper `UFMStandard` glass dialogs on Mobile and TV, and zero Activity casts in Fragments. However, parallel deep review caught **2 Critical** issues (missing TLS hostname verification on system-CA-trusted certs and silent `0L` EOF in `openRandomAccessFile`), **6 Major** issues (infinite cert-trust loop on host/port change, missing `isAdded` guards in `NetworkBrowserFragment`, TV focus contrast on `rowFtpAllowInsecureTls`, unchecked `SyncWorker`/`AdvancedSyncWorker` callers of `testConnection`, stream/connection leak risks, and Conscrypt reflection hygiene), plus several Minor findings and Suggestions. Per user pre-approval, **all findings including suggestions are being fixed before T016**.

## Findings

### 🔴 Critical
- **[FtpTlsHelper.kt:171-172, 223-227, 272-279]** Missing TLS hostname verification on CA-trusted certificates — `FTPSClient` defaults to `hostnameVerifier = null`, so a valid CA cert for any domain would be accepted — *Fix: Enable `endpointIdentificationAlgorithm = "HTTPS"` on control/data `SSLSocket` when using system CA validation (skipped only for pinned TOFU match or `allowInsecureTls`).*
- **[FtpShareClient.kt:258-282]** `openRandomAccessFile` silently turns `getFileSize() == null` into `0L` (instant EOF `-1`) and returns `-1` when `retrieveFileStream` is `null` — *Fix: Throw a clear `IOException` instead of silently returning `-1` / `0L`.*

### 🟠 Major
- **[NetworkShareEditActivity.kt:1741-1743, 1857-1865]** Infinite cert-trust loop & premature `repo.save()` when changing host/port on an existing FTPS share — *Fix: Prefer `testedHostKeyFingerprint` when set for current form values; do not call `repo.save()` on `existingShare` before user taps Save.*
- **[NetworkBrowserFragment.kt:1242-1267]** Missing `isAdded` guards inside `onTrust` and `onCancel` callbacks of `FtpCertDialogHelper` — *Fix: Guard both callbacks with `if (!isAdded) return`.*
- **[activity_network_share_edit_tv.xml:1099-1143]** TV focus contrast bug on `rowFtpAllowInsecureTls` — static `tv_text_primary`/`tv_text_secondary` become unreadable on yellow focus fill — *Fix: Use `@color/tv_button_text_selector` with `android:duplicateParentState="true"`.*
- **[FtpShareClient.kt:409-415 / SyncWorker.kt:83 / AdvancedSyncWorker.kt:252]** `testConnection()` rethrows `FtpCertUntrustedException`/`FtpTlsRequiredException`, which `SyncWorker` and `AdvancedSyncWorker` do not handle — *Fix: Keep `testConnection()` non-throwing (returning a clear error string) for workers, and add `testConnectionStrict()` for `NetworkShareEditActivity`.*
- **[FtpShareClient.kt:117-162, 181-183, 238, 341-362]** Stream/connection leak risks (`uploadStream` missing `try/finally`, `openInputStream`/`openOutputStream` not invalidating `pooled` on pre-stream errors, `downloadFileParallel` opening `raf` outside `try/finally`). — *Fix: Wrap all resource acquisition cleanly in `try/catch/finally`.*
- **[FtpTlsHelper.kt:333-382]** Conscrypt TLS session-reuse reflection runs uncached on every data socket and calls blocking `socket.inetAddress?.hostName` — *Fix: Cache `Field`/`Constructor` lookups lazily once, use `controlSession.peerHost ?: host`, and call `super._prepareDataSocket_(socket)`.*

### 🟡 Minor
- **[NetworkShareEditActivity.kt:715, 651-700]** `etPort.hint` is not reset to `null` when switching away from FTP.
- **[NetworkShareEditActivity.kt:586-620]** `clearShareFields()` does not reset FTP TLS chips, `cbFtpAllowInsecureTls`, `lastFtpTlsMode`, or `testedHostKeyFingerprint`.
- **[NetworkShareEditActivity.kt:1856, 1742]** & **[FtpShareClient.kt:288]** Non-null assertions (`!!`) — replace with safe local `val`.
- **[NetworkBrowserActivity.kt:3853-3870]** Add `isFinishing || isDestroyed` guards in `onTrust`/`onCancel`.
- **[activity_network_share_edit.xml:1069-1073]** Unlabeled mobile `cbFtpAllowInsecureTls` — add `contentDescription`.
- **[activity_network_share_edit.xml:997-1053 & _tv.xml:1034-1096]** Add `maxLines="1"` and `ellipsize="end"` on the 3 FTP encryption chips.
- **[dialog_ftp_cert.xml:181]** Use `?attr/colorPrimary` instead of `@color/tv_accent`.
- **[FtpCertDialogHelper.kt:66-97]** Guard `dialog.show()` against finishing/destroyed `Activity` context.
- **[FtpShareClient.kt:68-83]** Reset `ftp.listHiddenFiles = false` in a `finally` block; use `rd < 0` in `openRandomAccessFile`.
- **[FtpTlsHelper.kt:176-177, 216-219, 250-251]** Replace deprecated `setDataTimeout(Int)` with `Duration.ofMillis(...)`, remove duplicate `if (e is SSLException)` branch, remove deprecated `subjectDN`/`issuerDN` fallback.
- **[FtpSessionPool.kt:3, 20, 31, 134, 137, 151-163]** Remove unused `Log`/`TAG`, update KDoc, use SHA-256 hex (or password string) + `Locale.ROOT`, prune empty queues in `evictIdle()`.
- **[NetworkShareRepository.kt:122 & SettingsBackupManager.kt:910]** Reuse `FtpTlsMode.fromString(...).name` (avoids Turkish-locale `.uppercase()` hazard).

### 🔵 Suggestions
- **[NetworkShare.kt:36]** Add computed `val resolvedFtpTlsMode: FtpTlsMode`.
- **[FtpTlsHelper.kt:198-205]** Use `FTPReply.isPositiveCompletion(code)` for `execPBSZ`/`execPROT`.
- **[dialog_ftp_cert.xml:177-184]** Add `android:textIsSelectable="true"` on fingerprint `TextView`s for copyability.
- **[FtpCertDialogHelper.kt:47-51, 100-101]** Explicitly hide `lblExpected`/`txtExpected` when blank; defensively strip colons/`SHA256:` prefix in `formatFingerprint()`.
- **[NetworkShareEditActivity.kt:412-432]** Explicitly set `layoutFtpOptions?.visibility = View.GONE` on non-FTP initial load.

## Verdict
**Needs fixes (pre-approved by user) — applying all Critical, Major, Minor, and Suggestion fixes now before T016.**
