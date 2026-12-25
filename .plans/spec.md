# Specification: Fast File/Folder Encryption & Large RAR Decompression Fixes

## Overview
Users report two major pain points in Ultimate File Manager Pro: (1) the in-place **"Encrypt"** feature for files and folders (producing `.ufmenc` files, separate from the Vault) is noticeably slow on medium/large files and multi-file batches, and (2) decompressing large RAR archives fails, hangs, runs out of memory, or cannot handle modern RAR5 and multi-volume archives. This specification defines the required throughput, reliability, compatibility, progress reporting, and cancellation behavior for both in-place file/folder encryption/decryption and large RAR archive browsing and extraction.

## Platform & Flavour Scope
- **Platforms:** Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** Standalone, Tabbed, and Twin Window — covering Local and SAF storage (plus Network/Cloud wherever encryption or archive extraction is already supported)

## User Stories
- As a user encrypting a large file (e.g., video, backup, or archive) or a folder containing many files with **"Encrypt"**, I want encryption to run at high throughput without excessive CPU overhead or delays so that protecting my data is practical for everyday use.
- As a user decrypting `.ufmenc` files (either in-place batch decryption or temporary decrypt-to-open), I want decryption to be equally fast and 100% compatible with files encrypted by previous versions of the app.
- As a user opening or extracting a large RAR archive (including RAR4, RAR5, archives >500 MB / >2 GB / >4 GB, password-protected RARs, and multi-volume/split RAR sets), I want the app to list contents and extract files reliably without crashing, running out of memory, or corrupting output.
- As a user watching a large encryption, decryption, or RAR extraction in progress, I want smooth, real-time progress updates (percentage, bytes/speed/ETA where applicable) and the ability to cancel mid-file cleanly without leaving half-written or corrupt files behind.
- As an Android TV user, I want any progress, password, conflict, or error dialogs shown during encryption, decryption, or RAR extraction to remain fully navigable by D-pad with clear focus and readability.

## Functional Requirements

### Part A — In-Place File & Folder Encryption / Decryption (`.ufmenc`)
- **FR-01 — Full Encryption & Decryption Throughput Improvement:**
  - Significantly accelerate both **encryption** and **decryption** of `.ufmenc` files across all supported workflows:
    - Single-file encryption and decryption (in-place and temporary decrypt-to-open).
    - Folder encryption in both **"Zip & Encrypt"** and **"Encrypt Individually"** modes.
    - Multi-item batch encryption and decryption.
    - Local storage and SAF / external storage.
- **FR-02 — Full Backward Compatibility:**
  - All `.ufmenc` files encrypted by earlier versions of UFM must remain 100% decryptable without any manual migration or user intervention.
  - Newly encrypted `.ufmenc` files must preserve the same strong authenticated encryption security guarantees (confidentiality, integrity/tamper detection, wrong-passkey detection, and original filename/folder metadata preservation).
- **FR-03 — Smooth Progress & Responsive Cancellation (Crypto):**
  - Progress updates during single-file, folder, and batch encryption/decryption must update smoothly (including within large individual files) without stalling the UI thread.
  - Cancelling an in-progress encryption or decryption must stop promptly (even mid-file) and automatically clean up any partially written output or temporary files, leaving original source files intact.
  - When "Delete originals after encryption" or "Delete encrypted file after decryption" is enabled, the original file must only be deleted after the output file has been completely written and verified without error or cancellation.

### Part B — Large RAR Decompression & Browsing
- **FR-04 — RAR4 & RAR5 Format Support:**
  - Browsing (listing entries, sizes, folders, and encryption status) and extracting RAR archives must support both legacy **RAR4** and modern **RAR5** archive formats, including solid archives.
- **FR-05 — Large Archive & Large Entry Reliability:**
  - Listing and extracting large RAR archives — including archives and individual entries exceeding 500 MB, 2 GB, and 4 GB — must succeed without out-of-memory errors, integer overflow on sizes/progress, ANRs, or output corruption.
  - Extraction must stream data safely with bounded memory usage rather than loading entire entries into memory.
- **FR-06 — Multi-Volume / Split RAR & Password-Protected RAR Support:**
  - Support browsing and extracting multi-volume / split RAR archives (e.g., `.part1.rar` / `.part01.rar`, `.rar` + `.r00`/`.r01`) when sibling volumes are present in the same directory.
  - Support password-protected RAR4 and RAR5 archives (both encrypted file contents and encrypted headers), prompting for or applying the user-supplied password and clearly reporting wrong-password errors without crashing.
- **FR-07 — Live Per-Byte Progress & Mid-File Cancellation (RAR):**
  - Extracting a RAR archive containing one or more large files must report smooth, continuous progress (bytes processed, percentage, speed, and ETA) *while* extracting a single large entry — not only when switching between entries.
  - Cancelling extraction must interrupt promptly even in the middle of extracting a multi-gigabyte entry, and must remove any partially extracted output file so no corrupt/truncated file is left behind.
- **FR-08 — Conflict Handling & Path Safety (RAR):**
  - Preserve existing extraction conflict resolution behavior (Overwrite, Skip, Keep Both, Cancel, Apply to All) and path-traversal protection (rejecting entries that attempt to write outside the destination directory) for all RAR4, RAR5, and multi-volume archives.

### Part C — Cross-Cutting UI & Android TV Compliance
- **FR-09 — Android TV Focus & Button Readability Standard:**
  - Any UI or dialog touched by these changes on Android TV (encryption/decryption options and progress dialogs, archive extraction progress, password prompt, conflict, and error dialogs) must comply with the Android TV Focus & Button Readability Standard:
    - **Focused State:** Standard yellow focus highlight (respecting the active Colorblind Palette and leading-edge focus marker) with high-contrast dark text and icons.
    - **Selected / Checked State (Unfocused):** Clearly visible active selection highlight (accent-tinted surface + 2dp bright accent border + crisp white text, respecting Colorblind Palette).
    - **Unfocused State:** Visible frosted glass surface/outline with crisp bright white text and icons — never unreadable dark/grey text on dark glass.

## Non-Functional Requirements
- **NFR-01 — Encryption Performance:** In-place encryption and decryption throughput for large files (e.g., 100 MB+) and large batches of small files must be measurably and substantially faster than the current baseline, saturating I/O or hardware-accelerated crypto capabilities rather than being bottlenecked by per-chunk overhead or redundant key derivation.
- **NFR-02 — Cryptographic Strength:** Performance optimizations must not weaken encryption security (key strength, authenticated encryption integrity, unique salts/nonces, or passkey protection against brute-force attacks). Sensitive key material and passphrases must continue to be cleared from memory after use.
- **NFR-03 — Memory & Stability Bounds:** Both encryption/decryption and large RAR extraction must operate with low, bounded heap memory usage so that multi-gigabyte files do not trigger `OutOfMemoryError` or UI freezes/ANRs on mid-range and Android TV devices.
- **NFR-04 — Store Flavour & FOSS Compliance:** All capabilities must build and function cleanly across Google Play, Amazon, and FOSS (F-Droid) flavours, adhering strictly to open-source / F-Droid-compatible licensing and 16 KB page-size alignment requirements on Android.
- **NFR-05 — Clear Error Messaging:** Unsupported, corrupted, truncated, or missing-volume RAR archives, wrong passphrases/passwords, and insufficient storage space must surface clear, user-friendly, localized error messages rather than generic failures or silent stalls.

## Edge Cases & Error States
- **Empty files & zero-byte entries:** Encrypting/decrypting a 0-byte file and extracting 0-byte files or empty folders from RAR archives must succeed cleanly without division-by-zero in progress calculations.
- **Very large files (>2 GB / >4 GB):** File sizes, byte counters, progress percentages, and speed/ETA calculations must use 64-bit arithmetic throughout with no overflow or negative percentages.
- **Multi-file folder encryption with many small files:** Encrypting a folder containing hundreds or thousands of small files ("Encrypt Individually" or "Zip & Encrypt") must not stall due to excessive per-file overhead and must remain cancellable throughout.
- **Missing volume in a split RAR set:** If `.part2.rar` (or `.r01`) is missing when extracting `.part1.rar`, extraction must fail gracefully with a clear message identifying the missing volume rather than hanging or crashing, and clean up partial output.
- **Wrong password on RAR or wrong passkey on `.ufmenc`:** Must fail fast with a clear wrong-password/passkey message without deleting source files or leaving corrupt output behind.
- **Corrupt / truncated archive or `.ufmenc` file:** Must detect integrity failure cleanly and remove partial output files.
- **Insufficient disk space during encryption, decryption, or RAR extraction:** Must fail gracefully with an out-of-space error and clean up partial output files so storage is not left filled with unusable fragments.
- **SAF / SD card / USB OTG storage:** Both encryption/decryption and RAR extraction to/from SAF-backed storage must work reliably without excessive small-write stalls or URI permission failures.
- **Simultaneous / background execution & screen rotation:** Progress dialogs must remain responsive and not freeze the UI thread on large operations.

## Out of Scope
- **Vault encryption/decryption** (the separate encrypted Vault feature is explicitly excluded).
- **Creating (compressing into) RAR archives** (only browsing/listing and decompressing/extracting RAR archives is in scope).
- **Changing non-RAR archive formats** (ZIP, 7Z, TAR, GZ, BZ2, XZ, ZST) unless shared extraction infrastructure benefits incidentally without altering their behavior.
- **Redesigning the encryption options UI or archive browser UI** beyond any minor progress/error/TV-focus adjustments required to meet the requirements above.

## Success Criteria
- [ ] Encrypting and decrypting large files (e.g., 100 MB–1 GB) and folders of many files via the in-place **"Encrypt"** feature is dramatically faster than before, with smooth progress updates and no UI jank.
- [ ] Existing `.ufmenc` files created by prior versions of UFM decrypt cleanly without errors, and newly encrypted `.ufmenc` files fail authentication cleanly when given a wrong passkey or tampered data.
- [ ] Cancelling an in-progress encryption or decryption stops promptly mid-file, leaves no partial `.ufmenc` or output file behind, and never deletes the original file.
- [ ] Large RAR4 and RAR5 archives (including archives/entries >500 MB, >2 GB, and >4 GB) can be browsed and extracted reliably without OOM, crashes, or file corruption.
- [ ] Multi-volume/split RAR archives and password-protected RAR4/RAR5 archives browse and extract reliably (and show clear errors on missing volume or wrong password).
- [ ] Extracting a RAR containing a large single file shows continuous live progress (percentage, speed, ETA) throughout the entry and cancels promptly mid-file with full cleanup of partial output.
- [ ] Works consistently across Local and SAF storage, all browser modes (Standalone, Tabbed, Twin Window), Mobile and Android TV, and all store flavours (Google Play, Amazon, FOSS / F-Droid).
- [ ] Any touched Android TV dialogs/UI satisfy Focused (yellow highlight + dark text/icons), Selected/Checked (accent-tinted surface + 2dp accent border + white text), and Unfocused (frosted glass + crisp white text/icons) readability standards.
