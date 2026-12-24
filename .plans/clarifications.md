# Clarifications: Graceful BitTorrent Engine Degradation & Settings Activity Resolution Safety

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### Navigation and Entry Points
**Q1.** When an Android 8.0–8.1 user opens a `.torrent` file or `magnet:` link externally and dismisses the "BitTorrent Unavailable" dialog, what should happen next?
**A:** Stay in Download Manager after dismissing the dialog (so the user can still use Direct HTTP/HTTPS and Batch downloads).

### Business Logic and Edge Cases
**Q2.** If persisted torrent/magnet items exist on an unsupported device (e.g., after restoring a backup), how should bulk "Resume All" / "Retry Failed" vs. individual item resume handle them?
**A:** Bulk "Resume All" / "Retry Failed" (and scheduled/constraint auto-resume) skips torrent/magnet items (leaving them untouched) while resuming HTTP items normally; tapping Resume on an individual torrent/magnet item marks it with the unavailable error state and/or shows the unavailable message.

### Remote Download Manager
**Q3.** When using Remote Download Manager on an Android 8.0–8.1 phone to control a paired Android 9+ TV, how should adding a `.torrent` or `magnet:` link behave?
**A:** Skip local file-tree preview and send the `.torrent` / `magnet:` directly to the TV with a short toast notice (`R.string.download_torrent_remote_preview_skipped`).

## Spec / Plan Impact
No changes to `.plans/spec.md` or `.plans/plan.md` are required — all three confirmed answers align with the existing specification and implementation plan, and concretely lock down bulk vs. individual resume behavior for persisted torrent items and post-dismissal navigation.

## Confirmed — Ready for /tasks
All questions have been answered and no spec or plan changes are outstanding. Proceed to `/tasks`.
