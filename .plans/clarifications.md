# Clarifications: Image Viewer Flash Fix & Custom Folder Icon Color Preservation

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** What window transition style should `ImageViewerActivity` use when opening and closing?
**A:** Short, clean dark fade-in/out (~120ms) over the `#FF0D0D1A` backdrop.

### TV-Specific
**Q2.** On Android TV focus (yellow highlight), how should badged folders render when the global folder icon is a full-color custom bitmap?
**A:** Keep full-color custom folder bitmaps untinted on TV focus (matching plain custom-bitmap folders), and apply dark focus tint to tintable vector folder icons.

### Scope — Additional Raw `ic_folder` Usages
**Q3.** Should we keep the folder icon fix scoped strictly to browsers and the folder icon dialog, or also update two minor dialog icons (`FilePropertiesBottomSheet` and `SearchActivity`)?
**A:** Include both: fix all file browsers (Local/Network, Standalone/Tabbed/Twin Window) and the folder icon customization dialog, **and** also update the raw `ic_folder` usages in `FilePropertiesBottomSheet` and `SearchActivity` dialogs to use `IconCustomizationManager.applyFolderIcon(...)`.

## Spec / Plan Impact
- **Q1:** Confirmed `@style/UFM.ImageViewer.WindowAnimation` will use a ~120ms fade-in/fade-out animation over the `#FF0D0D1A` window background. Plan updated accordingly.
- **Q2:** Matches `plan.md` (`drawStandardFolder` keeps `FolderBaseIcon.CustomBitmap` untinted and applies `tintColor` / `focusTint` only to tintable `BuiltinDrawable` vectors). No plan change required.
- **Q3:** Added `FilePropertiesBottomSheet.kt` (line 747) and `SearchActivity.kt` (line 1011) to `plan.md` so those raw `R.drawable.ic_folder` calls also respect `IconCustomizationManager.applyFolderIcon(...)`.

## Confirmed — Ready for `/tasks`
All questions are answered and `plan.md` has been updated to match. No open ambiguities remain; ready to proceed to `/tasks`.
