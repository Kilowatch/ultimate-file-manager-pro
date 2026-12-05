# Specification: Fix DLNA Media Server Showing "No Content Found" on TVs (Issue #75)

## Overview
Users report that while the UFM DLNA Media Server is discoverable on their Smart TVs, browsing the server displays "no content found" even after all storage permissions have been granted and shared folders have been added (including folders authorized through the Android system file manager / Storage Access Framework). This specification defines the required behavior so that DLNA clients—especially Smart TVs—reliably discover, browse, and stream media from all supported shared folder types, while keeping the media catalog synchronized and giving users clear feedback on indexing status.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (FOSS / F-Droid, Google Play, Amazon)
- **Browser Modes (if applicable):** N/A (applies to the DLNA Host and DLNA Server Settings screens and the embedded DLNA Media Server service)

## User Stories
- As a Mobile or Android TV user, I want my Smart TV or other DLNA client to display and play all supported media files from my configured shared folders so that I can stream media over my local network without seeing "no content found".
- As a user on modern Android (including FOSS builds installed via Obtainium), I want folders selected via the Android system file manager (SAF), local storage, or network/cloud shares to be indexed and served accurately so that every folder type selectable in DLNA Settings works seamlessly.
- As a user managing DLNA shared folders while the server is running, I want adding or removing folders to automatically refresh the DLNA catalog so that changes appear on my TV without manually restarting the server.
- As a user on the DLNA screen, I want to see the current indexing status and the number of indexed media items so that I can immediately verify whether the server found media in my shared folders.

## Functional Requirements
- **FR-01 — Full Storage Source Support for Shared Folders:** The DLNA Media Server must accurately resolve, index, validate, and stream media from every folder type selectable in DLNA Settings, including:
  - Local internal and removable storage folders
  - Folders granted through the Android system file manager (Storage Access Framework / SAF)
  - Network and cloud storage shares selectable via the folder picker
- **FR-02 — Standards-Compliant DLNA / UPnP Content Browsing:** The DLNA Media Server must respond to standard UPnP ContentDirectory queries used by Smart TVs and DLNA clients (including browsing metadata and direct children, querying search capabilities, querying sort capabilities, querying the system update ID, and handling search requests gracefully) without returning unexpected protocol faults.
- **FR-03 — Smart TV-Compatible Directory Listings:** Directory listings returned to DLNA clients must conform to standard UPnP / DLNA XML encoding expectations (properly escaped metadata payloads rather than client-incompatible wrapper formats), include accurate child counts for every container (virtual categories and real folders), and preserve clean, parseable media metadata and streamable URLs.
- **FR-04 — Consistent Access Validation Across URI Schemes:** Access-boundary validation must enforce that every browsed container and streamed file resides within a configured shared folder across all supported storage schemes (local paths, SAF locations, and network/cloud URIs) without falsely rejecting legitimate shared folder contents or allowing path-traversal escapes.
- **FR-05 — Initial Scan Readiness:** When a DLNA client connects and browses immediately after the server starts or while an initial rescan is in progress, the server must wait briefly for the scan to finish (up to a bounded timeout) or report an updated catalog state so the TV does not permanently cache an empty listing.
- **FR-06 — Automatic Rescan on Folder Changes:** Adding, removing, or modifying shared folders in DLNA Settings while the DLNA Media Server is running must automatically trigger a background re-index and increment the ContentDirectory system update ID so connected DLNA clients see the updated library without requiring a manual server restart.
- **FR-07 — Indexing Status & Item Count Feedback:** The DLNA Host screen (both Mobile and Android TV) must display concise, real-time indexing feedback while the server is running—indicating when indexing is in progress, the total number of indexed media items once complete, or a clear notice if 0 playable media items were found in the configured folders.
- **FR-08 — Complete Device Description Resources:** Any resources advertised in the server's UPnP device description (such as the server icon and service description endpoints) must be reachable and return valid responses rather than failing with 404 errors that cause strict TV clients to reject the server.
- **FR-09 — Android TV Focus & Readability Compliance:** Any additions or updates to the DLNA Host or DLNA Settings screens on Android TV must strictly follow the Android TV Focus & Button Readability Standard:
  - **Focused State:** Every focusable item displays the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused):** Any selectable, checkable, or toggleable control visibly highlights its active state even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette).
  - **Unfocused State:** Every unfocused control and status text element remains clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons—never dark or low-contrast greyish text on a dark translucent surface.
- **FR-10 — Localized User-Facing Strings:** All new or modified user-facing labels and status messages must use translatable string resources (no hardcoded English text in UI or dialogs).

## Non-Functional Requirements
- **NFR-01 — Security & Isolation:** Path/URI containment checks must remain strictly enforced so DLNA clients can never read, enumerate, or stream files outside the user's explicitly configured shared folders, and existing request-size, connection-count, and rate-limit protections must remain intact.
- **NFR-02 — Performance & Responsiveness:** Folder scanning and indexing must execute off the main thread without causing ANRs, respect recursion depth and total-item guardrails, and avoid blocking DLNA browse responses indefinitely.
- **NFR-03 — Interoperability:** Directory browsing and media streaming (including byte-range seeking) must work reliably across major Smart TV platforms (e.g., Samsung, LG, Sony, Android TV) as well as standard DLNA players (e.g., VLC, Kodi).
- **NFR-04 — Accessibility & Theming:** Status indicators on Mobile and Android TV must respect active app themes, font scaling, and Colorblind Palette settings.

## Edge Cases & Error States
- **Empty shared folders or folders with no supported media:** The server remains browsable and reports 0 items cleanly; the DLNA Host screen informs the user that 0 playable media items were found so they can check their folder selection.
- **Revoked or expired SAF / storage permission:** If a previously added SAF or external folder can no longer be read, the scan skips it gracefully without crashing the server and continues indexing remaining valid folders.
- **Duplicate shared folders:** Adding the same folder twice does not corrupt the index or produce broken duplicate container IDs.
- **All shared folders removed while server is running:** The index clears gracefully (showing 0 items) without crashing or serving stale cached items from the removed folders.
- **Special characters in file or folder names:** Names containing `&`, `<`, `>`, quotes, Unicode characters, or spaces must be safely escaped in XML responses and remain browsable and streamable.
- **Large media libraries:** Scanning a folder with thousands of files must not cause a TV browse request to hang indefinitely; bounded waiting and accurate update IDs ensure the TV can refresh once indexing completes.
- **Unavailable network/cloud share during scan:** If a configured network or cloud share is offline, scanning times out/fails gracefully for that share without blocking local or SAF folders from being indexed.

## Out of Scope
- On-the-fly media transcoding (format/codec conversion) for TVs that do not natively support a given media codec.
- DLNA Media Renderer playback features (casting *to* UFM), except where shared UPnP infrastructure is directly impacted.
- Adding new storage backends or new media file format decoders outside DLNA indexing/serving.
- Changing SSDP multicast discovery intervals or adding WAN / remote-internet DLNA streaming.

## Success Criteria
- [ ] A Smart TV (and standard DLNA clients such as VLC/Kodi) discovers the UFM DLNA Media Server, opens its root and subfolders without showing "no content found", and plays video, audio, and image files.
- [ ] Media files located in local storage folders, SAF folders authorized via the Android system file manager, and supported network/cloud shares are all indexed, visible in browse results, and streamable.
- [ ] Standard UPnP ContentDirectory actions (`Browse`, `GetSystemUpdateID`, `GetSortCapabilities`, `GetSearchCapabilities`, `Search`) return valid, TV-compatible SOAP responses rather than SOAP faults.
- [ ] Every container in browse responses reports an accurate `childCount`, and DIDL-Lite payloads are formatted using standard XML escaping without breaking Smart TV parsers.
- [ ] Adding or removing shared folders in DLNA Settings while the server is running automatically re-indexes the library and reflects the changes on DLNA clients without restarting the server.
- [ ] The DLNA Host screen displays clear indexing progress and total indexed media count (or a 0-media notice) on both Mobile and Android TV.
- [ ] Path/URI containment security prevents access to any file outside configured shared folders across all URI schemes.
- [ ] All Android TV UI states on affected DLNA screens comply with the Focused (yellow highlight, dark text/icons), Selected/Checked (visible accent highlight when unfocused), and Unfocused (frosted glass with crisp white text/icons) readability standards, respecting Colorblind Palette.
