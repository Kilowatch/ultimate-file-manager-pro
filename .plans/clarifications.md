# Clarifications: Mobile Swipe Cleaner Mode for Image Viewer & Slideshow

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** What should the default layout be the first time a user opens the Swipe Cleaner Review Activity?
**A:** Grid view (shows more photo/video thumbnails at a glance, with List toggle in toolbar).

### Navigation and Post-Delete Flow
**Q2.** After confirming deletion in the Review Activity, what should happen once the items are deleted?
**A:** Show a brief summary toast and automatically return to Image Viewer / Slideshow (or close the viewer if 0 items remain).

**Q3.** When the user finishes swiping the last item in the folder and has items marked for deletion, what should happen?
**A:** Show the Deck Summary card (Kept / Skipped / Marked for Delete counts) with a primary button to open the Review Activity.

### Data and State
**Q4.** When the user removes (rescues) an item from the Review Activity list and returns to the viewer, what should happen to that item?
**A:** Re-insert it back into the remaining swipe deck so the user can swipe it again.
  - *Implementation impact:* In `SwipeCleanerStateMachine.applyReviewResult(remainingQueuedIds, deletedIds)`, any item that was previously in `queuedDeleteIds` and is no longer in `remainingQueuedIds` and not in `deletedIds` (i.e., rescued/removed in Review Activity) is removed from `queuedDeleteIds`, pruned from `historyStack` for that delete entry, and re-inserted into the upcoming swipe deck (starting at `currentIndex`, un-completing the deck if the user was on the Deck Summary screen) so the user can swipe it again immediately upon returning.
