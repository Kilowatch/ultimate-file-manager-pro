# Implementation Plan: Fast File/Folder Encryption & Large RAR Decompression Fixes

## Goals
Deliver all requirements and success criteria defined in [spec.md](file:///F:/Share/UFM/.plans/spec.md):
1. **In-Place File/Folder Encryption & Decryption (`.ufmenc`, excluding Vault):**
   - Dramatically improve throughput for single large files (100 MB–1 GB+), folders ("Zip & Encrypt" and "Encrypt Individually"), and multi-file batches on Local and SAF storage.
   - Maintain 100% backward compatibility with existing `.ufmenc` files and preserve full AES-256-GCM + PBKDF2-HMAC-SHA256 (260,000 iterations) security.
   - Provide smooth, throttled progress reporting and prompt mid-file cancellation with guaranteed cleanup of partial files and zero data loss.
2. **Large RAR Browsing & Decompression:**
   - Support **RAR1.5–RAR4 and RAR5** (including solid archives), **>500 MB / >2 GB / >4 GB** entries with 64-bit arithmetic and bounded memory, **multi-volume / split RAR sets** (`.part1.rar`, `.part01.rar`, `.rar` + `.r00`/`.r01`), and **password-protected** archives (both encrypted data and encrypted headers).
   - Provide live per-byte progress (percentage, bytes, speed, ETA) *during* extraction of large single entries, responsive mid-file cancellation with partial-file cleanup, conflict resolution, and Zip Slip protection.
   - Maintain full FOSS / F-Droid compliance and mandatory **16 KB ELF page alignment** across all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) and all store flavours (Google Play, Amazon, FOSS).
3. **Android TV & UI Compliance:**
   - Fix progress/cancel/password UX bugs in encryption and archive extraction flows, ensuring all touched Android TV dialogs satisfy Focused, Selected/Checked, and Unfocused readability standards.

---

## Architecture Overview

### Part A — High-Throughput In-Place `.ufmenc` Crypto Engine
Keep the existing `UFMENC1\0` wire format unchanged so older `.ufmenc` files remain 100% decryptable without migration, while eliminating all 13 identified bottlenecks:

```
┌──────────────────────────────────────────────────────────────────────┐
│ InPlaceCryptoDialogs (UI)                                            │
│  • Throttled ProgressUi updates (post only on Δpercent/name or 100ms)│
│  • Off-main-thread UfmPasskeyManager PBKDF2 verification/saving      │
└───────────────────────────────┬──────────────────────────────────────┘
                                │
┌───────────────────────────────▼──────────────────────────────────────┐
│ InPlaceCryptoManager (Orchestrator)                                  │
│  • DerivedKeySession: 1× PBKDF2 per batch (encrypt) + salt cache     │
│    (decrypt), zeroed in close()/finally                              │
│  • Bounded parallel workers (Semaphore 2..4) for multi-file batches  │
│  • Per-directory name-collision cache (eliminates O(N) SAF queries)  │
│  • Single-pass streaming ZIP_AND_ENCRYPT (ZipOutputStream →          │
│    UfmEncryptingOutputStream; STORE for pre-compressed media,        │
│    BEST_SPEED otherwise; zero temp .zip file in cacheDir)            │
│  • Single-pass streaming ZIP decrypt (UfmDecryptingInputStream →     │
│    ZipInputStream; zero temp .zip file in cacheDir)                  │
│  • Single-open decrypt (readHeader once, pass header into stream)    │
│  • 256 KB BufferedInputStream / BufferedOutputStream                 │
└───────────────────────────────┬──────────────────────────────────────┘
                                │
┌───────────────────────────────▼──────────────────────────────────────┐
│ UfmFileCrypto (Pure-JVM Streaming AES-256-GCM Engine)                │
│  • 1 MB write chunk size (16× fewer GCM transitions); decrypt accepts│
│    any chunk up to 4 MB (100% compatible with legacy 64 KB chunks)   │
│  • Single reused Cipher instance per stream (no per-chunk lookup)    │
│  • Zero-alloc chunk loop: cipher.doFinal(in, 0, len, out, 0),        │
│    buffer reference swap (no 64 KB System.arraycopy), in-place       │
│    big-endian nonce/AAD updates, shared SecureRandom                 │
│  • Accurate byte progress (ciphertext bytes on decrypt) + throttling │
└──────────────────────────────────────────────────────────────────────┘
```

**Security Verification of Batch Key Reuse:**
- On single-file encryption: fresh 16-byte random salt + 260,000-iteration PBKDF2-HMAC-SHA256 + fresh 12-byte random `baseNonce` (identical to today).
- On multi-file batch encryption (`encryptSelection`): `DerivedKeySession` derives ONE 256-bit AES key from a fresh 16-byte random salt using 260,000 PBKDF2 iterations. Every file in the batch stores that salt in its `UFMENC1\0` header and generates its own cryptographically random 96-bit `baseNonce` (with chunk index XORed per chunk and full `headerBytes` including `originalFileName` and `baseNonce` bound in GCM AAD). Per NIST SP 800-38D, random 96-bit nonces under one key are safe up to $2^{32}$ invocations; key bytes are explicitly zeroed in `DerivedKeySession.close()`.
- On multi-file batch decryption (`decryptSelection`): `DerivedKeyCache` caches `(saltHex, iterations) -> SecretKey` for the duration of the batch and zeroes all cached key material in `close()`.

---

### Part B — Native FOSS RAR4/RAR5 Engine via Unified Go AAR (`rclone.aar`)
UFM already builds a unified Go native engine (`app/libs/rclone.aar` via `build_rclone_aar.py` + WSL 1 `gomobile bind`) containing `gomobile`, `smbclient`, `webdavclient`, and `gohttp` across all 4 ABIs with mandatory 16 KB ELF page alignment (`-Wl,-z,max-page-size=16384`).

We add a 5th Go package — **`rclone.wrapper/rarclient`** (sourced from `rar-wrapper/rarclient.go` in this repo) backed by **`github.com/nwaples/rardecode/v2` (`v2.4.6`, BSD 2-Clause license)**:
- **Why `nwaples/rardecode/v2` over `libarchive` or `libunrar`/`7-Zip`:**
  - `libarchive` does **not** support encrypted RAR5 archives and has no native multi-volume RAR support.
  - `libunrar`, `7-Zip` (unRAR restriction), and `junrar` carry the non-free UnRAR license clause, which F-Droid rejects.
  - `nwaples/rardecode/v2` is **pure Go, BSD 2-Clause (100% FOSS / F-Droid compliant)**, supports **RAR1.5–RAR4 and RAR5** (including solid archives), **encrypted data & encrypted headers**, **native multi-volume / split RAR sets** (`.part1.rar`, `.part01.rar`, `.r00`/`.r01`), **64-bit >4 GB streaming** with tiny heap usage, and includes the CVE-2025-11579 dictionary-size DoS cap (`rardecode.MaxDictionarySize`).
  - Removing `junrar` also eliminates the blanket `-keep class com.github.junrar.** { *; }` R8 rule and removes the non-free UnRAR license dependency from all flavours.

```
┌──────────────────────────────────────────────────────────────────────┐
│ ArchiveManager.kt + SevenZipViewerActivity + Browser Callers         │
│  • RarArchiveEngine.kt (Kotlin bridge to Go rarclient package)       │
│  • Split-volume & legacy .r00/.part1.rar recognition + base naming   │
│  • Direct SAF ParcelFileDescriptor (fd) open for single-volume RARs  │
│    (zero multi-GB copy to cacheDir); multi-volume SAF sibling staging│
│    with free-space preflight check                                   │
│  • Structured error mapping (PasswordRequired, WrongPassword,        │
│    MissingVolume, Corrupt, DiskFull, Cancelled)                      │
│  • Fixed 3-attempt password retry + SevenZipViewerActivity encrypted │
│    RAR header/entry detection + ArchiveFileSource RAR support        │
└───────────────────────────────┬──────────────────────────────────────┘
                                │ Gomobile JNI (unified libgojni.so)
┌───────────────────────────────▼──────────────────────────────────────┐
│ rar-wrapper/rarclient.go  (rclone.wrapper/rarclient in rclone.aar)   │
│  • github.com/nwaples/rardecode/v2 v2.4.6 (BSD-2-Clause)             │
│  • ListEntries(path, fd, password) -> JSON entry list + totalBytes   │
│  • ExtractAll(opId, path, fd, destDir, password, callback)           │
│  • ExtractSingleEntry(opId, path, fd, entryPath, outPath, pw, cb)    │
│  • CancelOperation(opId) — atomic mid-file abort + partial cleanup   │
│  • 256 KB buffered streaming io.CopyBuffer, 64-bit byte counters,    │
│    throttled per-byte progress (256 KB / 100 ms), Zip Slip guard,    │
│    MaxDictionarySize(256 MB) DoS guard                               │
└──────────────────────────────────────────────────────────────────────┘
```

---

## Files to Create

### `rar-wrapper/rarclient.go` — Native Go RAR4/RAR5 engine (bound into `rclone.aar`)
- **What:** Implements streaming RAR listing, full extraction, single-entry extraction, and atomic cancellation using `github.com/nwaples/rardecode/v2`.
- **Key details:**
  - Exported Gomobile callback interface `ExtractCallback`:
    - `OnProgress(fileIndex int, totalFiles int, currentFile string, entryBytes int64, entryTotal int64, totalBytesProcessed int64, totalBytes int64)`
    - `OnConflict(destPath string, isDir bool, existingSize int64) string` — returns `"OVERWRITE"`, `"SKIP"`, `"KEEP_BOTH:<newPath>"`, or `"CANCEL"`
  - Exported functions:
    - `ListEntries(archivePath string, fd int, password string) (string, error)` — returns JSON array of `{name, isDir, size, mtimeMs, isEncrypted, isSolid}` plus detects encrypted headers / wrong password / missing volume.
    - `ExtractAll(opId string, archivePath string, fd int, destDir string, password string, cb ExtractCallback) error` — pre-scans headers for accurate 64-bit `totalFiles` & `totalBytes` (skipping `SplitBefore` duplicates), enforces canonical Zip Slip check, calls `cb.OnConflict` when destination exists, streams each entry via 256 KB `io.CopyBuffer` with `bufio.WriterSize(..., 256*1024)`, emits per-byte progress every 256 KB / 100 ms, checks atomic cancel flag every read chunk, deletes partial file on error/cancel.
    - `ExtractSingleEntry(opId string, archivePath string, fd int, entryPath string, outputPath string, password string, cb ExtractCallback) error` — streams a single matching entry directly to `outputPath` (for `SevenZipViewerActivity` preview/extract and `ArchiveFileSource` checksum), returning an explicit error if entry is not found.
    - `CancelOperation(opId string)` — sets the operation's `atomic.Bool` cancel flag immediately.
  - Typed error prefixes so Kotlin maps them reliably to localized UI strings: `ERR_PASSWORD_REQUIRED:`, `ERR_WRONG_PASSWORD:`, `ERR_MISSING_VOLUME:<volName>:`, `ERR_DISK_FULL:`, `ERR_CANCELLED:`, `ERR_CORRUPT:`.
  - Enforces `rardecode.MaxDictionarySize(256 * 1024 * 1024)` to prevent dictionary-bomb OOMs on Android devices.

### `rar-wrapper/rarclient_test.go` — Go unit & stress tests for RAR engine
- **What:** Plain `go test` suite verifying RAR4, RAR5, solid archives, encrypted data, encrypted headers, wrong password, split/multi-volume, missing volume, Zip Slip rejection, 0-byte entries, and mid-file cancellation + partial file cleanup.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/archive/RarArchiveEngine.kt` — Kotlin bridge & SAF/multi-volume helper
- **What:** Thin Kotlin wrapper over `rarclient.Rarclient` (from `rclone.aar`) plus pure-Kotlin helpers (free of `android.util.Log` so unit-testable in plain JUnit).
- **Key details:**
  - `RarError` sealed/typed exception classes (`PasswordRequiredException`, `WrongPasswordException`, `MissingVolumeException(volumeName)`, `CorruptArchiveException`, `DiskFullException`).
  - `parseBaseName(fileName: String): String` — handles `.part1.rar`, `.part01.rar`, `.part001.rar`, `.rar`, `.r00`–`.r99`.
  - `isRarVolumeFile(fileName: String): Boolean` and `findSiblingVolumes(parentNames: Collection<String>, primaryName: String): List<String>` — discovers multi-volume siblings for SAF staging and diagnostics.
  - `listEntries(context, archiveFile, password)`, `extractAll(context, archiveFile, destDir, password, pauseGate, onArchiveProgress, onProgress, onConflict)`, `extractSingleEntry(context, archiveFile, entryPath, destFile, password, onProgress)`.
  - For single-volume SAF `.rar` files: opens a read-only `ParcelFileDescriptor` via `SafTreeManager` and passes `pfd.detachFd()` directly to Go (`fd >= 0`) — zero multi-GB copy to `cacheDir`!
  - For multi-volume SAF RARs: checks `StatFs` available space in `cacheDir` before staging sibling volumes with progress feedback and cleans up staged dir in `finally`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/archive/RarArchiveHelperTest.kt` — JVM unit tests for RAR helpers
- **What:** Pure JUnit4 tests covering `RarArchiveEngine.parseBaseName`, `isRarVolumeFile`, `findSiblingVolumes`, typed error parsing (`ERR_PASSWORD_REQUIRED`, `ERR_WRONG_PASSWORD`, `ERR_MISSING_VOLUME`, `ERR_DISK_FULL`, `ERR_CORRUPT`), and `ArchiveManager.getArchiveBaseName` / `SUPPORTED_ARCHIVE_EXTENSIONS`.

---

## Files to Modify

### Part A — In-Place Encryption / Decryption

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/security/UfmFileCrypto.kt`
- **What:** Optimize streaming AES-256-GCM engine, add `DerivedKeySession`, `DerivedKeyCache`, `UfmEncryptingOutputStream`, `UfmDecryptingInputStream`, and header-reuse decrypt overload.
- **Key details:**
  - Raise write `DEFAULT_CHUNK_SIZE` from `64 * 1024` (L50) to `1024 * 1024` (1 MB); set `MAX_DECRYPT_CHUNK_SIZE = 4 * 1024 * 1024` (L235) so both legacy 64 KB and new 1 MB chunks decrypt seamlessly.
  - Reuse one `Cipher.getInstance(TRANSFORMATION)` per stream (remove per-chunk lookup at L122, L241).
  - Reuse `readBuf`, `nextBuf`, `outBuf` (`DEFAULT_CHUNK_SIZE + TAG_BYTES`); swap `readBuf`/`nextBuf` references instead of `System.arraycopy` (L138); use `cipher.doFinal(inBuf, 0, len, outBuf, 0)` in-place (L128, L247).
  - Replace `ByteBuffer.allocate(8)` and `baseNonce.copyOf()` in `deriveChunkNonce` (L284–291) and `fillAad` (L293–297) with zero-allocation big-endian byte writes into preallocated buffers.
  - Reuse a shared `SecureRandom` instance instead of `SecureRandom()` per call (L85).
  - Add `DerivedKeySession(salt: ByteArray, iterations: Int, keyBytes: ByteArray)` (`AutoCloseable`, zeroes `keyBytes` on `close()`) and `DerivedKeyCache(passphrase: CharArray)` (`AutoCloseable`, thread-safe map `(saltHex, iterations) -> keyBytes`, zeroes all entries on `close()`).
  - Add `encryptStream(..., keySession: DerivedKeySession? = null)` and `decryptStream(..., preReadHeader: UfmEncHeader? = null, keyCache: DerivedKeyCache? = null)` overloads while keeping existing signatures intact for backward compatibility.
  - Add `UfmEncryptingOutputStream` and `UfmDecryptingInputStream` (1 MB chunked streaming `OutputStream`/`InputStream` speaking the exact `UFMENC1\0` wire format) for single-pass `ZIP_AND_ENCRYPT` and zipped-folder decryption.
  - Throttle `onProgress` callbacks (emit every ≥ `256 * 1024` bytes or ≥ `100 ms` or final chunk) and track ciphertext bytes read on decrypt so progress reaches 100% accurately.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoManager.kt`
- **What:** Eliminate all orchestration bottlenecks (batch KDF, parallel workers, 256 KB buffers, single-pass streaming ZIP, single-open decrypt, directory name cache).
- **Key details:**
  - `encryptSelection` (L53–119): Create one `DerivedKeySession` for the batch (`use { ... }`), cache directory names per parent folder (`ConcurrentHashMap<String, MutableSet<String>>`), and run multi-file batches with a bounded `Semaphore(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))` via `coroutineScope` + `async(Dispatchers.IO)` with `AtomicInteger` completed count and byte-weighted progress.
  - `decryptSelection` (L121–162): Create one `DerivedKeyCache` for the batch (`use { ... }`), use bounded parallel workers for multi-file batches, and stop all workers immediately on `CancellationException` or `AEADBadTagException`.
  - `encryptFolderAsZip` (L217–256): Replace `ArchiveManager.compress` + temp `.zip` with single-pass `ZipOutputStream(UfmEncryptingOutputStream(...))` using `STORED` (with CRC32/size) for already-compressed extensions and `Deflater.BEST_SPEED` for compressible files, checking `isCancelled()` on every 256 KB buffer read, and reporting accurate byte progress against pre-summed folder size.
  - `decryptSingleInPlace` (L363–467) & `decryptSingleToTemp` (L164–215): Open input stream **once** with `BufferedInputStream(rawIn, 256 * 1024)`, call `UfmFileCrypto.readHeader(bis)`, and pass `preReadHeader = header` directly into `decryptStream` (or `UfmDecryptingInputStream` -> `ZipInputStream` for `header.isZippedFolder`, eliminating the temp `.zip` in `cacheDir`!).
  - Use `IO_BUFFER_SIZE = 256 * 1024` for all `BufferedInputStream` / `BufferedOutputStream` calls (L178, L184–185, L305–307, L333–334, L371, L380–381, L415–417, L442–443).
  - Verify `deleteOriginal` / `deleteEncryptedAfter` only runs after complete, verified write without error or cancellation.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoDialogs.kt`
- **What:** Eliminate main-thread `post` spam and main-thread PBKDF2 ANR risks.
- **Key details:**
  - In `ProgressUi.update` (L589–620): Track `lastPostedPercent`, `lastPostedIndex`, `lastPostedName`, and `lastPostTimeMs`; skip `post` when nothing changed and throttle rapid updates to ≤ 10 Hz (100 ms), always posting 0% and 100%.
  - Move `UfmPasskeyManager.verifyPasskey` / `setPasskey` / `replacePasskey` calls (L185, L195, L219, L257, L304) off the UI thread onto `Dispatchers.Default` using `lifecycleScope.launch`, disabling the submit button while running.

#### `app/src/test/java/za/kilowatch/ultimatefilemanager/security/UfmFileCryptoTest.kt`
- **What:** Expand unit tests to cover all new performance & compatibility guarantees.
- **Key details:**
  - Add tests for: (1) backward-compatible decryption of a 64 KB-chunked legacy `.ufmenc` payload, (2) 1 MB-chunked multi-chunk round-trip (e.g., 3.5 MB), (3) `DerivedKeySession` + `DerivedKeyCache` batch round-trip + key zeroing verification, (4) `UfmEncryptingOutputStream` / `UfmDecryptingInputStream` single-pass `ZipOutputStream` folder round-trip, (5) 0-byte file, (6) mid-file cancellation, (7) tampered chunk & wrong passkey detection.

---

### Part B — Large RAR Decompression & Browsing

#### `build_rclone_aar.py`
- **What:** Include `rar-wrapper/rarclient.go` (`rclone.wrapper/rarclient`) alongside `gomobile`, `smbclient`, `webdavclient`, and `gohttp` in the unified 16 KB-aligned `rclone.aar` build.
- **Key details:**
  - Copy `/mnt/f/Share/UFM/rar-wrapper/rarclient.go` -> `~/rclone-wrapper/rarclient/rarclient.go`.
  - Add `go get github.com/nwaples/rardecode/v2@v2.4.6`.
  - Update `gomobile bind` target packages to `rclone.wrapper/gomobile rclone.wrapper/smbclient rclone.wrapper/webdavclient rclone.wrapper/gohttp rclone.wrapper/rarclient`.
  - Rebuild `app/libs/rclone.aar` and verify `Align: 0x4000` (16 KB) on `arm64-v8a/libgojni.so` and `x86_64/libgojni.so`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/archive/ArchiveManager.kt`
- **What:** Replace all `junrar` calls with `RarArchiveEngine`, fix SAF staging for RAR, fix split-volume base naming, and support `currentFilePercent` + `pauseGate` + coroutine cancellation.
- **Key details:**
  - Remove `import com.github.junrar.Archive` (L17).
  - Update `SUPPORTED_ARCHIVE_EXTENSIONS` (L206) and `getArchiveBaseName()` (L231–243) to recognize `.part1.rar` / `.part01.rar` / `.r00` via `RarArchiveEngine.parseBaseName`.
  - Replace `getRarEntries()` (L139–154), `extractRar()` (L1043–1138), and `extractRarEntry()` (L2122–2161) with `RarArchiveEngine` calls.
  - In `extract()` (L746–775) and `extractArchiveEntry()` (L1903–1930): bypass the blind full-file SAF staging copy for `.rar` files (delegate SAF fd / multi-volume staging with free-space check to `RarArchiveEngine`), and wire `BackgroundTaskRegistry` `onCancel` callback so cancelling from the background task manager also invokes `RarArchiveEngine.cancelOperation(opId)`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/archive/ArchiveProgress.kt` & `ArchiveProgressDialog.kt`
- **What:** Support live per-entry progress on large files and fix the cancel confirmation button label bug.
- **Key details:**
  - Add `val currentFilePercent: Int = -1` to `ArchiveProgress` (default `-1` preserves existing behavior for non-RAR formats).
  - In `ArchiveProgressDialog.kt` (L228–231): when `progress.currentFilePercent in 0..100`, drive `progressCurrentFile` from `currentFilePercent` instead of `fileIndex / totalFiles`.
  - In `ArchiveProgressDialog.kt` (L307): fix `positiveText` from `R.string.action_delete` ("Delete") to a proper cancel-confirm label (e.g., `R.string.action_stop` or `R.string.archive_cancel_confirm_yes`).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/SevenZipViewerActivity.kt` & `UfmFileSource.kt`
- **What:** Fix encrypted RAR browsing/preview, password re-prompting, error strings, and RAR checksum support.
- **Key details:**
  - `SevenZipViewerActivity.kt` (L317–460):
    - Skip blind `cacheDir` copy for SAF `.rar` (use `RarArchiveEngine` fd/staging).
    - Recognize `RarArchiveEngine.PasswordRequiredException` and `WrongPasswordException` in `isPasswordError()` (L411–415).
    - Detect file-level encryption (`entries.any { it.isEncrypted }`) when listing RAR entries, and prompt for password on preview/extract (or retry up to 3 times on `WrongPasswordException` in `showPasswordPrompt()`, L422–455).
    - Show generic archive error message (not `"Error opening 7z: ..."`) when opening `.rar` files (L393, L405).
  - `UfmFileSource.kt` (`ArchiveFileSource`, L110–150): Add `.rar` branch calling `RarArchiveEngine.extractSingleEntry(...)` into a temp stream/file so checksum calculation works inside RAR archives.

#### Browser & Activity Extraction Callers
- **`FileBrowserActivity.kt` (L6674–6815)**, **`FileBrowserFragment.kt` (L5020–5125)**, **`SearchActivity.kt` (L1385–1450)**:
  - Fix the password retry bug (`if (attempts == 0 && (isEncryptedErr || password == null))`): only show the password prompt when the error is actually a password/encryption error (`PasswordRequiredException` / `WrongPasswordException` / zip/7z password error), and allow up to 3 retry attempts on wrong password; surface real errors (missing volume, disk full, corrupt archive) immediately instead of popping up a password dialog!
- **`FlatViewActivity.kt` (L1225–1305)** & **`RecentFilesActivity.kt` (L1584–1607)**:
  - Check `extractResult.isFailure` and show the actual error message instead of silently reporting success.

#### Dependencies, R8, Policy & Strings (New/Replaced Dependency Checklist)
- **`gradle/libs.versions.toml` (L79)** & **`app/build.gradle.kts` (L424, L544)**: Remove `junrar` dependency and its `licensee` URL exception.
- **`app/proguard-rules.pro` (L230, L234)**: Remove blanket `-keep class com.github.junrar.** { *; }` and `-dontwarn com.github.junrar.**`. (Gomobile's `rarclient` package lives inside `rclone.aar` alongside `gomobile`/`smbclient`; add surgical keep only if needed for `rarclient.ExtractCallback` interface methods.)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/policy/LicensesActivity.kt` (L274–291)**, **`app/src/main/res/values/strings_policy.xml`**, **`WEBSITE/UFMTerms.html`**, **`WEBSITE/UFMPrivacyPolicy.html`**, **`URL/UFMTerms.html`**: Replace Junrar attribution with `nwaples/rardecode` (v2.4.6, BSD-2-Clause) and verify `app/src/main/res/raw/licenses.json` regenerates cleanly.
- **`app/src/main/res/values/strings.xml`**: Add localized strings for missing RAR volume, wrong RAR password, corrupt RAR, insufficient space, and cancel confirmation button (audit `app/src/*/res/` for any flavour overrides; delete any modified English key from `values-*/strings.xml` per translation cleanup rule).

---

## Data Model

### New/Updated Types
- **`UfmFileCrypto.DerivedKeySession`** (`AutoCloseable`): Holds `(salt: ByteArray, iterations: Int, secretKey: SecretKeySpec, rawKeyBytes: ByteArray)` for single-KDF batch encryption; `close()` fills `rawKeyBytes` with `0`.
- **`UfmFileCrypto.DerivedKeyCache`** (`AutoCloseable`): Thread-safe cache mapping `Pair<String, Int>` (saltHex, iterations) to `ByteArray` key for batch decryption; `close()` zeroes all entries and clears map.
- **`ArchiveEntryInfo`** (existing in `ArchiveManager.kt`): Add `val isEncrypted: Boolean = false` (default `false` preserves full source compatibility with all existing callers).
- **`ArchiveProgress`** (existing in `ArchiveProgress.kt`): Add `val currentFilePercent: Int = -1` (default `-1` preserves existing behavior for ZIP/7Z/TAR).
- **`RarArchiveEngine.RarException`** hierarchy: `PasswordRequiredException`, `WrongPasswordException`, `MissingVolumeException(val volumeName: String)`, `CorruptArchiveException`, `DiskFullException`.

---

## Dependencies
- **Add (Go, inside `rclone.aar`):** `github.com/nwaples/rardecode/v2` `v2.4.6` — **BSD 2-Clause** (pure FOSS, F-Droid compliant, CVE-2025-11579 patched, RAR1.5–RAR5, encrypted headers/data, multi-volume, 64-bit streaming).
- **Remove (JVM):** `com.github.junrar:junrar:8.1.0` — removes non-free UnRAR license dependency and blanket R8 keep rule.
- **No new Android/Maven Gradle dependencies required** for Part A (pure JVM/Android `javax.crypto` + `java.util.zip`).

---

## Test Plan
1. **Go Unit Tests (`rar-wrapper/rarclient_test.go`):**
   - Run `go test -v ./rarclient` in WSL against RAR4, RAR5, solid RAR5, encrypted-data RAR5, encrypted-header RAR5, multi-volume `.part1.rar`+`.part2.rar`, missing-volume, Zip Slip, 0-byte entry, and mid-file cancellation test cases.
2. **16 KB Alignment Verification:**
   - Verify `readelf -l` shows `Align: 0x4000` on `arm64-v8a/libgojni.so` and `x86_64/libgojni.so` inside `app/libs/rclone.aar`.
3. **JVM Unit Tests (`./gradlew testMobileGoogleDebugUnitTest`):**
   - `UfmFileCryptoTest`: legacy 64 KB chunk backward compatibility, 1 MB multi-chunk round-trip, `DerivedKeySession` / `DerivedKeyCache` + key zeroing, `UfmEncryptingOutputStream` / `UfmDecryptingInputStream` streaming ZIP round-trip, 0-byte file, wrong passkey, tamper detection, mid-file cancel.
   - `RarArchiveHelperTest`: `.part1.rar` / `.part01.rar` / `.r00` base-name parsing, sibling volume discovery, typed error parsing.
   - Existing `ArchiveBatchExtractionTest`, `ArchiveAddFilesTest`, `ZipZstandardTest` remain green.
4. **Multi-Flavour Build Verification:**
   - Compile `assembleMobileGoogleDebug`, `assembleTvGoogleDebug`, `assembleMobileFossDebug`, and verify `licensee` task passes cleanly with no license violations.
5. **On-Device Benchmark & Verification (during `/test`):**
   - Benchmark 200 MB+ file and 200-file folder encryption/decryption (before vs after) on Local & SAF.
   - Decrypt a pre-existing legacy `.ufmenc` file created before this change.
   - Browse and extract large RAR4, RAR5 (>1 GB / >4 GB), password-protected RAR5, and multi-volume `.part1.rar` archives on Mobile and Android TV (Standalone, Tabbed, Twin Window), verifying smooth live progress, instant mid-file cancel + cleanup, and Android TV D-pad focus/readability standards.

---

## Risks & Mitigations
- **Risk: `rclone.aar` rebuild accidentally omits `smbclient`, `webdavclient`, or `gohttp` or loses 16 KB alignment.**
  → *Mitigation:* Update `build_rclone_aar.py` to bind all 5 packages together (`gomobile`, `smbclient`, `webdavclient`, `gohttp`, `rarclient`) with `CGO_LDFLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"` and run mandatory `readelf -l` alignment + `javap` package verification after building.
- **Risk: SAF `ParcelFileDescriptor` for a single-volume RAR is non-seekable on some exotic DocumentProviders.**
  → *Mitigation:* Test seekability (`lseek(fd, 0, SEEK_CUR)`) in Go; if non-seekable (or if the archive is multi-volume), automatically fall back to staging with a `StatFs` free-space preflight check and clean up in `finally`.
- **Risk: Changing `DEFAULT_CHUNK_SIZE` to 1 MB breaks decryption of legacy 64 KB `.ufmenc` files (or older UFM versions).**
  → *Mitigation:* `UFMENC1\0` frames each chunk with its explicit `cipherLen` prefix. Raising `MAX_DECRYPT_CHUNK_SIZE` to 4 MB allows seamless decryption of both 64 KB legacy files and 1 MB new files; explicitly unit-tested in `UfmFileCryptoTest`.
- **Risk: Parallel batch encryption/decryption causes file-name collisions or SAF write contention.**
  → *Mitigation:* Synchronize `resolveNonCollidingName` via a per-parent-folder `MutableSet<String>` reservation map before launching each worker, and cap concurrency at `2..4` workers via `Semaphore`.
- **Risk: Dictionary-bomb malicious RAR5 file causes OOM on mobile/TV.**
  → *Mitigation:* Set `rardecode.MaxDictionarySize(256 * 1024 * 1024)` (256 MB cap) in `rarclient.go` and stream with a fixed 256 KB buffer.
- **Risk: `android.util.Log` in pure-Kotlin helper breaks plain JUnit tests.**
  → *Mitigation:* Keep `UfmFileCrypto` and `RarArchiveEngine`'s pure parsing/naming helpers free of `android.util.Log`.
