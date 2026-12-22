# Implementation Plan: FTPS / FTPES Support & FTP Listing Compatibility

## Goals
Satisfy every requirement and success criterion in [spec.md](file:///F:/Share/UFM/.plans/spec.md):
- Support **Plain FTP** (default port `21`), **Explicit FTP over TLS / FTPES** (default port `21`), and **Implicit FTP over TLS / FTPS** (default port `990`) using the already-bundled `commons-net:commons-net:3.11.1` (`FTPSClient`).
- Implement safe **TOFU + certificate pinning** for self-signed certificates (SHA-256 fingerprint prompt with change detection, Trust & Remember, and revoke/reset) plus an optional per-connection toggle to allow self-signed certificates (`allowInsecureTls`, off by default).
- Provide **clear, actionable error messages** for `534 Policy requires SSL` and TLS/data-channel errors without exposing credentials.
- Fix the **FileZilla mixed-mode empty-folder bug** (`Explicit FTP over TLS and insecure plain FTP`) by preferring `MLSD` / checking `FTPReply` codes, falling back cleanly from `LIST -a` to `LIST`, enabling `PBSZ 0` / `PROT P`, handling **TLS session reuse** on the data socket for FileZilla Server, and running a real data-channel check during `testConnection()`.
- Support all platforms (**Mobile + Android TV**), all store flavours (**Google, Amazon, FOSS**), all browser modes (**Standalone, Tabbed, Twin Window**), and **media streaming/playback** (including large AV files via `NetworkHttpProxyServer`, `UFMPlayerActivity`, and `UFMPlaybackService`).
- Maintain full **Android TV 3-state D-pad focus & readability compliance** (Focused, Selected/Checked, Unfocused, respecting Colorblind Palette).

## Architecture Overview
- **Zero new dependencies:** Reuse `org.apache.commons.net.ftp.FTPSClient` from the existing `commons-net:commons-net:3.11.1` dependency. No new R8 keep rules needed; 100% FOSS/F-Droid compatible.
- **Reuse existing `NetworkShare` fields:**
  - Add only one field: `ftpTlsMode: String = "PLAIN"` (`"PLAIN"`, `"EXPLICIT"`, `"IMPLICIT"`).
  - Reuse existing `allowInsecureTls: Boolean = false` (`NetworkShare.kt:35`).
  - Reuse existing `VaultCrypto`-encrypted `hostKeyFingerprint: String? = null` (`NetworkShare.kt:30`) to store the pinned SHA-256 X.509 certificate fingerprint for FTPS/FTPES (it was previously only used for SSH).
- **Single unified FTP/FTPS client factory:** Extract connection, TLS context, TLS session reuse, `PBSZ 0`/`PROT P`, and error classification into a new `FtpTlsHelper.kt` called by both `FtpShareClient.kt` and `FtpSessionPool.kt` (eliminating the current duplication between `FtpShareClient.buildClient` and `FtpSessionPool.createClientOnIo`).
- **FileZilla TLS session reuse:** Subclass `FTPSClient` as `UfmFtpsClient` and override `_prepareDataSocket_(socket: Socket)` to resume the control channel's TLS `SSLSession` on the data socket (required by FileZilla Server, which otherwise rejects data connections with `425 Unable to build data connection: TLS session of data connection not resumed`).
- **Shared Certificate Warning Dialog Helper:** Extract a small `FtpCertDialogHelper.kt` reusing the existing `dialog_webdav_cert{,_tv}.xml` visual standard so `NetworkShareEditActivity`, `NetworkBrowserActivity`, and `NetworkBrowserFragment` (in Standalone, Tabbed, and Twin Window) share the exact same Mobile & TV certificate trust/mismatch prompt with zero Activity casts in Fragments.
- **Pure-Kotlin error/mode logic:** Keep `FtpTlsMode`, `FtpCertInfo`, and reply-code classification free of `android.util.Log` so plain-JUnit unit tests can verify them directly.

```mermaid
flowchart TD
    UI["NetworkShareEditActivity / NetworkBrowserActivity / NetworkBrowserFragment"]
    Dialog["FtpCertDialogHelper (Mobile & TV glass dialog)"]
    Client["FtpShareClient (listFiles, streams, openRandomAccessFile, testConnection)"]
    Pool["FtpSessionPool (PoolKey includes ftpTlsMode, allowInsecureTls, passwordHash, hostKeyFingerprint)"]
    Helper["FtpTlsHelper (UfmFtpsClient + TLS Session Reuse + TOFU TrustManager + Reply Classifier)"]
    Repo["NetworkShareRepository (VaultCrypto encrypts hostKeyFingerprint)"]

    UI --> Client
    Client --> Pool
    Pool --> Helper
    Client --> Helper
    Helper -->|FtpCertUntrustedException| UI
    UI --> Dialog
    Dialog -->|Trust & Remember| Repo
    Dialog -->|Retry| UI
```

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/FtpTlsHelper.kt` — Unified FTPS/FTPES factory, TrustManager, and error classifier
- **What:** Encapsulates all FTPS/FTPES protocol logic in one cohesive file (no `android.util.Log` in pure classification/data types).
- **Key details:**
  - `enum class FtpTlsMode { PLAIN, EXPLICIT, IMPLICIT }` with `fromString(raw: String?): FtpTlsMode` (defaults to `PLAIN`).
  - `data class FtpCertInfo(val subject: String, val issuer: String, val validFrom: String, val validTo: String, val sha256Fingerprint: String, val isMismatch: Boolean = false, val expectedFingerprint: String? = null)`.
  - `class FtpCertUntrustedException(val certInfo: FtpCertInfo, cause: Throwable? = null) : IOException(...)`.
  - `class FtpTlsRequiredException(val replyCode: Int, val replyText: String) : IOException(...)`.
  - `fun sanitizeReply(reply: String?): String` — strips control chars and never includes credentials.
  - `fun classifyFtpError(replyCode: Int, replyString: String?, cause: Throwable? = null): IOException` — detects `534` (Policy requires SSL), `522` (data connection requires TLS/PROT), and `530`/`500` TLS-required messages → returns `FtpTlsRequiredException`; otherwise returns descriptive `IOException`.
  - `private class FtpTrustManager(private val share: NetworkShare) : X509TrustManager`:
    - First delegates to the platform default `X509TrustManager`.
    - If system validation fails:
      - If `share.allowInsecureTls`: accepts chain.
      - Otherwise computes SHA-256 lowercase hex fingerprint of leaf cert (same format as `LanHttpsClient.getCertFingerprint()`).
      - If `share.hostKeyFingerprint != null`: constant-time compares via `MessageDigest.isEqual`; accepts on match, throws `FtpCertUntrustedException(..., isMismatch = true, expectedFingerprint = share.hostKeyFingerprint)` on mismatch.
      - If `share.hostKeyFingerprint == null`: throws `FtpCertUntrustedException(..., isMismatch = false)`.
  - `private class UfmFtpsClient(isImplicit: Boolean, sslContext: SSLContext) : FTPSClient(isImplicit, sslContext)`:
    - Overrides `_prepareDataSocket_(socket: Socket)` to reuse/resume the control channel's `SSLSession` in `sslSessionContext` when `socket is SSLSocket` (reflection supporting Conscrypt/OpenSSL `ClientSessionContext`, falling back safely if unavailable).
  - `fun createAndConnect(share: NetworkShare, connectTimeoutMs: Int, dataTimeoutMs: Int): FTPClient`:
    - Creates `FTPClient` (`PLAIN`) or `UfmFtpsClient` (`EXPLICIT` / `IMPLICIT`) with `TLSv1.2`/`TLSv1.3` enabled.
    - Sets timeouts, `bufferSize = 1024 * 1024`, `controlKeepAliveTimeout = Duration.ofSeconds(30)`.
    - Connects to `share.host` / `share.effectivePort`.
    - Logs in (`anonymous` / `UFM@android` if username blank, else `username` / `password`); on login failure calls `classifyFtpError(replyCode, replyString)`.
    - For `EXPLICIT` / `IMPLICIT`: calls `execPBSZ(0)` and `execPROT("P")`; throws classified error if rejected.
    - Calls `enterLocalPassiveMode()` and `setFileType(FTP.BINARY_FILE_TYPE)`.
    - Unwraps `FtpCertUntrustedException` / `FtpTlsRequiredException` directly instead of masking them inside generic `FtpConnectionException`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/FtpCertDialogHelper.kt` — Shared Mobile & TV certificate warning / mismatch dialog
- **What:** Displays a `UFM_Dialog` glass dialog (matching `dialog_webdav_cert{,_tv}.xml`) for both first-time untrusted self-signed certificates (TOFU) and changed certificate fingerprints (mismatch warning).
- **Key details:**
  - `fun show(context: Context, certInfo: FtpCertInfo, onTrust: (fingerprint: String) -> Unit, onCancel: () -> Unit)`
  - Selects `R.layout.dialog_ftp_cert_tv` via `DeviceUtils.isTvDevice(context)` else `R.layout.dialog_ftp_cert`.
  - Sets `dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))`, embedded buttons only.
  - When `certInfo.isMismatch == true`, shows a high-contrast danger warning banner plus previous vs new SHA-256 fingerprint.
  - Safe for both Activity and Fragment callers (no Activity casts).

### `app/src/main/res/layout/dialog_ftp_cert.xml` — Mobile glass certificate warning dialog
- **What:** Modeled directly after `dialog_webdav_cert.xml` (`@drawable/bg_dialog_glass`, `@drawable/bg_btn_icon_danger` + `ic_shield_alert`, scrollable `@drawable/bg_glass_card` details box with fading vertical scrollbar + `fillViewport="true"`, stacked `btnTrust` primary + `btnCancel` secondary).
- **Key details:** Adds optional `txtMismatchWarning` banner (gone unless `isMismatch`) and `txtExpectedFingerprint` row (gone unless `isMismatch`).

### `app/src/main/res/layout/dialog_ftp_cert_tv.xml` — Android TV glass certificate warning dialog
- **What:** Modeled directly after `dialog_webdav_cert_tv.xml` (600dp width, `@drawable/bg_dialog_glass`, `@drawable/bg_tv_glass_card` details box, fading vertical scrollbar + `fillViewport="true"`).
- **Key details:** Strict 3-state TV button compliance: `btnCancel` uses `@drawable/selector_tv_button`, `btnTrust` uses `@drawable/selector_tv_button_yellow`, both with `app:backgroundTint="@null"` and `@color/tv_button_text_selector`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/network/FtpTlsHelperTest.kt` — Plain-JUnit unit tests
- **What:** Verifies `FtpTlsMode.fromString`, `NetworkShare.effectivePort` for `PLAIN`/`EXPLICIT`/`IMPLICIT`, `classifyFtpError` (`534`, `522`, `530`, normal errors), `sanitizeReply`, and `FtpSessionPool.PoolKey` isolation across TLS modes and trust flags.

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkShare.kt` — Add `ftpTlsMode` & update `effectivePort`
- **What:** Add `val ftpTlsMode: String = "PLAIN"` after `allowInsecureTls` (`line 35`).
- **Key details:** Update `effectivePort` (`line 40`):
  ```kotlin
  type == ShareType.FTP -> if (ftpTlsMode.equals("IMPLICIT", ignoreCase = true)) 990 else 21
  ```
  Existing `allowInsecureTls` (`line 35`) and `hostKeyFingerprint` (`line 30`) are reused as-is.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkShareRepository.kt` — Persist `ftpTlsMode`
- **What:**
  - In load (`line 121` area): `ftpTlsMode = o.optString("ftpTlsMode", "PLAIN").uppercase().takeIf { it in setOf("PLAIN", "EXPLICIT", "IMPLICIT") } ?: "PLAIN"`.
  - In persist (`line 169` area): `o.put("ftpTlsMode", share.ftpTlsMode)`.
  - `hostKeyFingerprint` is already encrypted/decrypted via `VaultCrypto` (`lines 116, 164`). `allowInsecureTls` is already persisted (`lines 121, 169`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` — Include FTP TLS settings in backup/restore
- **What:**
  - In export (`lines 426-452`): add `obj.put("ftpTlsMode", share.ftpTlsMode)` and `obj.put("allowInsecureTls", share.allowInsecureTls)`. Keep `hostKeyFingerprint` stripped to `""` (forces re-TOFU on restored device).
  - In restore (`lines 884-910`): restore `ftpTlsMode = obj.optString("ftpTlsMode", "PLAIN")` and `allowInsecureTls = obj.optBoolean("allowInsecureTls", false)`.
  - Backward-compatible: no backup version bump needed.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/FtpSessionPool.kt` — Key on TLS mode/trust settings & use `FtpTlsHelper`
- **What:**
  - Update `PoolKey` (`lines 39-43`) to include `passwordHash: Int`, `ftpTlsMode: String`, `allowInsecureTls: Boolean`, `hostKeyFingerprint: String?` so plain/FTPES/FTPS sessions or differently-trusted profiles are never mixed.
  - Replace duplicated `FTPClient()` setup in `createClientOnIo` (`lines 159-183`) with `FtpTlsHelper.createAndConnect(share, CONNECT_TIMEOUT_MS, DATA_TIMEOUT_MS)`.
  - Do not wrap `FtpCertUntrustedException` or `FtpTlsRequiredException` inside `FtpConnectionException`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/FtpShareClient.kt` — Fix listing compatibility, unify factory, and enhance `testConnection`
- **What:**
  - Replace `buildClient` / `connectAndLogin` (`lines 391-439`) with `FtpTlsHelper.createAndConnect(share, CONNECT_TIMEOUT_MS, DATA_TIMEOUT_MS)`.
  - **Fix `listFiles(share, remotePath)` (`lines 31-45`):**
    1. Prefer `ftp.mlistDir(path)` when the server advertises `MLSD` support via `hasFeature("MLSD")`.
    2. Fall back to `ftp.listFiles(path)` with `setListHiddenFiles(false)` first (or if `setListHiddenFiles(true)` returns null/negative/empty on servers that reject `-a` like FileZilla/IIS).
    3. Explicitly check `rawFiles == null` and `FTPReply.isPositiveCompletion(ftp.replyCode)` — if negative/null, throw `FtpTlsHelper.classifyFtpError(ftp.replyCode, ftp.replyString)` instead of returning `emptyList()`.
  - **Update `getFileSize` (`lines 48-66`):** Preserve `FtpCertUntrustedException` / `FtpTlsRequiredException` instead of swallowing them in `runCatching`.
  - **Update `testConnection` (`lines 353-357`):** After connecting/logging in (and `PBSZ 0`/`PROT P` for TLS), run a passive data-channel directory listing on `share.remotePath.ifBlank { "/" }` so Test Connection catches data-channel TLS, `PROT`, or `LIST` failures immediately.
  - **Streaming / `openRandomAccessFile` (`lines 209-284`):** Because it calls `buildClient(share)` → `FtpTlsHelper.createAndConnect`, seeking and streaming large AV files automatically use FTPS/FTPES with TLS session reuse. Also ensure `getFileSize` failure throws a clear error rather than silently returning `0L` (which caused instant `-1` EOF).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkShareEditActivity.kt` — Encryption chips, self-signed toggle, fingerprint row, TOFU dialog, and TLS error mapping
- **What:**
  - Bind new views in `bindViews()`: `layoutFtpOptions`, `chipFtpPlain`, `chipFtpExplicit`, `chipFtpImplicit`, `rowFtpAllowInsecureTls`, `cbFtpAllowInsecureTls`.
  - In `setupTypeToggle()` (`lines 395-448`) and `restoreNormalVisibility()` (`lines 606-642`): show `layoutFtpOptions` when `chipFtp` is checked; hide for other protocols.
  - Reuse `txtHostKeyFingerprint` for FTP when `ftpTlsMode != "PLAIN"` and a certificate fingerprint is stored (displaying verified SHA-256 fingerprint; tapping clears/revokes `testedHostKeyFingerprint = null` to force re-TOFU).
  - Track `testedFtpTlsMode` and `testedHostKeyFingerprint` across Test Connection → Save; changing encryption mode or `cbFtpAllowInsecureTls` calls `resetConnectionTested()`.
  - Update `etPort` hint dynamically for FTP (`"21"` for Plain/FTPES, `"990"` for FTPS) without overwriting a user-entered custom port.
  - In `populateFields()` (`lines 719-735`): select the matching FTP chip and set `cbFtpAllowInsecureTls.isChecked`.
  - In `buildShareFromFields()` (`lines 1571-1620`): populate `ftpTlsMode`, `allowInsecureTls`, and `hostKeyFingerprint`.
  - In `testConnection()` (`lines 1679-1741`):
    - Catch `FtpCertUntrustedException` → open `FtpCertDialogHelper.show(...)`; on **Trust & Remember**, set `testedHostKeyFingerprint = fingerprint` (and persist immediately if editing an existing saved share), then automatically re-run `testConnection()`.
    - Catch `FtpTlsRequiredException` → show clear localized guidance (`R.string.ftp_error_tls_required`) in `txtTestResult`.
    - Also fix the harmless duplicate `ShareType.WEBDAV` branch at `line 1718`.

### `app/src/main/res/layout/activity_network_share_edit.xml` & `activity_network_share_edit_tv.xml` — FTP encryption options UI
- **What:** Add `layoutFtpOptions` container (visibility `gone` by default) directly under the protocol chip group / options area:
  - Encryption mode chip row: `chipFtpPlain`, `chipFtpExplicit`, `chipFtpImplicit` (checkable `MaterialButton`s matching the existing SMB/NFS chip rows).
  - Optional toggle row: `rowFtpAllowInsecureTls` with `cbFtpAllowInsecureTls` and concise security subtitle (`@string/ftp_allow_insecure_tls_sub`).
  - **TV layout compliance (`activity_network_share_edit_tv.xml`):**
    - All 3 encryption chips use `@drawable/selector_tv_button`, `app:backgroundTint="@null"`, `@color/tv_button_text_selector` (3-state: yellow focus + dark text, accent border + white text when checked/unfocused, frosted glass + white text when unfocused).
    - `rowFtpAllowInsecureTls` uses `@drawable/selector_tv_list_item` matching `layoutTvExposeToSaf`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` & `NetworkBrowserFragment.kt` — Certificate prompt & TLS error display in all browser modes
- **What:**
  - In `loadDirectory()` catch blocks (`NetworkBrowserActivity.kt:3845-3954`, `NetworkBrowserFragment.kt:1234-1272`):
    - On `FtpCertUntrustedException`: launch `FtpCertDialogHelper.show(...)`; on **Trust & Remember**, save updated `share.copy(hostKeyFingerprint = fp)` via `NetworkShareRepository`, update the local `share` reference, and call `loadDirectory()` to retry. (In Fragment, zero Activity casts — uses `requireContext()`.)
    - On `FtpTlsRequiredException`: show localized `R.string.ftp_error_tls_required` in `txtEmptyState` with Retry / Exit actions (never `"This folder is empty"`).
    - In `NetworkBrowserFragment.kt:1242-1247`, also recognize `FtpConnectionException` so it shows proper connection-error messaging matching `NetworkBrowserActivity`.
  - Automatically covers **Standalone**, **Tabbed**, and **Twin Window** (`isTwinWindow`) modes on both Mobile and Android TV.

### `app/src/main/res/values/strings.xml` — New translatable strings
- **What:** Add strings for:
  - Encryption labels: `ftp_encryption_label`, `ftp_mode_plain`, `ftp_mode_explicit`, `ftp_mode_implicit`.
  - Self-signed toggle: `ftp_allow_insecure_tls`, `ftp_allow_insecure_tls_sub`.
  - Certificate dialog & fingerprint: `ftp_cert_dialog_title`, `ftp_cert_dialog_msg`, `ftp_cert_dialog_mismatch_title`, `ftp_cert_dialog_mismatch_msg`, `ftp_cert_dialog_expected_fingerprint`, `ftp_cert_dialog_subject`, `ftp_cert_dialog_issuer`, `ftp_cert_dialog_valid`, `ftp_cert_dialog_fingerprint`, `ftp_cert_dialog_trust`, `ftp_cert_verified`, `ftp_cert_not_verified`, `ftp_cert_clear`.
  - Actionable errors: `ftp_error_tls_required`, `ftp_error_tls_handshake`, `ftp_error_listing_failed`, `ftp_error_cert_rejected`.
- No existing English strings are modified, so no non-English deletions are required.
- Final implementation task will run `python -u translate_strings.py verify`.

## Data Model
```kotlin
// NetworkShare.kt
val ftpTlsMode: String = "PLAIN" // "PLAIN", "EXPLICIT", "IMPLICIT"
// Reused existing fields:
val allowInsecureTls: Boolean = false
val hostKeyFingerprint: String? = null // VaultCrypto-encrypted SHA-256 hex fingerprint
```

## Dependencies
- **None added.** Uses existing `commons-net:commons-net:3.11.1` (`org.apache.commons.net.ftp.FTPSClient`).

## Test Plan
- **Automated unit tests:**
  - `.\gradlew.bat testMobileGoogleDebugUnitTest --tests "*.FtpTlsHelperTest"` — verify mode parsing, default port resolution (`21` vs `990`), error classification (`534`, `522`, `530`), reply sanitization, and `PoolKey` isolation.
- **Build checks across platforms & flavours:**
  - `.\gradlew.bat assembleMobileGoogleDebug assembleMobileFossDebug assembleMobileAmazonDebug assembleTvGoogleDebug` (or verify compilation for all variants).
- **Manual / device verification (Mobile & Android TV):**
  - **FileZilla Server — "Require explicit FTP over TLS":** Create FTPES share, Test Connection → Trust & Remember self-signed cert → browse folder `A` → verify all files appear.
  - **FileZilla Server — "Explicit FTP over TLS and insecure plain FTP":** Test both Plain FTP and FTPES → verify folder `A` shows all ~20 files (never `"This folder is empty"`).
  - **Windows IIS FTPES (self-signed):** Test Plain FTP first → verify actionable `534` error advising switch to FTPES; switch to FTPES → verify TOFU dialog → Trust & Remember → browse & play AV file.
  - **Changed certificate fingerprint:** Regenerate server cert → reconnect → verify mismatch warning requires explicit re-trust or cancel.
  - **Allow self-signed toggle:** Enable toggle → verify connection succeeds without prompt; leave off for another share → verify validation remains enforced.
  - **Implicit FTPS (port 990):** Verify port hint switches to `990`, custom port preserved when switching modes, browsing & transfers work.
  - **Container modes:** Test Standalone, Tabbed, and Twin Window (including pane-to-pane copy/move) over FTPES.
  - **Media streaming:** Stream & seek a large video/audio file over FTPES via `UFMPlayerActivity`, `UFMPlaybackService`, and external player proxy (`NetworkHttpProxyServer`).
  - **Android TV 3-state D-pad check:** Verify Focused (yellow + dark text), Selected/Checked unfocused (accent tint + 2dp accent border + white text), and Unfocused (frosted glass + crisp white text) on all new chips, toggle row, and `dialog_ftp_cert_tv.xml` buttons (including Colorblind Palette).

## Risks & Mitigations
- **TLS session reuse on Android Conscrypt/OpenSSL:** FileZilla Server strictly requires data-channel TLS session resumption (`425`). Reflection into `ClientSessionContext` can vary across Android API levels. → *Mitigation:* Handle reflection cleanly across standard JDK/Conscrypt method names (`getSessionCache`/internal session map) with graceful fallback and clear error logging if rejected.
- **Servers failing `MLSD` or `LIST -a`:** Some servers reject `-a` or emit non-standard `MLSD` lines. → *Mitigation:* Prefer `MLSD` only when `FEAT` advertises it; fall back to `LIST` (without `-a`) on failure/empty reply when positive completion is questionable; always surface negative reply codes as errors rather than empty folders.
- **Plain-HTTP / Plain-FTP pool contamination:** Reusing a pooled session after editing TLS mode or password. → *Mitigation:* Include `ftpTlsMode`, `allowInsecureTls`, `hostKeyFingerprint`, and `passwordHash` in `FtpSessionPool.PoolKey`.
- **Seeking overhead on large FTPS media files:** Each non-sequential seek in `openRandomAccessFile` opens a new FTPS control+data connection. → *Mitigation:* Keep existing 8 MB read-ahead cache in `UFMPlayerActivity` and reuse sequential `InputStream` on sequential reads; keep `closeInternal()` disconnecting socket before closing stream to avoid draining.
- **Credential leakage in error strings:** Raw server replies could echo parameters. → *Mitigation:* Sanitize replies in `FtpTlsHelper.sanitizeReply()` and never log passwords.
