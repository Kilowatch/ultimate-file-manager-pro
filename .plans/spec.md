# Specification: Fix Smart Bookmarks Saving Browser Preview/Favicon Instead of Web URL (Issue #102)

## Overview
When a user shares a web page from a browser or other app to Ultimate File Manager Pro using **"Bookmark with UFM"**, many browsers attach a favicon or link-preview image alongside the shared URL so the system share sheet can render a visual preview. Currently, Smart Bookmarks treats any share containing an attached file/image URI as a local media bookmark—cloning the favicon as a standalone image file and discarding the URL—so tapping the saved bookmark opens the favicon in the image viewer instead of opening the web page. This specification defines the required classification, saving, fallback thumbnail, and opening behavior so shared web URLs are reliably saved and opened as web link bookmarks while preserving genuine file/media shares.

## Platform & Flavour Scope
- **Platforms:** Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (applies to the Share Target Quick Save flow and Smart Bookmarks Hub)

## User Stories
- As a user sharing a web page from a browser (e.g., Chrome, Firefox, Edge, Brave, Samsung Internet) via **"Bookmark with UFM"**, I want the bookmark to be saved as a web link with its original URL so that tapping it opens the article in Reader Mode or my default browser rather than opening a favicon in the image viewer.
- As a user browsing my saved Smart Bookmarks, I want web link bookmarks to display the site's favicon/thumbnail visually without turning the bookmark itself into an image file.
- As a user sharing a real image, video, audio file, or document from another app (even if the share caption happens to mention a URL), I want Smart Bookmarks to continue saving the shared media/file as a file bookmark.
- As a user sharing a web link from an offline or scrape-restricted site where metadata fetching fails, I want the browser's attached preview image (if present) to be used as a fallback thumbnail/favicon so the bookmark still looks polished.

## Functional Requirements
- **FR-01 — Share Intent Classification (Web Link vs. Media/File):**
  - When a share intent contains a valid web URL (`http://` or `https://`) AND an attached stream/URI:
    - If the share intent's MIME type is `text/*` (or null/unspecified), classify the share as a **Web Link** bookmark, NOT a file/media bookmark.
    - If the share intent's MIME type is a non-text media/file type (e.g., `image/*`, `video/*`, `audio/*`, `application/*`, or `*/*` with multiple files), preserve existing file/media share behavior unless the attached stream is clearly a browser link-preview/favicon accompanying a web URL.
  - When a share intent contains a valid web URL with no attached stream/URI, classify it as a **Web Link** bookmark.
  - When a share intent contains attached file/media URIs and no web URL, classify it as a **File/Media** bookmark (existing behavior).
  - When a share intent contains only plain text (no web URL and no file/media URIs), classify it as a **Text Note** bookmark (existing behavior).
- **FR-02 — Web Link Saving & URL Preservation:**
  - Every share classified as a **Web Link** must save the original web URL, set the bookmark's content type to Web Link, and must **not** save the attached preview/favicon image as the bookmark's primary file path.
  - Duplicate save notifications must not be shown when saving a single web link bookmark (show a single confirmation message per save).
- **FR-03 — Favicon / Preview Image Handling with Fallback:**
  - When a share classified as a **Web Link** includes an attached preview/favicon image URI:
    - Do not store it as a standalone cloned media bookmark.
    - Run the standard web metadata and favicon/thumbnail fetcher for the saved URL.
    - If web metadata/favicon scraping fails to obtain a thumbnail/favicon (e.g., offline, paywalled, blocked, or missing metadata), fall back to using a locally cached copy of the shared preview image solely as the bookmark's thumbnail/favicon.
    - If web metadata/favicon scraping succeeds, use the fetched thumbnail/favicon and ensure any temporary fallback copy is cleaned up so orphaned files are not left on disk.
- **FR-04 — Opening Saved Web Link Bookmarks:**
  - Tapping a saved **Web Link** bookmark in the Smart Bookmarks Hub (and from any bookmark widget or shortcut) must preserve the existing Web Link behavior:
    - Open in-app Reader Mode if readable article text has been cached for the bookmark.
    - Otherwise, open the saved URL in the device's default browser.
  - Web Link bookmarks must never open their favicon/thumbnail in the image viewer on tap.
  - Overflow/context actions ("Open in Browser", "Read Article", "Copy Link", etc.) must remain available and functional for Web Link bookmarks.
- **FR-05 — Android TV Compliance:**
  - Any UI element touched by this change on Android TV (Quick Save dialog/sheet, Smart Bookmarks Hub items, and dialogs) must comply with the Android TV Focus & Button Readability Standard:
    - **Focused State:** Standard yellow focus highlight (respecting the active Colorblind Palette and leading-edge focus marker) with high-contrast dark text/icons.
    - **Selected / Checked State (Unfocused):** Clearly visible active selection highlight (accent-tinted surface + 2dp accent border + crisp white text, respecting Colorblind Palette).
    - **Unfocused State:** Visible frosted glass surface/outline with crisp bright white text/icons — never dark/grey unreadable text on dark glass.

## Non-Functional Requirements
- **NFR-01 — Storage Hygiene:** Fallback preview images saved locally must be stored within the app's managed bookmark thumbnail storage and deleted when superseded by scraped metadata or when the bookmark is deleted, preventing storage leaks.
- **NFR-02 — Responsiveness:** Saving a shared web link from the Quick Save sheet must remain fast and non-blocking; metadata fetching and fallback image handling must not block the UI thread or delay dismissal of the share sheet.
- **NFR-03 — Compatibility:** Must handle share intents from all major Android browsers and apps (including Chrome, Firefox, Edge, Brave, Samsung Internet, Reddit, WhatsApp, Telegram) across supported Android API levels without crashing on revoked or inaccessible content URIs.
- **NFR-04 — Security & Privacy:** Only valid `http://` and `https://` URLs may be opened in a browser; untrusted preview URIs must be read safely within the share intent's temporary grant lifecycle and bounded in size so oversized or malformed attachments cannot exhaust memory or storage.

## Edge Cases & Error States
- **Browser shares `text/plain` with both `EXTRA_TEXT` (URL) and `EXTRA_STREAM` / `ClipData` (favicon or screenshot preview):** Must save as a Web Link bookmark with the URL preserved, not an image bookmark.
- **Browser shares URL mixed with page title in `EXTRA_TEXT` (e.g., `"Article Title https://example.com"`) plus a favicon URI:** Must extract the URL cleanly, use the remaining text as the initial title, and save as a Web Link bookmark.
- **Messaging or social app shares a photo (`image/jpeg`) with a caption containing a URL:** Must save as an Image bookmark (preserving the photo), because the share MIME type is `image/*` and represents an intentional media share.
- **Multi-file share (`ACTION_SEND_MULTIPLE`) that also includes text containing a URL:** Must save the shared files as File/Media bookmarks.
- **Temporary URI permission expires before background scraping finishes:** If a fallback preview image is needed, it must be captured while the share intent's read permission is still valid (before the receiver/sheet finishes), or safely skipped if inaccessible without crashing.
- **Offline / unreachable URL with attached preview image:** Bookmark saves immediately as a Web Link with the URL; metadata scraping fails gracefully and the captured preview image is retained as the bookmark's thumbnail/favicon.
- **Offline / unreachable URL with no attached preview image:** Bookmark saves as a Web Link with the URL and displays the default web link icon; tapping still attempts to open the URL in the browser.
- **Malformed or oversized preview URI:** Safely ignored without preventing the Web Link bookmark from saving.
- **Existing broken bookmarks saved prior to this fix:** Bookmarks that were previously saved as favicon images without a stored URL cannot be automatically converted back into web links (see Out of Scope).

## Out of Scope
- Retroactively migrating or recovering previously saved broken bookmarks whose original web URLs were never recorded.
- Adding a user-facing setting to toggle default tap behavior between Reader Mode and external browser.
- Redesigning the Quick Save bottom sheet, Smart Bookmarks Hub layout, or Reader Mode UI.
- Adding new bookmark content types or changing how plain text notes or pure file shares are handled.

## Success Criteria
- [ ] Sharing a web URL from Chrome, Firefox, or another browser that attaches a favicon/preview image via **"Bookmark with UFM"** saves the item as a **Web Link** bookmark containing the original URL (not an Image bookmark).
- [ ] Tapping the saved web link bookmark opens Reader Mode (if readable article text was cached) or the original URL in the default browser — never opening the favicon in the image viewer.
- [ ] When web metadata/favicon scraping succeeds, the scraped favicon/thumbnail is displayed on the bookmark card and no orphaned fallback preview file remains on disk.
- [ ] When web metadata/favicon scraping fails (e.g., offline or blocked site) and the browser provided a preview image, the preview image is displayed as the bookmark's thumbnail/favicon while the bookmark still opens the saved URL on tap.
- [ ] Sharing a real image/video/document with a non-text MIME type (even with a URL in the caption) continues to save as a File/Media bookmark.
- [ ] Only a single "saved" confirmation toast is shown when saving a web link bookmark.
- [ ] Works consistently on both Mobile and Android TV across all store flavours (Google, Amazon, FOSS), and any touched Android TV UI satisfies Focused, Selected/Checked, and Unfocused readability standards.
