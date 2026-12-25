# Clarifications: Fast File/Folder Encryption & Large RAR Decompression Fixes

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### Business Logic and Edge Cases
**Q1.** For multi-file batch encryption ("Encrypt Individually" or selecting multiple files), how should PBKDF2 key derivation behave?
**A:** Derive PBKDF2 (260,000 iterations) once per batch using a fresh random 16-byte salt shared across files in that batch, with each file generating its own fresh random 96-bit `baseNonce` and binding its full `UFMENC1\0` header in GCM AAD (zeroing key material on batch completion).

**Q2.** For folder "Zip & Encrypt", which compression strategy should be used?
**A:** Hybrid single-pass streaming: use `STORED` (no compression) for already-compressed media/archives (`.jpg`, `.mp4`, `.mkv`, `.zip`, `.rar`, `.7z`, `.png`, `.webp`, `.mp3`, `.aac`, `.pdf`, `.apk`, etc.) and `Deflater.BEST_SPEED` (level 1) for compressible files (text, docs, logs, etc.), streamed directly into the `.ufmenc` output with zero temp `.zip` file.

**Q3.** How should multi-volume/split RAR archives behave when extracted from Network/Cloud storage?
**A:** Keep Network/Cloud extraction single-volume and show a clear error message if a split RAR requires missing sibling volumes. Full multi-volume/split RAR discovery and extraction is supported on Local and SAF storage.

### Dependencies and Build
**Q4.** Confirm replacing `junrar` with `nwaples/rardecode/v2` (BSD 2-Clause) inside the unified 16 KB-aligned `rclone.aar`?
**A:** Confirmed — add `rclone.wrapper/rarclient` (`github.com/nwaples/rardecode/v2` v2.4.6, BSD 2-Clause) to `rclone.aar` via `build_rclone_aar.py`, remove `junrar` completely (including its blanket R8 keep rule), and update `LicensesActivity.kt`, `strings_policy.xml`, `WEBSITE/UFMTerms.html`, `WEBSITE/UFMPrivacyPolicy.html`, and `URL/UFMTerms.html`.

### UI and Layout
**Q5.** Should the in-place encryption/decryption progress dialog keep its existing layout or add live speed/bytes text?
**A:** Keep the existing Mobile and TV crypto progress dialog layouts (`dialog_ufm_crypto_progress.xml` and `dialog_ufm_crypto_progress_tv.xml`) as-is, with smooth throttled progress updates and no new UI widgets.

## Spec / Plan Impact
- All 5 answers confirm the design in [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [plan.md](file:///F:/Share/UFM/.plans/plan.md) with zero breaking changes or re-planning required.
- Note for `/tasks`: No layout XML edits are needed for `dialog_ufm_crypto_progress*.xml`; keep `NetworkBrowserActivity` / `NetworkBrowserFragment` single-volume RAR extraction with clear missing-volume error surfacing.

## Confirmed — Ready for /tasks
All questions have been answered and no spec or plan changes are outstanding. Proceed with `/tasks`.
