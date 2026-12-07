# Clarifications: Image Viewer, Image Editor & File Actions Improvements

## Status
Answers received — ready for `/plan` (and `/tasks` once plan is approved)

## Questions and Answers

### Viewer Scope & Layout Redesign

**Q1.** Should all viewer/editor fixes & features (Bug 1 pan lock + paging handoff, Feature 1 double-tap zoom, Feature 2 Image Info, Feature 4 Save Prompt, Bug 2 HEIC handling, Feature 3 Text annotation) apply to both UFM Viewer and UFM Slideshow, or only UFM Viewer?
**A:** Both UFM Viewer and UFM Slideshow — share gesture handling, Image Info, Save Prompt, HEIC handling, and Text annotation across both screens.

**Q2.** Which buttons should be on UFM Viewer's redesigned top header and bottom action bar (adapting UFM Slideshow's button layout without Slideshow-specific controls)?
**A:**
- **Top Header:** Back, Title/Info, Info button, 3-dot (⋮) More button
- **Bottom Action Bar:** Rotate Left, Rotate Right, Draw, Crop, Text, Save
- *(Rename, Delete, Share, Convert to PDF, Transfer, and all other file actions are reached via the 3-dot menu / Tools.)*

**Q3.** Should UFM Viewer support horizontal swipe paging between sibling images in the same folder?
**A:** Yes — add horizontal swipe paging through sibling images in the same folder.

---

### Three-Dot (⋮) Overflow Menu & "Tools" Sheet

**Q4.** Which top-level items should appear inside UFM Viewer's three-dot (⋮) overflow menu alongside Tools?
**A:** Compact menu: **Info**, **Share**, **Convert to PDF**, and **Tools** (with Rename, Delete, Transfer, and all other file actions inside **Tools**).

**Q5.** Where should the three-dot (⋮) overflow menu be added?
**A:** UFM Viewer (and UFM Slideshow) only — keep File Browser / Gallery grid cards clean with existing long-press.

**Q6.** On Android TV, how should selecting "Tools" from the three-dot menu be presented?
**A:** Reuse the existing `TvSelectionActionDrawer` (consistent with TV File Browser Tools).

---

### Image Info / Metadata View (Feature 2)

**Q7.** How should GPS coordinates and EXIF Tools be handled in the Image Info sheet/dialog?
**A:** Tap-to-copy GPS coordinates + **"Open in Maps"** action when GPS is present + shortcut button to UFM's existing **EXIF Tools**.

---

### Image Editor — Save Prompt, HEIC & Text Tool

**Q8.** What filename pattern should "Save as copy" use to avoid conflicts?
**A:** `<name>_edited.<ext>`, then `<name>_edited_2.<ext>`, `<name>_edited_3.<ext>`, etc. (auto-incrementing on conflict).

**Q9.** How should Text annotation fonts and Android TV support work?
**A:** Use built-in Android system fonts (*Default Sans, Serif, Monospace, Condensed, Cursive*) + **Bold** and **Italic** toggles (no bundled font files/dependencies). Support Android TV via the TV keyboard dialog + D-pad controls to nudge, resize, rotate, and delete the selected text item.

**Q10.** Should pressing Back or swiping away with unsaved edits (drawing, crop, rotation, or text annotations) prompt to save or discard?
**A:** Yes — show an **"Unsaved changes"** confirmation dialog (*Save / Discard / Cancel*).

---

### Strings & Localisation

**Q11.** How should new English string resources be localized?
**A:** Add new English strings now and verify/translate non-English `values-*/strings.xml` files via `translate_strings.py`.

---

## Spec / Plan Impact
The following answers refine `.plans/spec.md` and should be reflected if you want `spec.md` updated before planning:
1. **Q1 (Shared Scope):** Extends Bug 1, Feature 1, Feature 2, Feature 3, Feature 4, and Bug 2 explicitly to **both** UFM Viewer and UFM Slideshow.
2. **Q3 (UFM Viewer Paging):** Explicitly adds horizontal swipe paging through sibling images in UFM Viewer.
3. **Q4 & Q5 (3-Dot Menu Scope & Contents):** Scopes the 3-dot (⋮) menu to UFM Viewer & UFM Slideshow only (no 3-dot icon on File Browser/Gallery grid items) and defines the compact top-level items (*Info, Share, Convert to PDF, Tools*).
4. **Q7 (Image Info Actions):** Adds tap-to-copy GPS, "Open in Maps", and an EXIF Tools shortcut to the Image Info view.
5. **Q10 (Unsaved Changes Guard):** Adds an "Unsaved changes" (*Save / Discard / Cancel*) prompt on Back or swipe when edits exist.

*(Note: `.plans/plan.md` currently contains a previous feature's plan — Polish Language Localization — so a fresh `/plan` should be run for this feature before `/tasks`.)*

## Confirmed — Ready for Next Step
All 11 clarification questions are answered and recorded. No ambiguities remain.
