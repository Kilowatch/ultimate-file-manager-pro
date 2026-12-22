# Clarifications: FTPS / FTPES Support & FTP Listing Compatibility

## Status
Answers received — ready for /tasks

## Questions and Answers

### Error Handling and Loading States
**Q1.** When Test Connection on Plain FTP receives `534 Policy requires SSL`, what UI should appear?
**A:** Show an actionable error in `txtTestResult` advising the user to switch to FTPES (Explicit) or FTPS (Implicit).

### Data and State
**Q2.** What should happen to a pinned FTPS certificate fingerprint when the user changes a share's encryption mode (e.g. EXPLICIT to IMPLICIT or PLAIN)?
**A:** Clear the stored certificate fingerprint automatically when switching away from the previous TLS mode (forces re-TOFU).

### Business Logic and Edge Cases
**Q3.** Which directory listing strategy should be used for FTP/FTPS?
**A:** Prefer `MLSD` when the server advertises it via `FEAT`, falling back to `LIST` (without `-a`, then `-a`) if `MLSD` fails or is unsupported.

**Q4.** What minimum TLS protocol version should FTPS/FTPES enforce?
**A:** Prefer/require TLS 1.2 and TLS 1.3 only (no TLS 1.0/1.1 fallback).

### Navigation and Entry Points / Persistence
**Q5.** When a user taps "Trust & Remember" in the certificate dialog during browsing (`NetworkBrowserActivity` / `NetworkBrowserFragment`), how should trust be stored?
**A:** Persist the fingerprint immediately to the saved share profile (`VaultCrypto`-encrypted via `NetworkShareRepository`) and auto-retry loading the directory.

## Spec / Plan Impact
No changes to [spec.md](file:///F:/Share/UFM/.plans/spec.md) or [plan.md](file:///F:/Share/UFM/.plans/plan.md) are required — all five answers confirm or tighten the existing design:
- **Q1** confirms `txtTestResult` inline error guidance (`R.string.ftp_error_tls_required`).
- **Q2** specifies clearing `testedHostKeyFingerprint` in `NetworkShareEditActivity` whenever the user switches FTP encryption mode.
- **Q3** confirms `MLSD` → `LIST` (without `-a`) → `LIST -a` order in `FtpShareClient.listFiles()`.
- **Q4** specifies restricting enabled protocols on `UfmFtpsClient` to `TLSv1.2` / `TLSv1.3` (intersected with supported protocols).
- **Q5** confirms immediate `NetworkShareRepository` persistence + auto-retry in both `NetworkBrowserActivity` and `NetworkBrowserFragment`.

## Confirmed — Ready for /tasks
All questions are answered and no plan changes are outstanding. Proceed to `/tasks`.
