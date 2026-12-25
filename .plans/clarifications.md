# Clarifications: Download Manager Resume Recovery & Force Recheck (Issue #105)

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** Should Force Recheck also be available on downloads already marked Completed?
**A:** Show Force Recheck on all downloads except while already Checking (including Completed items, to re-verify or recover deleted/corrupted files).

**Q4.** When the user taps Force Recheck inside the Transfer Details dialog, should the dialog stay open with live progress or dismiss?
**A:** Stay open and show live `Checking… <N>%` progress in the Transfer Details dialog (and dismiss on Transfer Action dialog).

### Business Logic and Edge Cases
**Q2.** For legacy `.torrent` downloads whose old `cacheDir` metadata file was already evicted before this fix, how should Resume / Force Recheck behave?
**A:** Transition to Error with a clear message instructing the user to re-add the `.torrent` file or magnet link.

**Q3.** When reopening the Download Manager after a low-RAM kill, how should interrupted BitTorrent/Magnet downloads interact with the existing `Auto-resume on open` preference?
**A:** Keep interrupted downloads Paused on reopen (even for torrents) unless the user's existing `Auto-resume on open` setting is enabled, in which case apply it to both HTTP and Torrents.

## Spec / Plan Impact
- **`spec.md`:** No breaking changes — all answers refine existing requirements and edge cases cleanly.
- **`plan.md`:** Updated in two places to match Q1 and Q3:
  1. Keep persisted `filesDir/torrents/<id>.torrent` until `removeTransfer` (rather than deleting on `onTorrentFinished`) so Force Recheck works on already-`COMPLETED` torrent items as well.
  2. Extend `hydrateFromDatabaseAsync`'s `isAutoResumeOnOpen` check to include `TORRENT`/`MAGNET` items (when `TorrentEngineAvailability.isAvailable()`), while keeping all interrupted items `PAUSED` when `isAutoResumeOnOpen` is disabled.

## Confirmed — Ready for /tasks
All questions are answered and `.plans/plan.md` is updated accordingly. Ready to proceed with `/tasks`.
