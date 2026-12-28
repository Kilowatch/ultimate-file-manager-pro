# Clarifications: Show Configurable Recent Files on Home Page (Mobile)

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** How should the recent files be laid out inside the new Recent Files category card?
**A:** Vertical compact rows (44dp rounded thumbnail/icon on left, file name + size/time metadata, trailing chevron — matching other Modern Categorized nested rows).

**Q2.** What upper limit (`xx`) and scrolling behavior should apply to the custom recent files count?
**A:** `1` to `200` (matching UFM's `RecentsRepository.MAX_RECENTS_LIMIT` history cap), with direct inline rows when displaying `<= 10` items (including default `5`) and a bounded-height scrollable inner `RecyclerView` with fading vertical scrollbars inside the category card when `> 10` items are displayed.

### Navigation and Entry Points
**Q3.** Should the new Recent Files category also include a quick *"View all"* action to open the full Recent Files screen?
**A:** Yes — include a compact *"View all"* footer button at the bottom of the expanded Recent Files category card to open `RecentFilesActivity`, while leaving the existing Recent Files tile in the Storage category untouched.

### Business Logic and Edge Cases
**Q4.** How should the home-page toggle behave if *"Track Recent Files"* is currently turned OFF?
**A:** Keep the toggle independent: display a helper note in Settings communicating the dependency, and display an actionable *"Recent files tracking is turned off — Open settings"* state inside the Main Menu category when enabled while tracking is OFF.

### Media & Thumbnails
**Q5.** Should thumbnail previews in the home-page Recent Files category respect UFM's global *"Show Thumbnails"* setting?
**A:** Yes — respect `ThumbnailPreferenceManager.isEnabled(context)`, showing the file-type fallback icon whenever global thumbnails are disabled.

## Spec / Plan Impact
- **Q1, Q2, Q4, Q5:** Already aligned with `spec.md` and `plan.md`; explicitly confirmed and documented in FR-14 / FR-14b.
- **Q3:** Added **FR-14a** to [spec.md](file:///F:/Share/UFM/.plans/spec.md) and added `item_home_recent_footer.xml`, `onHomeRecentViewAllClick`, and `home_recent_view_all` string to [plan.md](file:///F:/Share/UFM/.plans/plan.md).

## Confirmed — Ready for `/tasks`
All clarification questions have been answered, and both `spec.md` and `plan.md` are fully aligned. No open ambiguities remain; ready to proceed to `/tasks`.
