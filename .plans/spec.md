# Specification: In-Place File & Folder Encryption with UFM Thumbnail and Passkey Management

## Overview
Users need a fast, direct way to encrypt and decrypt individual files, multiple selected files, or entire folders directly in-place within their current directory, without having to move items into a separate Vault. Files encrypted by UFM will display a dedicated UFM encrypted thumbnail so they are immediately identifiable, and users will be able to set, securely store, replace, or remove their encryption passkey in Settings, while toggling the Encrypt/Decrypt action visibility alongside all other long-press toolbar icons.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** Standalone, Tabbed, and Twin Window (Local & SAF storage)

## User Stories
- As a power user, I want to select a file, multiple files, or a folder and encrypt them in-place so that my sensitive data is protected right where it lives.
- As a user encrypting a folder, I want to choose between zipping the folder first and encrypting it into a single file, or encrypting every file inside the folder individually while preserving the folder structure.
- As a user, I want files encrypted by UFM to show a distinct UFM encrypted thumbnail/icon in file lists and grids so I can tell at a glance that they were encrypted by UFM.
- As a user, I want to set a passphrase once and have UFM securely remember it for future encryption operations, while still prompting me to confirm or enter a passkey when decrypting.
- As a user, I want to manage my saved passkey in Settings (set, replace, or remove it) so I stay in full control of my credentials.
- As a user, I want to show or hide the Encrypt/Decrypt tool in the Toolbar Icons settings and Quick Action bar just like all other long-press selection toolbar icons.
- As an Android TV user, I want all encryption/decryption dialogs, folder-mode options, passkey prompts, and Settings controls to be fully D-pad navigable with clear focus, selected/checked, and unfocused states.

## Functional Requirements
- **FR-01 (In-Place Encryption):** Users can select a single file, multiple files, or a folder (or mixed selection) in Local or SAF storage and trigger **Encrypt** from the selection Tools menu or Floating Quick Action Bar. Encrypted output is created in-place in the current directory using the `.ufmenc` extension (e.g., `photo.jpg.ufmenc`, `Docs.zip.ufmenc`), with the original filename stored inside the encrypted header. Mixed selections allow Encrypt (skipping already-encrypted items) and Decrypt (skipping unencrypted items) with a summary count.
- **FR-02 (Folder Encryption Mode Choice):** When the selection includes one or more folders, UFM must ask the user how to encrypt the folder:
  1. **Zip & Encrypt:** Compress the folder into an archive and encrypt it into a single UFM-encrypted file.
  2. **Encrypt All Files Individually:** Traverse the folder and encrypt each file inside it individually while preserving the original folder hierarchy.
- **FR-03 (Original File Handling):** After each file or folder is successfully encrypted and verified, UFM deletes the original unencrypted source by default, with an optional toggle or confirmation in the encrypt prompt allowing the user to keep the original if desired. If encryption fails or is cancelled, originals must never be deleted.
- **FR-04 (UFM Encrypted Thumbnail):** Files encrypted by UFM (`.ufmenc`) must display a dedicated, custom UFM-branded encrypted thumbnail/icon in file browser lists and grids (on both Mobile and Android TV), registered in icon customization so users can immediately distinguish UFM-encrypted files from ordinary files or unknown formats.
- **FR-05 (Passkey Setup & Secure Storage):**
  - Passphrases must be at least 4 characters long.
  - If no passkey is currently saved when the user initiates encryption, UFM prompts the user to create and confirm a passphrase, with an explicit warning that UFM keeps no record of the passkey and cannot recover encrypted data if the passkey is lost or changed.
  - Once set, UFM securely remembers the passkey on-device so subsequent encryption actions can proceed without re-entering it (while optionally allowing the user to review/confirm).
- **FR-06 (Decryption Flow):**
  - Users can decrypt `.ufmenc` files via a **Decrypt** action in the selection Tools menu / Floating Quick Action Bar, or by single-tapping a `.ufmenc` file.
  - Decryption must **always prompt** the user to confirm or enter the passkey, even when a passkey is already saved (offering quick confirmation of the saved passkey when present, or allowing manual entry of a different passkey—for example, if the file was encrypted with a previous passkey).
  - On single-tap open of a `.ufmenc` file, the passkey prompt includes an **Un-encrypt** checkbox/option allowing the user to choose between permanently decrypting the file in-place (removing `.ufmenc`) or opening/viewing while keeping the encrypted `.ufmenc` file.
  - Upon successful permanent decryption, the original file (using the original filename from the header) is restored in-place and `.ufmenc` is removed; for **Zip & Encrypt** folder archives, UFM automatically extracts the decrypted archive back into the folder in the current directory and removes the intermediate `.zip` file.
- **FR-07 (Settings Passkey Management):** In Settings (under the Security section alongside App Lock / Vault), provide a dedicated passkey management option where the user can:
  - See whether a passkey is currently saved.
  - **Set** a passkey (if none is saved), with the no-recovery warning.
  - **Replace** the current passkey with a new one (requiring entry of the current passkey first, plus confirmation and the no-recovery warning).
  - **Remove** the currently saved passkey (requiring entry of the current passkey first, plus confirmation and the no-recovery warning).
- **FR-08 (Toolbar Icons & Quick Action Synchronization):**
  - Add a single combined **Encrypt / Decrypt** toggle to the Toolbar Icons settings (following the same pattern as *Protect / Unprotect* and *Hide / Unhide*) so users can show or hide it in the selection Tools menu and assign it to the Floating Quick Action Bar.
  - Synchronize the action across all Local & SAF browser containers: Standalone, Tabbed Mode, and Twin Window Mode. Hide/omit the action in Network & Cloud browsers since this feature is scoped to Local & SAF storage only.
  - Contextually display Encrypt for unencrypted selections, Decrypt for `.ufmenc` selections, and allow both on mixed selections (skipping non-applicable items with a summary count).
- **FR-09 (Android TV D-pad & Readability Compliance):**
  - All new and updated dialogs (passkey setup, folder mode choice, decrypt passkey prompt, Settings passkey management, Toolbar Icons toggle) must follow the Android TV Focus & Button Readability Standard:
    - **Focused State:** Standard yellow focus background highlight (respecting active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
    - **Selected / Checked State (Unfocused):** Visible accent-tinted surface and 2dp bright accent border with crisp white text (respecting Colorblind Palette) so active choices (e.g., folder encryption mode, keep/delete toggle) are unmistakable even when unfocused.
    - **Unfocused State:** Visible frosted glass surface/outline with bright primary (white) text and icons—never low-contrast dark/grey text on a transparent dark background.

## Non-Functional Requirements
- **NFR-01 (Cryptographic Integrity & Safety):** Encryption must use authenticated encryption so tampered files or wrong passkeys are reliably detected and rejected before any partial output replaces original files.
- **NFR-02 (Large File & Folder Performance):** Encryption and decryption must run asynchronously with progress feedback (and cancellation support) without blocking the UI thread or causing ANRs on large files or deep folders.
- **NFR-03 (Secure Credential Storage):** The remembered passkey must be stored securely using platform-appropriate encrypted storage and never logged, exported in plaintext backups, or exposed in crash reports.
- **NFR-04 (Accessibility & Localization):** All new UI strings must be added to English resources with clear content descriptions for accessibility/TalkBack and D-pad navigation.

## Edge Cases & Error States
- **Wrong Passkey on Decrypt:** Display a clear error message indicating the passkey is incorrect and allow the user to retry without corrupting or deleting the encrypted file.
- **Corrupted or Truncated Encrypted File:** Detect integrity failure, abort decryption cleanly, and remove any incomplete temporary output.
- **Insufficient Storage Space:** Check or handle out-of-space errors gracefully during encryption/zipping/decryption, preserving original files untouched.
- **Mixed Selection (Encrypted + Unencrypted Items):** Clearly handle or separate items (e.g., skip already-encrypted items when encrypting, or show only applicable actions / warn user).
- **Name Collision on Encrypt/Decrypt:** If an output filename already exists in the directory, handle collision safely (prompt to overwrite, rename, or skip) rather than silently overwriting user data.
- **Already-Encrypted Files After Passkey Replacement:** Replacing the saved passkey in Settings must not prevent the user from decrypting older files—because decrypt always prompts to confirm or enter a passkey, the user can type the older passkey to decrypt them.
- **SAF Permission / Read-Only Storage:** Handle SAF write/delete failures gracefully with an informative error message.
- **Cancellation Mid-Operation:** If cancelled mid-file or mid-folder, clean up any half-written output file and preserve all remaining original files.

## Out of Scope
- Network and Cloud storage (SMB, FTP, WebDAV, rclone) encryption/decryption.
- Changes to the existing separate Vault feature's behavior or vault database format.
- Biometric-only unlock (passkey is passphrase-based; biometric gating may be considered separately).

## Success Criteria
- [ ] User can select a file, multiple files, or a folder in Standalone, Tabbed, and Twin Window Local/SAF browsers and encrypt them in-place.
- [ ] Encrypting a folder prompts the user to choose between "Zip & Encrypt" and "Encrypt All Files Individually".
- [ ] Original files/folders are deleted by default only after successful, verified encryption (unless the user opts to keep them).
- [ ] UFM-encrypted files display a distinct UFM encrypted thumbnail/icon on both Mobile and Android TV.
- [ ] Passphrase is set on first use if not saved, securely remembered for subsequent encryptions, and can be replaced or removed in Settings.
- [ ] Decrypting always prompts to confirm or enter the passkey, and supports entering a different passkey for files encrypted with an older passphrase.
- [ ] Encrypt/Decrypt appears in Toolbar Icons settings with show/hide and Quick Action bar support matching all other long-press toolbar icons.
- [ ] All Android TV dialogs and Settings entries meet Focused, Selected/Checked, and Unfocused readability standards.
