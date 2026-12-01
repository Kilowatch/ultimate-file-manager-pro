# Clarifications: Full Adobe DNG & Camera RAW Image Parity

## Status
Answers received — ready for `/plan` / `/tasks` (with minor FR-11 UX refinement noted below)

## Questions and Answers

### Data & Format Scope
**Q1.** Canonical RAW Extension Set: Unify all RAW checks across the app onto a single canonical `RAW_EXTENSIONS` set (combining `dng, cr2, cr3, crw, nef, nrw, arw, srf, sr2, raf, rw2, orf, pef, ptx, srw, x3f, erf, kdc, dcr, k25, mrw, mos, mef, 3fr, rwl, iiq, raw`)?
**A:** Yes — unify onto one canonical 27-extension `RAW_EXTENSIONS` set everywhere in the app.

**Q2.** DLNA Media Server MIME Types: How should non-DNG camera RAW formats be advertised by the DLNA server?
**A:** Add `image/x-adobe-dng` for `.dng`, vendor MIME types for common RAWs (`cr2`, `cr3`, `nef`, `arw`, `orf`, `rw2`, `raf`, `pef`, `srw`), and `image/x-raw` for remaining RAWs.

### UI & Error States
**Q3.** EXIF Tools UI for Read-Only RAW Files: How should Strip EXIF and Remove GPS appear when inspecting a single `.dng` or camera RAW file?
**A:** Visually disable Strip EXIF / Remove GPS buttons and show an inline read-only banner on the EXIF Tools screen.

**Q4.** Edit/Crop Save Notice: Should Image Viewer and Slideshow show a dedicated RAW read-only notice when saving an edited RAW as `*_edited.jpg`?
**A:** Yes — show a dedicated RAW notice (e.g., *"RAW files are read-only — saved edited copy as %1$s"*) in both `ImageViewerActivity` and `SlideShowActivity`.

### Build, Native Footprint & Flavours
**Q5.** Native Decoder Footprint & Flavours: Native RAW decoding adds ~1 MB per ABI across all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) with FOSS-compatible licensing. Include in all flavors?
**A:** Yes — include native RAW decoding in all flavors (Google, Amazon, FOSS) and all 4 ABIs (~1 MB/ABI).

### Testing & Acceptance
**Q6.** Verification Scope: What level of verification should be required for sign-off?
**A:** Automated JVM unit tests + release/licensee/16KB/R8 (>80%) build checks + manual Mobile & TV verification checklist, plus verify against the user-provided sample DNG file at `F:\Share\UFM\images\sample1.dng`.

## Spec / Plan Impact
- **FR-11 in [.plans/spec.md](file:///F:/Share/UFM/.plans/spec.md):** Clarified concrete single-file EXIF Tools UI behavior — when inspecting a `.dng` or camera RAW file, the **Strip EXIF** and **Remove GPS** buttons must be **visually disabled** and accompanied by an **inline read-only banner** (in addition to backend/service guards and batch-mode graceful skipping). Note: both mobile and TV layouts of `ExifToolsActivity` should display the inline read-only banner cleanly.
- **FR-17 / FR-18 in [.plans/spec.md](file:///F:/Share/UFM/.plans/spec.md):** Confirmed the exact 27-extension canonical `RAW_EXTENSIONS` set and DLNA MIME mapping (`image/x-adobe-dng` + vendor RAW MIME types + `image/x-raw` fallback).
- **Testing & Sample Asset:** `F:\Share\UFM\images\sample1.dng` is available in the workspace for real-world header, preview extraction, dimension probing, and decode verification.
- **Note on `.plans/plan.md`:** `.plans/plan.md` currently holds the previous feature's plan (Empty Folder Cleaner); running `/plan` next will generate the full DNG & Camera RAW implementation plan incorporating `.plans/dng.md`, `.plans/spec.md`, and `.plans/clarifications.md`.

## Confirmed — Ready for Next Phase
All 6 clarifying questions have been answered and recorded. Let me know if you want FR-11 in `.plans/spec.md` updated to explicitly mention the disabled buttons + inline read-only banner, or proceed directly with `/plan` (or `/tasks`).
