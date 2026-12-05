# Clarifications: Fix DLNA Media Server Showing "No Content Found" on TVs (Issue #75)

## Status
Answers received — ready for `/plan` (and `/tasks` once plan is approved)

## Questions and Answers

### UI and Layout
**Q1.** Where should the DLNA indexing status and item count be displayed on the DLNA Host screen, and should a manual Rescan control be included?
**A:** Compact status line inside the DLNA Media Server card (below the URL) plus a manual Rescan action button.

### Protocol & ContentDirectory Behavior
**Q2.** How should the UPnP ContentDirectory `Search` action behave when a Smart TV invokes it?
**A:** Support class-based and title-based `Search` queries (e.g., all videos/audio/images or title contains) so TVs that use `Search` instead of `Browse` see all media.

### Data, State & Timing
**Q3.** How long should a DLNA `Browse`/`Search` request wait if the initial folder scan is still running?
**A:** Wait up to 5 seconds for an in-progress scan before returning current results.

### Business Logic & Edge Cases
**Q4.** What should happen if the user selects a folder that is already in the DLNA Shared Folders list?
**A:** Prevent adding a duplicate folder in DLNA Settings and show a brief toast notice.

### TV-Specific Focus Compliance
**Q5.** For Android TV focus compliance on the DLNA Host screen, how broadly should focus highlight styling be applied?
**A:** Apply standard yellow D-pad focus highlight to all interactive cards/controls on the TV DLNA Host screen (including the server/renderer/settings cards).

## Spec / Plan Impact
- **Spec (`spec.md`):** No contradictions; the answers refine existing requirements with concrete behavior:
  - **FR-02:** `Search` will specifically support UPnP class-based (`upnp:class`) and title-based (`dc:title`) queries.
  - **FR-05:** Bounded initial-scan wait timeout is confirmed as **5 seconds**.
  - **FR-07:** Indexing status and item count will live as a compact line inside the DLNA Media Server card below the URL, accompanied by a manual **Rescan** button.
  - **FR-09:** Standard yellow D-pad focus highlight applies to all interactive cards and controls on the TV DLNA Host screen (server, renderer, settings cards, and Rescan button).
  - **Edge Cases (Duplicate folders):** DLNA Settings prevents adding duplicate folders and displays a brief toast.
- **Plan (`plan.md`):** Not yet created for this feature — these confirmed answers will feed directly into `/plan`.

## Confirmed — Ready for Next Phase
All clarifying questions have been answered. No open ambiguities remain. Run `/plan` next to design the architecture and implementation plan, followed by `/tasks`.
