# Clarifications: Phone-to-TV Connection Status Synchronization & File Transfer Integrity

## Status
Answers received — ready for spec update (if desired) and `/plan` (then `/tasks`).

## Questions and Answers

### UI and Layout / Strings
**Q1.** On the Device Pairing screen (TV & Mobile), the existing button shows "Disconnect" (green icon) when connected and "Connect" (red icon) when disconnected. How should the connected state be displayed?
**A:** Keep the existing **Disconnect** button + green icon when connected (and **Connect** + red icon when disconnected), and add a clear **"Connected"** status text next to the IP address.

### Data and State / Business Logic
**Q2.** On the TV side, how should a paired phone's connected status be determined (since phones connect as clients and do not always run a background server)?
**A:** Once paired on Android TV, the connection is kept live in the background even when UFM's UI is closed (until manually disconnected on either side). Therefore, a paired phone that has not been manually disconnected must remain shown as connected on the TV — the TV must not falsely flip it to disconnected by probing a server port on the phone.

### Business Logic and Edge Cases (Storage & Integrity)
**Q3.** What level of runtime transfer integrity verification should be enforced on Phone-to-TV copy/move operations?
**A:** **Do not use temporary files on Android TV**, because TV devices have very limited storage (avoiding 2× space usage). Stream directly to the destination file, enforce exact byte-length verification on both upload and download, and delete the incomplete destination file if a transfer fails or is truncated (never deleting the source on a failed Move).

### Error Handling and Security
**Q4.** How should security checks behave if a certificate fingerprint or auth token mismatch occurs during a transfer?
**A:** Keep strict certificate pinning and Bearer token authentication intact. Auto-retry on transient network drops (with IP rediscovery), and surface a clear error with re-pair guidance if authentication or certificate verification fails — never silently bypass security or leave a partial/corrupted file behind.

## Spec / Plan Impact
The following confirmed answers refine [spec.md](file:///F:/Share/UFM/.plans/spec.md) and should be reflected in `spec.md` (and carried into `/plan`):
1. **FR-01 (TV Button & Status Label):** Keep the existing **Disconnect** (connected, green icon) / **Connect** (disconnected, red icon) button text on the Device Pairing screen, and display a clear **"Connected"** status label next to the IP when connected (adding a new localized string if needed, followed by `python -u translate_strings.py verify`).
2. **FR-01 / FR-02 (Always-Live TV Pairing Session):** Explicitly state that once paired on Android TV, the connection stays live in the background even when UFM's UI is closed until manually disconnected, and the TV must not falsely mark paired phone clients as disconnected due to unreachable phone server ports.
3. **FR-06 / NFR-04 (No Temp Files on Low-Storage TVs):** Explicitly forbid temporary/duplicate staging files on Android TV during transfers so copying large files never requires 2× free storage; stream directly to the destination with exact byte-length verification and clean up incomplete files on failure.

*(Note: `.plans/plan.md` has not yet been written for this feature, so these clarifications will feed directly into `/plan`.)*

## Confirmed — Ready for Next Phase
All clarification questions have been answered. After confirming whether to update `spec.md` with the 3 refinements above, proceed to `/plan` (and then `/tasks`).
