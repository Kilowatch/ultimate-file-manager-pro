# Clarifications: Custom Canvas Home Screen (Mobile-Only)

## Status
Answers received — ready for `/tasks`.

## Questions and Answers

### UI and Layout
**Q1.** Dock overlap: If a tile is in the bottom dock, should Custom Canvas still let users place it as a card?
**A:** Show whatever the user explicitly places on Custom Canvas (do **NOT** auto-hide docked tiles; bypass `shouldHideDocked` when `viewMode == CUSTOM_CANVAS`).

**Q2.** Header toolbar: While Custom Canvas is active, how should `StorageBrowserActivity`'s existing Grid/List toggle and tile-color toolbar icons behave?
**A:** Hide/replace the Grid/List toggle and legacy tile-color toolbar icons with **Edit (pencil)** and **Share Layout** icons while `CUSTOM_CANVAS` is active. (Users switch view modes via Settings / Main Menu View Mode.)

### Navigation and Entry Points
**Q3.** Gesture: What should long-pressing a card in View Mode do (in addition to long-press on empty canvas space)?
**A:** Long-press on a card enters **Edit Mode** with that specific card immediately selected for move, resize, style override, or removal.

### Data and State
**Q4.** Presets sheet scope: File-only export/import or also local saved preset slots?
**A:** Export / Import `.ufmcanvas` files + **"Reset to Default Layout"** only in v1 (keep it lean; no local multi-preset manager).

**Q5.** Preset file format: Plaintext JSON or optional password protection?
**A:** Plaintext JSON `.ufmcanvas` (strictly redacted of all Vault, credential, `.ufmenc`, `saf://`, and virtual network/cloud paths; easy for users to inspect and share).

### Performance & Error Handling
**Q6.** Storage Analyzer Bar on non-indexed volumes: How should category segments load?
**A:** Only show the segmented category breakdown when the **Room storage index** already exists for that volume; otherwise show a clean, instant `StatFs` **used / free** bar only (no background filesystem walk on the Home screen).

## Spec / Plan Impact
- **`plan.md` updated:**
  - `STORAGE_BAR` (`CustomCanvasCardBinder` / `StorageAnalyzerEngine`): removed async non-indexed filesystem walk fallback; uses Room index categories when available, else instant `StatFs` used/free bar only.
  - `StorageBrowserActivity`: explicitly bypass `shouldHideDocked` when `viewMode == CUSTOM_CANVAS`, hide Grid/List toggle + tile-color toolbar icons while showing Edit (pencil) + Share Layout, and wire card long-press to enter Edit Mode with that card selected.
  - `CanvasPresetsSheet`: scoped strictly to Export `.ufmcanvas`, Import `.ufmcanvas` (with preview + Undo), and Reset to Default Layout.
- **`spec.md`:** No conflicting changes required — all answers refine existing requirements cleanly.

## Confirmed — Ready for /tasks
All 6 clarification questions are answered and `plan.md` has been aligned. Proceed with **`/tasks`**.
