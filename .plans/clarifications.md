# Clarifications: System-Wide HTTP/HTTPS Download Interception

## Status
Answers received — ready for `/plan` (and `/tasks` once `/plan` is approved)

## Questions and Answers

### UI and Layout
**Q1.** Where in the Download Manager should the "Intercept HTTP Downloads" enable/disable toggle be placed?
**A:** Compact glass toggle card directly on the Download Manager screen (below the Direct/Torrent cards on Mobile; in the left sidebar on TV), following `UFMStandard`.

**Q2.** The existing Direct Download dialog has a URL field and destination folder picker (auto-detecting the filename). How should intercepted links use it?
**A:** Reuse the existing Direct Download dialog as-is (pre-filled URL + destination folder; filename auto-detected). No separate filename input field is needed.

### Navigation and Entry Points
**Q3.** What label should appear in Android's system "Open with" and "Share" menus when HTTP download interception is enabled?
**A:** `"Download with UFM"` (distinct, clear action label in Open-With and Share sheets; localized via `strings.xml`).

### Error Handling
**Q4.** If a user shares text containing no valid HTTP/HTTPS URL to UFM while UFM was closed, how should it behave?
**A:** Show a toast error message and close back to the previous app if UFM was cold-launched for that share.

## Spec / Plan Impact
- **`spec.md` minor clarification (no rewrite required):** User Story 6 mentions verifying the filename; per **Q2**, the existing Direct Download dialog is reused as-is (pre-filled URL + destination folder with automatic filename detection, no new filename text field).
- **`plan.md`:** Not yet created for this feature. All four answers above will directly inform `/plan`:
  - Inline `UFMStandard` glass toggle card in both Mobile (`activity_download_manager.xml`) and TV (`activity_download_manager_tv.xml`) layouts.
  - Reuse existing `dialog_direct_download.xml` / `dialog_direct_download_tv.xml` as-is.
  - System chooser / Share target label set to `"Download with UFM"` (translatable string resource).
  - Invalid/missing HTTP(S) URL on cold-launched external share shows a toast and finishes the activity cleanly.

## Confirmed — Ready for Next Phase
All ambiguities have been resolved and recorded. Since `/plan` has not been run for this feature yet, proceed with `/plan` next, followed by `/tasks`.
