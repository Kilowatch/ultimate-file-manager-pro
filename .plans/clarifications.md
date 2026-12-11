# Clarifications: In-Place File & Folder Encryption with UFM Thumbnail and Passkey Management

## Status
Answers received — spec.md update recommended for A6 & A10 before `/plan` or `/tasks`.

## Questions and Answers

### File Format & Naming
**Q1.** What file extension should UFM-encrypted files use?
**A:** `.ufmenc` (e.g., `photo.jpg.ufmenc`, `Docs.zip.ufmenc`).

**Q2.** How should the original filename be preserved for decryption?
**A:** Store the original filename in the encrypted file header AND append `.ufmenc` to the filename.

### UI, Thumbnail & Entry Points
**Q3.** How should the UFM encrypted thumbnail/icon be integrated?
**A:** Create a dedicated UFM-branded encrypted icon shown in both list and grid views, and register it in `IconCustomizationManager` like other file-type icons.

**Q4.** In Toolbar Icons settings, how should Encrypt/Decrypt be toggled?
**A:** Single combined **Encrypt / Decrypt** toggle (following the same pattern as *Protect / Unprotect* and *Hide / Unhide*).

**Q5.** How should Network/Cloud browsers handle the Encrypt/Decrypt toolbar icon?
**A:** Hide/omit in Network & Cloud browsers (`NetworkBrowserActivity` / `NetworkBrowserFragment`), since this feature is scoped to Local & SAF storage only.

**Q6.** What should happen when the user single-taps a UFM-encrypted file?
**A:** Open the Decrypt passkey prompt and include an **Un-encrypt** checkbox/option (so the user can choose to permanently decrypt the file in-place and remove the `.ufmenc` file, or open/decrypt while keeping the encrypted file).

### Business Logic & Edge Cases
**Q7.** How should mixed selections (encrypted + unencrypted items) behave?
**A:** Allow **Encrypt** (skips already-encrypted items) and **Decrypt** (skips unencrypted items), showing a summary count of processed/skipped items.

**Q8.** When decrypting a Zip & Encrypt folder file, what should happen?
**A:** Automatically extract the decrypted archive back into the folder in the current directory and remove the intermediate `.zip` file.

### Passkey Rules & Settings
**Q9.** What passphrase validation rule should apply?
**A:** Minimum 4 characters.

**Q10.** When replacing or removing the saved passkey in Settings (under Security), should the current passkey be required first?
**A:** Yes — require entering the **current passkey** before replacing or removing it in Settings, AND clearly warn the user (on passkey creation, replacement, and removal) that UFM does not keep any record of the passkey and cannot recover encrypted data if the passkey is changed or lost.

### Implicit / Codebase-Confirmed Decisions
- **Settings Backup & Restore (`SettingsBackupManager`):** The Toolbar Icon visibility preference is included in settings backups, while the saved passkey itself is strictly excluded from backups (per NFR-03).
- **Settings Placement:** Passkey management lives under the **Security** section in Settings alongside App Lock / Vault.

## Spec / Plan Impact
The following answers refine `.plans/spec.md` and should be reflected in `spec.md` before proceeding to `/plan` or `/tasks`:
1. **FR-01 / FR-04 (File Format):** Specify `.ufmenc` extension with original filename stored in header, and register the UFM encrypted icon in icon customization.
2. **FR-06 (Single-Tap Decrypt & Un-encrypt Option):** Add the **Un-encrypt** checkbox/option on the single-tap decrypt passkey prompt (permanent in-place decryption vs keeping the encrypted file).
3. **FR-05 / FR-07 (Passkey Validation, Verification & No-Recovery Warning):** Specify the 4-character minimum passphrase length, requiring the current passkey to Replace/Remove in Settings, and displaying the explicit warning that UFM keeps no record of the passkey and cannot recover data if lost/changed.

## Confirmed — Ready for `/tasks` (pending spec.md sync)
All 10 clarification questions have been answered. Once `spec.md` is updated with the 3 items above, the specification is ready for `/plan` and `/tasks`.
