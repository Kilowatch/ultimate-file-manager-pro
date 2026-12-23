# Clarifications: Custom Per-Folder Icons

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** Which display mode should be pre-selected when opening "Change Folder Icon" for a folder that has no custom icon yet?
**A:** Centered Inside Folder (matching `images/a.jpeg`).

**Q2.** In "Overlay at Bottom-Right" mode, how should the bottom-right custom icon badge be framed?
**A:** Rounded square preserving transparency with a subtle backing pill/border for contrast.

### Business Logic and Edge Cases
**Q3.** Should users be able to switch display modes on an existing custom icon without re-picking, and should this work on read-only network shares?
**A:** Yes — allow changing mode immediately without re-picking an image, and allow on read-only network shares (since icons are stored locally inside UFM and never written to the remote share).

### Navigation and Entry Points
**Q4.** Since "Change Folder Icon" only appears inside Tools (never on the Quick Action Bar), how should Toolbar Icons settings handle it?
**A:** Keep an on/off toggle in Toolbar Icons settings (controls Tools menu visibility only; NOT pinnable to the Quick Action Bar).

### TV-Specific
**Q5.** On Android TV, when a folder with Overlay or Centered custom icon receives yellow D-pad focus, how should it render?
**A:** Tint the base folder silhouette dark (`focusFillText`) on yellow TV focus while keeping the custom image/card crisp and untinted.

## Spec / Plan Impact
No conflicts or breaking changes to `spec.md` or `plan.md`. These confirmed details lock in the exact implementation choices for:
- Default selected mode in `FolderIconDialogHelper` (`FolderIconMode.CENTERED_CARD`).
- Rounded-square badge framing in `CustomFolderIconManager.composeBitmap(...)` for `OVERLAY_BOTTOM_RIGHT`.
- Mode-only updates via `CustomFolderIconManager.updateMode(...)` without re-picking an image, and no `!share.readOnly` gate in Network browsers.
- `ToolbarIconsActivity` toggle in `getSections()` only (not added to `FloatingQuickActionBar` / Quick Bar pin list).
- TV focus re-composition using `ColorblindPalette.focusFillText(ctx)` for the base folder silhouette in `OVERLAY_BOTTOM_RIGHT` and `CENTERED_CARD` while keeping the custom image untinted (and skipping tinting completely for `REPLACE`).

## Confirmed — Ready for `/tasks`
All clarification questions are answered and no spec or plan revisions are outstanding.
