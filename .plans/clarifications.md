# Clarifications: Tools Hub with Search Bar & Media/Document Tool Suite (Issue #98)

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### Data and State
**Q1.** Which pre-bundled offline OCR language data should be included for Tesseract (Searchable PDF & Copy Text from Image)?
**A:** English only (`eng.traineddata`, ~4 MB) — fast, compact, covers Latin text.

### Navigation and Entry Points
**Q2.** When a user taps a tool on the Tools Hub (without pre-selected files from the File Browser), how should input file selection work?
**A:** Open the tool screen first with an "Add Files" button using UFM's built-in file picker (works across Local, SAF, Network/Cloud, Mobile & TV). Existing tool Activities (`ImageCompressActivity`, `ExifToolsActivity`, `GifCreatorActivity`) will also support launching without pre-selected files by showing an "Add Files" action (or prompting UFM's built-in picker) instead of finishing immediately.

### UI and Layout
**Q3.** Should the Tools Hub include a "Recently Used" quick row and a "Utilities" section alongside the 4 Issue #98 categories?
**A:** Yes — include both a "Recently Used" quick row (hidden until at least 1 tool is used, persisted in `tools_hub_prefs` and registered in `SettingsBackupManager.kt`) and a "Utilities" section for other existing UFM tools.

### Business Logic and Edge Cases
**Q4.** Should all 36 tools be free for all users?
**A:** Yes — 100% free for all users across all flavours (Google Play, Amazon Appstore, and FOSS), matching UFM's Tip Jar model.

### Execution & Delivery
**Q5.** How should `/tasks` and `/implement` structure execution across the 5 phases?
**A:** Generate all 5 phases (all 36 tools) in one single `tasks.md` and implement continuously.

## Spec / Plan Impact
- **No invalidations** to [spec.md](file:///F:/Share/UFM/.plans/spec.md) or [plan.md](file:///F:/Share/UFM/.plans/plan.md).
- **Clarified detail for `/tasks` & `/implement`:**
  1. `ImageCompressActivity`, `ExifToolsActivity`, and `GifCreatorActivity` must gracefully support launching with empty `EXTRA_FILE_PATHS` (showing an "Add Files" button backed by UFM's built-in file picker) so users can open them directly from the Tools Hub before selecting files.
  2. `tasks.md` will contain all 5 phases (Phase 1 through Phase 5 — all 36 Issue #98 tools + Hub + Legal/Licensee + Translation verification) in a single ordered task list.

## Confirmed — Ready for `/tasks`
All 5 clarifying questions are answered and aligned with [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [plan.md](file:///F:/Share/UFM/.plans/plan.md). No spec or plan rewrites are required. Proceed to `/tasks`.
