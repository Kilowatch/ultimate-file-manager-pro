# Code Review: Fast File/Folder Encryption & Large RAR Decompression Fixes

## Summary
The implementation covers both the in-place `.ufmenc` streaming crypto optimizations and the native Go `nwaples/rardecode/v2` RAR4/RAR5 decompression engine across Mobile, Android TV, and all store flavours (Google Play, Amazon, FOSS). Three parallel review passes identified 5 Critical, 12 Major, and 15 Minor findings — notably a stream-close-before-drain bug in zipped-folder decryption, a missing method name (`awaitIfPaused` vs `awaitIfPausedBlocking`) + JNI exception safety in `RarArchiveEngine.ExtractCallback`, a detached FD leak path in Go `ExtractAll`, broken `SafFile.listFiles()` multi-volume detection, a password-retry off-by-one bug, missing `CancellationException` rethrows in archive callers, and duplicate R8 rules for `rarclient`. All findings (Critical, Major, Minor, and Suggestions) are pre-approved and will be fixed immediately before Polish & Testing.

## Findings

### 🔴 Critical
- **[InPlaceCryptoManager.kt:710-764]** `ZipInputStream(ufmIn).use` closes `ufmIn` before the trailing GCM drain loop (`ufmIn.read(drainBuf)`), causing `IOException("Stream closed")` on every zipped-folder decryption. — *Fix: wrap `ufmIn` in a non-closing `FilterInputStream` for `ZipInputStream`, drain `ufmIn` inside `ufmIn.use`, and check `if (closed) throw IOException("Stream closed")` in `UfmDecryptingInputStream.read`.*
- **[RarArchiveEngine.kt:196-198]** `pauseGate.awaitIfPaused()` does not exist (actual method: `awaitIfPausedBlocking()`), and uncaught `CancellationException` escaping a void JNI callback risks fatal JNI abort. — *Fix: call `pauseGate?.awaitIfPausedBlocking()` inside `try/catch (CancellationException)` and call `Rarclient.cancelOperation(opId)`.*
- **[RarArchiveEngine.kt:241-247]** `runBlocking { onConflict.invoke(...) }` inside JNI `ExtractCallback.onConflict` can throw across JNI or deadlock on outer coroutine cancellation. — *Fix: check `job?.isCancelled`, link cancellation, and wrap in `try/catch (Throwable)` returning `"CANCEL"`.*
- **[rarclient.go:196-220]** Detached `fd` is not wrapped with `os.NewFile` + `defer Close()` until after `filepath.Abs` and `os.MkdirAll`, leaking the fd on early error. — *Fix: wrap and defer-close `fdFile` at the very start of `ExtractAll`.*
- **[RarArchiveEngine.kt:380-385,410-411]** `SafFile` does not override `File.listFiles()`, so `parentDir.listFiles()` returns `null` on SAF; also `isSplitNamingPattern` misses legacy `archive.rar` + `archive.r00` sets. — *Fix: use `SafTreeManager.listFiles(context, parentDir.absolutePath)` on SAF and check sibling volumes for `.rar` files too.*

### 🟠 Major
- **[InPlaceCryptoManager.kt:110,153-206,226,256-297]** Parallel workers don't set `aborted` immediately when a sibling throws, and don't observe external coroutine cancellation. — *Fix: set `aborted.set(true)` in each worker's `catch` and via `coroutineContext[Job]?.invokeOnCompletion`, plus check `coroutineContext.isActive`.*
- **[InPlaceCryptoManager.kt:715-769]** `extractZipStreamToDir` can overwrite pre-existing files and delete them on cancel/error. — *Fix: resolve a non-colliding root folder name or skip overwriting existing files, track created directories, and guard each cleanup delete with `runCatching`.*
- **[UfmFileCrypto.kt:75-153]** `DerivedKeyCache` lacks a `closed` guard (risk of deriving with zeroed passphrase); `DerivedKeySession.isClosed()` is unenforced; raw key bytes retained longer than needed after `SecretKeySpec` clones them. — *Fix: enforce `closed` checks in both classes and zero `keyBytes` right after constructing `SecretKeySpec`.*
- **[InPlaceCryptoManager.kt:770-817]** `resolveNonCollidingName`, `collectFolderEntries`, and `collectFilesRecursively` call `File.listFiles()` on SAF dirs and use case-sensitive collision checks. — *Fix: use `SafTreeManager.listFiles` on SAF and lowercase (`Locale.ROOT`) name sets.*
- **[InPlaceCryptoDialogs.kt:95-118,406-440,564-592]** Uncancelable progress dialog can leak if `scope` cancels while Activity stays alive. — *Fix: dismiss in `finally` with `withContext(NonCancellable + Dispatchers.Main.immediate)`.*
- **[rarclient.go:60-85, RarArchiveEngine.kt:426-440]** `CancelOperation` before `registerCancelFlag` loses cancellation; SAF staging copy loop ignores cancellation. — *Fix: record pre-cancelled `opId`s in `cancelMap` and check cancellation inside SAF staging loop.*
- **[ArchiveManager.kt:2061-2114]** `extractRarEntry` flattens top-level folder hierarchies without trailing slash, swallows `CancellationException`, and re-opens per entry. — *Fix: compute folder prefix properly, rethrow `CancellationException`, and fast-path single-file extraction.*
- **[FileBrowserActivity.kt:6788, FileBrowserFragment.kt:5091, SearchActivity.kt:1439]** Password retry off-by-one (`attempts < 2` gives only 2 user password prompts instead of 3) and cancelling `PasswordPromptDialog` shows an error toast instead of cancelling cleanly. — *Fix: allow 3 user password attempts and mark cancelled / clear `lastError` when `pwd == null`.*
- **[FlatViewActivity.kt:1247-1317]** Swallows `CancellationException` and can leak `progressDialog`. — *Fix: rethrow `CancellationException`, dismiss dialog in `finally`, and wire `setOnCancelListener`.*
- **[RecentFilesActivity.kt:1598-1618]** Swallows `CancellationException` and suppresses partial failures. — *Fix: rethrow `CancellationException` and report failures when any archive fails.*
- **[SevenZipViewerActivity.kt:391,465-471]** `showPasswordPrompt` misreports non-password errors as "Invalid password" in an infinite loop and swallows `CancellationException`. — *Fix: rethrow `CancellationException`, check `isPasswordError(e)` before re-prompting, and format `RarException`s.*
- **[app/proguard-rules.pro:234-244, res/raw/licenses.json, values-*/strings_policy.xml]** `rarclient` ProGuard rules duplicate `rclone.aar!/proguard.txt`; `licenses.json` and 17 non-English `strings_policy.xml` files still mention `Junrar`. — *Fix: remove duplicate R8 rules, update non-English `strings_policy.xml` `Junrar` entries, and regenerate `licenses.json` via Gradle `licensee`.*

### 🟡 Minor
- **[UfmFileCrypto.kt:275-363]** `UfmEncryptingOutputStream` missing `chunkSize` validation, `init` error key zeroing, `finish()` closed check, and `write(b, off, len)` bounds check.
- **[InPlaceCryptoManager.kt:393-436]** `ZipOutputStream` not closed on normal completion (delays native `Deflater` release).
- **[InPlaceCryptoManager.kt:716]** `!normalized.contains("..")` rejects valid names like `report..2026.pdf`; use path-segment check.
- **[InPlaceCryptoManager.kt:456,563,691,750]** `copyTo` fallback leaves partial `finalFile` if it throws mid-copy.
- **[InPlaceCryptoDialogs.kt:203-352,619-664]** `ProgressUi` volatile race & non-monotonic batch percent; double PBKDF2 in `replacePasskey`/`removePasskey`; `decryptSelection` should filter `it.exists()`; show error toast if passkey save/remove returns `false`.
- **[rarclient.go:240,322-329,559,595-613]** Ignored rewind `Seek` error; `classifyError` checks `"password"`/`"volume"` before `ENOSPC`; `KEEP_BOTH:` invalid path silently overwrites; `..hidden` false positive; `UnKnownSize` pre-scan guard.
- **[RarArchiveEngine.kt:398-402]** Close `detachedFd` via `ParcelFileDescriptor.adoptFd` if `Rarclient` throws `LinkageError`.
- **[ArchiveProgressDialog.kt:152-155,230]** Check `isShowing()` inside `runOnUiThread` and parse badge extension from filename only (`substringAfterLast('/')`).
- **[SevenZipViewerActivity.kt:446-455]** RAR password probe should pick smallest encrypted entry and show `progressBar`.
- **[UfmFileSource.kt:108,123-136]** Use `File.createTempFile`, wrap `FileInputStream` inside `try/catch`, update KDoc to include RAR.

### 🔵 Suggestions
- **[InPlaceCryptoDialogs.kt]** Read passphrases from `Editable` via `getChars()` + `clear()` instead of creating intermediate `String` copies, and zero passphrases via `invokeOnCompletion`.
- **[app/build.gradle.kts:497]** Update `rclone.aar` comment to mention RAR decompression (`rarclient`).

## Checklist Coverage
- **Kotlin Correctness & Coroutines:** Findings identified and scheduled for immediate fix.
- **UFMStandard & TV Layouts:** Existing glass Mobile/TV dialogs preserved; `ArchiveProgressDialog` cancel button label and `isShowing()` guard fixed.
- **R8 & Dependencies:** Blanket `junrar` rule removed; duplicate `rarclient` rule removed (covered by `rclone.aar!/proguard.txt`).
- **Plain-JUnit `android.util.Log` Guard:** Clean across `UfmFileCrypto.kt`, `RarArchiveEngine.kt` pure helpers, and `ArchiveProgress.kt`.

## Verdict
Needs fixes — applying all Critical, Major, Minor, and Suggestion findings now before proceeding to Polish & Testing.
