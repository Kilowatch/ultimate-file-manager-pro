# Code Review: In-Place File & Folder Encryption with UFM Thumbnail and Passkey Management

## Summary
Overall implementation quality is strong: the streaming `UfmFileCrypto` engine is pure-JVM, constant-memory, and cryptographically sound; `UfmPasskeyManager` isolates credentials in `EncryptedSharedPreferences` without leaking into `SettingsBackupManager`; `FileBrowserActivity` and `FileBrowserFragment` are synchronized without concrete Activity casts; and icon/toolbar registrations are complete. One **Major** lifecycle guard and three **Minor** polish items were identified for review before `/securitycheck`.

## Findings

### 🔴 Critical
- None found.

### 🟠 Major
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoDialogs.kt:101-118, 286-309, 396-419]** Missing `Activity` lifecycle guard (`isFinishing` / `isDestroyed`) before dismissing `progressUi.dialog` or re-prompting on `Dispatchers.Main` after `InPlaceCryptoManager` completes on `Dispatchers.IO`. If the user exits or rotates the screen during a long folder encryption/decryption, `dismiss()` or `show()` can throw `IllegalArgumentException` or `WindowManager$BadTokenException`. — *Suggested fix: Add a helper `isContextAlive(context)` checking `(context as? Activity)?.let { !it.isFinishing && !it.isDestroyed } ?: true` and guard all post-coroutine dialog/UI calls.*

### 🟡 Minor
- **[app/src/main/res/layout/dialog_ufm_encrypt_options_tv.xml:75-81, 118-124]** Description `TextView`s inside `cardModeZipEncrypt` and `cardModeIndividual` use static `@color/tv_text_secondary` instead of `@color/tv_button_text_selector` with `android:duplicateParentState="true"`. On Android TV when the card is focused (yellow fill), light-grey `@color/tv_text_secondary` has reduced contrast compared to dark focus text. — *Suggested fix: Switch description text color to `@color/tv_button_text_selector` with `android:duplicateParentState="true"` and `android:alpha="0.82"`.*
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoDialogs.kt:345]** Pre-filling `edtDecryptPasskey` uses `edtPasskey.setText(String(saved))`, which allocates an immutable `String` copy of the passkey on the heap. — *Suggested fix: Use `edtPasskey.setText(saved, 0, saved.size)` so no extra `String` object is created.*
- **[app/src/test/java/za/kilowatch/ultimatefilemanager/security/UfmFileCryptoTest.kt]** `UfmFileCrypto` has 7 unit tests, but `UfmPasskeyManager` (min-length validation, `setPasskey`, `verifyPasskey`, `replacePasskey`, `removePasskey`) does not yet have a dedicated Robolectric unit test. — *Suggested fix: Add `UfmPasskeyManagerTest.kt` under `app/src/test/.../security/`.*

### 🔵 Suggestions
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoManager.kt:150-163]** In `decryptSingleToTemp`, if a user single-taps a zipped+encrypted folder (`.zip.ufmenc`) with **Un-encrypt** unchecked, it decrypts to a temporary `.zip` in cache and opens it in `FileViewerRouter` (archive browser), which is already clean and non-destructive.

## Checklist Coverage
- **Kotlin Correctness:** Clean (zero `!!`, explicit error handling, `CharArray` zeroing in `finally`).
- **Coroutines & Flow:** Clean (`Dispatchers.IO` for disk/crypto, cancellation support; one lifecycle guard finding noted above).
- **XML Views, Layouts & UFMStandard:** Clean (`R.style.UFM_Dialog`, transparent window, embedded buttons, `OutlinedBox`, TV `selector_tv_button` / `selector_tv_card`; one Minor TV subtitle contrast item noted above).
- **Android Lifecycle & Architecture:** Clean (zero concrete Activity casts in `FileBrowserFragment`; Twin Window self-contained).
- **UFM Conventions, Flavours & R8:** Clean (icons registered across 4 files, `ToolbarIcons` + `FloatingQuickActionBar` synced, `NetworkBrowser*` omitted, `foss`/`tv`/`amazon` overrides verified clear, `ufm_passkey_prefs` excluded from `SettingsBackupManager`).
- **Tests:** `UfmFileCryptoTest` present and verified; `UfmPasskeyManager` unit test noted as Minor.

## Verdict
**Approve with minor fixes** — fix the 1 Major lifecycle guard and 3 Minor items upon user approval, then proceed to `/securitycheck`.
