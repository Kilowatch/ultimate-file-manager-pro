# Clarifications: Android TV Image Viewer Full-Screen UX & Video Thumbnail Title Reliability

## Status
Answers received — **synced across `spec.md`, `plan.md`, and `tasks.md` (ready for `/implement`)**.

## Questions and Answers

### Navigation and Entry Points
**Q1.** When opening an image in UFM Viewer on Android TV, what should the initial state be?
**A:** Show header and controls briefly on open, then auto-hide after the configured timeout (`ControlsTimeoutManager.loadDurationMs(context)`).

**Q2.** How should clean-screen zoom (without a persistent magnifying-glass icon) be triggered on TV?
**A:** Pressing the **Zoom** icon in the overlay controls immediately hides all controls (clean full screen, no persistent magnifying-glass icon) and enters **Zoom Mode**: **Up / Down** zooms in and out, **OK / Center** keeps the current zoom level and switches into **Pan Mode** (and pressing **OK** in Pan Mode switches back to **Zoom Mode** to adjust zoom again). **Back** exits Zoom/Pan mode and resets scale to normal fit.

**Q3.** When zoomed in on TV and pressing D-pad Left/Right past the edge of the image, what should happen?
**A:** Follow a clean 3-mode state machine (`NORMAL`, `ZOOM`, `PAN`) with zero persistent icons:
- **`NORMAL` (clean full screen, default fit):** **Left / Right** flips to the previous / next image; **OK / Center / Menu** reveals overlay controls; **Back** exits viewer.
- **`ZOOM` (clean full screen, no icons):** **Up** zooms in, **Down** zooms out; **OK / Center** locks the zoom level and switches to **`PAN`** mode; **Left / Right** do not flip images; **Back** resets zoom to normal fit and returns to **`NORMAL`**.
- **`PAN` (clean full screen, no icons):** **Left / Right / Up / Down** strictly pan within clamped image bounds (never flipping images); **OK / Center** keeps the zoom level and switches back to **`ZOOM`** mode; **Back** goes back to **`ZOOM`** mode (keeping the current zoom level).
- Show a brief, transient auto-fading hint pill when entering `ZOOM` or `PAN` mode (no persistent magnifying-glass icon).

### TV Grid Titles
**Q4.** What scope should the TV video thumbnail title fix cover?
**A:** Both **Local** (`FileAdapter`) and **Network/Cloud** (`NetworkFileAdapter`) TV grid views; use safe multi-line wrapping on TV grid items while keeping marquee option on TV list views.

## Spec / Plan Impact
Two answers differ from the current drafts of `.plans/spec.md` and `.plans/plan.md` and should be synced before running `/tasks`:

1. **A1 (Initial state on open):**
   - `spec.md` **FR-03** currently says opening an image on TV should start in clean full-screen mode. **Update to:** Show header and overlay controls briefly on open, then auto-hide cleanly after the configured timeout (`ControlsTimeoutManager`).
   - `plan.md` `ImageViewerActivity.setupTvControls()` currently says start hidden immediately. **Update to:** Call `showControls()` + `resetHideTimer()` on open so controls display briefly and auto-hide into clean full-screen mode.
2. **A3 (Zoom/pan mode & edge behavior):**
   - `spec.md` **FR-10** and **FR-11** currently leave edge behavior open. **Update to:** When zoomed in, D-pad **Left/Right/Up/Down** strictly pan clamped to image edges (no image flipping while zoomed). Show a brief, transient zoom/pan mode indicator (e.g., auto-fading hint or toast — **never** a persistent magnifying-glass icon) instructing that **Back** exits zoom mode. Once **Back** resets zoom to normal fit, **Left/Right** resumes flipping between images.
   - `plan.md` `TvImageKeyPolicy.resolveKeyAction(...)` simplifies: remove `canPanTowardLeftEdge` / `canPanTowardRightEdge` edge-flip handoff; when `isZoomedIn == true`, `LEFT`/`RIGHT`/`UP`/`DOWN` always map to `PAN_LEFT`/`PAN_RIGHT`/`PAN_UP`/`PAN_DOWN` (and `UP` can still zoom in further when not panning, or `ZOOM_IN` when at default fit). Add a translatable string resource for the transient zoom/pan mode indicator (and note `python -u translate_strings.py verify` as the final implementation task).

## Confirmed — Pending Spec/Plan Sync
All 4 questions are answered. Once `spec.md` and `plan.md` are updated with the two adjustments above, the project is ready for `/tasks`.
