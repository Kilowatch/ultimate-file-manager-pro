# Clarifications: Consolidate Image Information Entry Points in Media Viewers

## Status
Answers received — ready for /tasks

## Questions and Answers

### UI and Layout
**Q1.** In Android TV Slideshow, where should the consolidated Info icon button be placed?
**A:** Top header bar (matching Image Viewer TV)

### Business Logic and Edge Cases
**Q2.** Slideshow can play both images and videos. How should the Info icon behave when the current Slideshow item is a video?
**A:** Keep the Info icon visible for videos and open the info dialog

**Q3.** When opening Image Info during an active Slideshow, should auto-advance pause?
**A:** Pause auto-advance while the Info dialog is open and resume on dismiss

### TV-Specific
**Q4.** On Android TV, once Info is removed from the Overflow menu, which item should receive initial D-pad focus when the menu opens?
**A:** First visible menu item (Share if available, otherwise next visible item)

## Spec / Plan Impact
- **Slideshow Video Items (`spec.md` Edge Cases):** Confirmed that the Info icon remains visible for video items in Slideshow and opens the info dialog cleanly (rather than hiding the icon).
- **Slideshow Auto-Advance:** Confirmed that opening the info dialog during an active Slideshow pauses auto-advance until the dialog is dismissed.
- **TV Overflow Initial Focus:** Confirmed that removing `Info` from the Overflow menu shifts initial TV D-pad focus to the first visible menu item (`Share` if available, otherwise the next visible item).

## Confirmed — Ready for /tasks
All questions are answered and no architectural plan changes are outstanding. Ready to proceed to `/tasks`.
