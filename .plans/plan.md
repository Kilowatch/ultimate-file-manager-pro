# Implementation Plan: EPUB Reader Scrolling, WebToEpub Compatibility & Reader Polish

## Goals
Deliver all success criteria defined in `.plans/spec.md`:
1. **Smooth Chapter Scrolling (Android TV & Mobile):** Wire full D-pad Up/Down (including hold-to-scroll), Page Up/Down (and Channel Up/Down), and predictable top/bottom focus escape on Android TV; ensure unobstructed touch scrolling and viewport reflow on Mobile.
2. **Full WebToEpub & EPUB 2/3 Compatibility:** Eliminate all ZIP, XML/XHTML, URL-encoding, and strict-XML rendering failures so WebToEpub EPUB 2 & EPUB 3 books (including 500+ chapters, special characters in paths, embedded images, and inline styles) open and render cleanly.
3. **Reading Experience Polish:** Persist per-book chapter and scroll progress, add in-viewer Font Size & Reading Theme controls (System / Light / Sepia / Dark) backed up via `SettingsBackupManager`, support internal book links/anchors, and auto-scroll/highlight the active chapter in the Table of Contents.
4. **Android TV Focus & Readability Compliance:** Fix the washed-out focused *Next chapter* button seen in `images/a.jpeg` and enforce Focused (yellow fill + dark text/icons), Selected/Checked (accent surface + 2dp accent border + white text), and Unfocused (frosted glass + crisp white text/icons) across all TV controls and dialogs.

---

## Architecture Overview

### 1. Local Virtual-Origin Asset Serving (Replacing `file://` URIs)
Currently `EpubViewerActivity` loads `webView.loadUrl("file://${htmlFile.absolutePath}")` with deprecated `allowFileAccessFromFileURLs = true` and injects CSS by briefly toggling `javaScriptEnabled = true` and immediately setting it back to `false` (creating a race condition where Chromium drops the style injection). Worse, `file://` URLs break on unescaped `#`, `?`, `%`, and spaces in WebToEpub filenames, and `.xhtml` files trigger Chromium's strict XML parser (causing blank screens on minor HTML5/entity quirks like `&nbsp;`).

**New design (`EpubAssetInterceptor`):**
- Serve all extracted EPUB resources through a virtual HTTPS origin: `https://appassets.androidplatform.net/epub/<percent-encoded-relative-path>` via `WebViewClient.shouldInterceptRequest`.
- **Path encoding:** Encode each path segment individually with RFC 3986 path-segment encoding so `#`, `?`, `%`, `+`, spaces, parentheses, and Unicode characters resolve deterministically to canonical files inside `tempDir` (with strict canonical path containment check).
- **HTML/XHTML normalization & server-side style injection:** For `.xhtml`, `.html`, and `.htm` requests, serve with MIME type **`text/html`** and charset **`UTF-8`**, injecting a `<style id="ufm-epub-theme">...</style>` block directly into `<head>` (or prepended before `<body>`/root if `<head>` is absent) before returning the `WebResourceResponse`.
  - Eliminates strict-XML blank screens on WebToEpub `.xhtml` chapters.
  - Eliminates white-flash FOUC in Dark/Sepia modes.
  - Allows `javaScriptEnabled = false`, `allowFileAccess = false`, and removal of deprecated `allowFileAccessFromFileURLs` (stronger security, zero untrusted script execution).
- **Embedded media & stylesheets:** Resolve `.css`, `.jpg`, `.jpeg`, `.png`, `.gif`, `.webp`, `.svg`, `.woff`, `.woff2`, `.ttf`, `.otf` with accurate MIME types from `tempDir`.
- **External network blocking:** Any request whose host is not `appassets.androidplatform.net` returns an empty `403 Forbidden` `WebResourceResponse`.
- **Internal book links:** `shouldOverrideUrlLoading` intercepts `https://appassets.androidplatform.net/epub/...` links, maps the target path back to the corresponding spine chapter index (plus optional `#fragment`), and navigates inside the reader. External links are blocked.

### 2. Resilient Zero-Crash EPUB Parser (`EpubParser`)
Upgrade `EpubParser` to handle real-world WebToEpub and EPUB 2/3 archives while keeping it **pure-JVM testable** (no `android.util.Xml` or `android.util.Log` dependencies):
- **ZIP extraction:**
  - Use `java.util.zip.ZipFile` for regular local files (random-access central directory, immune to `ZipInputStream` EXT/data-descriptor errors on JSZip/WebToEpub archives).
  - For SAF streams (`context != null`), use Apache Commons Compress `ZipArchiveInputStream(stream, "UTF-8", true, true)` (`allowStoredEntriesWithDataDescriptor = true`, already a project dependency `org.apache.commons:commons-compress:1.28.0`) — handles data descriptors on stored entries cleanly.
  - Normalize entry names (strip leading `/`, convert `\` to `/`), enforce strict canonical Zip Slip check, and enforce a safe extracted-size cap (e.g., 512 MB) to prevent zip bombs.
- **Container & OPF discovery:**
  - Case-insensitive lookup for `META-INF/container.xml`, with fallback scan for `*.opf` if `container.xml` is missing or points to a differently-cased path.
  - Strip UTF-8 BOM (`\uFEFF`) before XML parsing.
  - Use `org.xmlpull.v1.XmlPullParserFactory` (pure JVM, works identically in Android and plain JUnit) with sanitized HTML entity preprocessing for NCX/Nav XML documents (e.g., mapping common HTML entities like `&nbsp;`, `&mdash;`, `&ndash;`, `&hellip;`, `&ldquo;`, `&rdquo;`, `&lsquo;`, `&rsquo;`, `&copy;` to numeric character references before XML parsing so WebToEpub `nav.xhtml` files never throw `XmlPullParserException`).
- **OPF / Spine / TOC parsing:**
  - Match XML tags by local name (`name.substringAfterLast(':')`) and attributes by local name (`getAttributeName(i).substringAfterLast(':')`) so `dc:title`, `opf:spine`, `epub:type="toc"`, etc. work regardless of namespace prefix.
  - Read full nested text content inside `<title>`, `<text>`, and `<a>` (e.g. `<a><span>Chapter 1</span></a>`) instead of a single `parser.next()` text token.
  - Decode URI-encoded hrefs using a custom RFC 3986 percent-decoder (decoding `%XX` UTF-8 sequences **without** converting `+` to space, fixing `URLDecoder` corruption on `+` filenames).
  - Support `.xhtml`, `.html`, `.htm` (case-insensitive) and media types containing `html` or `xhtml`.
  - Include `linear="yes"` spine items first; if none exist, fall back to all spine HTML items; if still empty, fall back to manifest HTML items in document order.
  - Resolve relative `../` hrefs canonically inside `destDir` with Zip Slip containment check, and match TOC titles against both OPF-relative and root-relative normalized paths (stripping `#fragment`).

### 3. Android TV D-Pad Scrolling & Focus Architecture
Following UFM's established TV viewer pattern (`TextViewerActivity`, `PdfViewerActivity`, `PolicyActivity`) and enhancing it for WebView + Page Up/Down:
- Wire `scrollContainer.setOnKeyListener` in `EpubViewerActivity` when `isTv == true`:
  - `KEYCODE_DPAD_DOWN`: if `webView.canScrollVertically(1)`, scroll smoothly down by a reading step (`~96dp` in px) and return `true`; if already at bottom (or chapter fits on one screen), return `false` so Android focus moves cleanly to `bottomBar` (`btnPrevChapter` / `btnNextChapter`).
  - `KEYCODE_DPAD_UP`: if `webView.canScrollVertically(-1)`, scroll smoothly up by a reading step (`~96dp` in px) and return `true`; if already at top, return `false` so Android focus moves cleanly to `layoutTvHeader` (`btnBack` / `btnReadingSettings` / `btnToc`).
  - `KEYCODE_PAGE_DOWN` / `KEYCODE_CHANNEL_DOWN`: scroll down by `(webView.height * 0.85f).toInt()` (85% viewport height to preserve reading context overlap).
  - `KEYCODE_PAGE_UP` / `KEYCODE_CHANNEL_UP`: scroll up by `(webView.height * 0.85f).toInt()`.
  - `KEYCODE_DPAD_LEFT` / `KEYCODE_DPAD_RIGHT`: while `scrollContainer` is focused, allow quick escape (`DPAD_LEFT` → `btnPrevChapter`, `DPAD_RIGHT` → `btnNextChapter`) so users are never trapped mid-chapter on a 10,000-word WebToEpub chapter.
- Smooth scrolling helper uses `ObjectAnimator.ofInt(webView, "scrollY", startY, targetY)` (120ms for D-pad step, 180ms for Page Up/Down, cancelling any in-flight animator on rapid key repeat so hold-to-scroll stays fluid and responsive).
- After initial book load on TV, call `scrollContainer.requestFocus()` so the user can immediately scroll with D-pad Down.

### 4. Reading Preferences & Position Persistence (`EpubPreferencesManager`)
- Dedicated `SharedPreferences` file `epub_reader_prefs` registered in `SettingsBackupManager` (both `getAvailableBackupItems()` and `parseBackupContent()`).
- Stores:
  - `font_size`: `Int` (`0` = Small 14px, `1` = Normal 17px, `2` = Large 21px, `3` = Extra Large 26px; defaults to mapping from `FontSizeHelper.getSavedSize(context)` when unset).
  - `reading_theme`: `Int` (`0` = System, `1` = Light, `2` = Sepia, `3` = Dark).
  - `reading_positions`: JSON object mapping a stable book key (SHA-256 of normalized path / SAF URI, or `network:<cleanFileName>:<fileSize>` for `ufm_open_*` cached files) to `{ "c": chapterIndex, "r": scrollRatio, "t": timestampMs }`, capped at 200 most recently read books.
- Scroll progress is computed as `scrollRatio = webView.scrollY / maxScrollY.coerceAtLeast(1)` (`0f..1f`), saved in `onPause()` and on chapter switch, and restored after `onPageFinished` + content layout settles (via `webView.postDelayed` / `onNewPicture` / `postVisualStateCallback`).
- Changing Font Size or Reading Theme in the Reading Settings dialog saves the current `scrollRatio`, reloads the current chapter from the local `EpubAssetInterceptor` (instant, zero network, zero disk extraction), and restores `scrollRatio`.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/EpubAssetInterceptor.kt` — Virtual-origin asset loader & HTML/CSS injector
- **What:** Encapsulates virtual HTTPS URL construction (`https://appassets.androidplatform.net/epub/...`), RFC 3986 segment encoding/decoding, MIME type detection, `.xhtml`/`.html` → `text/html` serving with injected theme/font CSS, canonical path containment checks, internal chapter link resolution, and external request blocking.
- **Key details:** Pure Kotlin logic (no `android.util.Log`), testable under plain JUnit for URL encoding/decoding, MIME lookup, CSS injection, path containment, and chapter link resolution.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/EpubPreferencesManager.kt` — EPUB reader preferences & per-book position storage
- **What:** Manages `epub_reader_prefs` SharedPreferences: font size (`FONT_SMALL..FONT_XLARGE`), reading theme (`THEME_SYSTEM`, `THEME_LIGHT`, `THEME_SEPIA`, `THEME_DARK`), and per-book reading position (chapter index + scroll ratio, LRU-capped at 200 entries).
- **Key details:** Exports `PREFS_NAME = "epub_reader_prefs"`, `ReadingTheme`, `FontSize`, `ReadingPosition(chapterIndex, scrollRatio)`, `buildBookKey(filePath, contentUri, fileSize)`.

### `app/src/main/res/layout/item_epub_toc_chapter_tv.xml` — TV 3-state TOC chapter row
- **What:** Android TV Table of Contents row adhering to `UFMStandard`.
- **Key details:** `LinearLayout` with `android:background="@drawable/selector_tv_list_item"`, `android:focusable="true"`, `android:focusableInTouchMode="false"`, `TextView` using `android:textColor="@color/tv_button_text_selector"`, active indicator `ImageView` (`ic_check`). Uses `itemView.isSelected = isActive` so Focused (yellow + dark text), Selected/Checked (accent surface + 2dp border + white text), and Unfocused (crisp white text) all work automatically.

### `app/src/main/res/layout/dialog_epub_settings.xml` — Mobile Reading Settings glass dialog
- **What:** UFMStandard glass dialog (`@drawable/bg_dialog_glass`) for adjusting Font Size (4 options) and Reading Theme (4 options) with embedded `Close` button.
- **Key details:** Uses `@drawable/bg_reindex_option_card` interactive option cards (no legacy `RadioButton`s), 40dp frosted icon header using existing `@drawable/ic_font_size`, and embedded `MaterialButton` close action.

### `app/src/main/res/layout/dialog_epub_settings_tv.xml` — TV Reading Settings glass dialog (650dp)
- **What:** UFMStandard TV glass dialog (`650dp` wide, `@drawable/bg_dialog_glass`) for adjusting Font Size and Reading Theme via D-pad.
- **Key details:** All 4 Font Size options and 4 Reading Theme options are `MaterialButton`s with `android:background="@drawable/bg_tv_button_selector"`, `app:backgroundTint="@null"`, `android:textColor="@color/tv_button_text_selector"`, `android:fontFamily="sans-serif-bold"`, `android:focusable="true"`, and `isSelected = true` on the active choice. Embedded `Close` `MaterialButton` with `@drawable/selector_tv_button` + `app:backgroundTint="@null"` + `@color/tv_button_text_selector`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/EpubParserTest.kt` — Plain-JUnit parser test suite
- **What:** Comprehensive unit tests creating real ZIP/EPUB fixtures in temp directories covering standard EPUB 2/3, WebToEpub EPUB 2/3 quirks (BOM, `&nbsp;` entities in `nav.xhtml`, namespace-prefixed `epub:type="toc"`, nested `<a><span>` titles, `#`/`?`/`%`/`+`/spaces/Unicode paths, `../` relative paths, `linear="no"` fallback, 500-chapter spine), case-insensitive `container.xml`, Zip Slip rejection, and corrupt file handling.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/EpubAssetInterceptorTest.kt` — Plain-JUnit asset resolver & CSS injector tests
- **What:** Unit tests for RFC 3986 path segment encoding/decoding (preserving `+`, handling `#`/`?`/`%`/spaces/Unicode), MIME type resolution (`.xhtml` → `text/html`), `<head>` CSS injection, path traversal rejection, internal link-to-chapter resolution (with `#fragment`), and external host blocking.

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/EpubParser.kt` — Resilient WebToEpub & EPUB 2/3 parser
- **What:** Replace `ZipInputStream` with `ZipFile` (local) + Commons Compress `ZipArchiveInputStream(allowStoredEntriesWithDataDescriptor = true)` (SAF); replace `android.util.Xml` with `XmlPullParserFactory`; add UTF-8 BOM stripping, HTML entity preprocessing for XML parsing, local-name attribute matching, nested inner-text extraction, RFC 3986 percent-decoding (without `+` → space), case-insensitive `container.xml` + `.opf` fallback, `linear="no"` / manifest fallback, `.htm` support, and canonical Zip Slip containment on both ZIP entries and OPF hrefs.
- **Key details:** Add `relativePath: String` (POSIX relative path from `destDir`) to `EpubChapter` alongside `absolutePath: String` so `EpubAssetInterceptor` can construct virtual URLs and map internal links directly to chapter indices.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/EpubViewerActivity.kt` — Scrolling, Asset Interceptor, Settings, Position Persistence & TV Polish
- **What:**
  - Read `EXTRA_FILE_PATH` and optional `EXTRA_CONTENT_URI` from intent; compute stable book key via `EpubPreferencesManager.buildBookKey(...)`.
  - Configure `WebView` with `javaScriptEnabled = false`, `allowFileAccess = false`, `builtInZoomControls = false`, `displayZoomControls = false`, and `EpubAssetInterceptor` in `WebViewClient.shouldInterceptRequest` + internal link navigation in `shouldOverrideUrlLoading`.
  - Remove the racy `injectStyles()` JS toggle completely; apply theme/font CSS cleanly via `EpubAssetInterceptor` and update `webView` background color to match the active reading theme.
  - Wire Android TV `scrollContainer.setOnKeyListener` for `DPAD_UP`, `DPAD_DOWN`, `PAGE_UP`, `PAGE_DOWN`, `CHANNEL_UP`, `CHANNEL_DOWN`, and `DPAD_LEFT`/`DPAD_RIGHT` escape, with smooth `ObjectAnimator` scrolling and `scrollContainer.requestFocus()` on initial load.
  - Add scroll progress listener (`setOnScrollChangeListener`) updating a subtle horizontal chapter progress bar and tracking `currentScrollRatio`.
  - Save & restore reading position (`chapterIndex` + `scrollRatio`) via `EpubPreferencesManager` (in `onPause()` / chapter change) and `onSaveInstanceState` / `onConfigurationChanged`.
  - Wire `btnReadingSettings` to open `dialog_epub_settings` / `dialog_epub_settings_tv` with immediate live re-render preserving `scrollRatio`.
  - Update `showTocSheet()` to use `item_epub_toc_chapter_tv` on TV (`isSelected = isActive`), auto-scroll `rvChapters` to `currentChapterIndex`, and request focus on the active row on TV.
  - Update Previous/Next button enabled/alpha state cleanly (`isEnabled` + visual state).

### `app/src/main/res/layout/activity_epub_viewer.xml` — Mobile reader header & scrollbars
- **What:** Add `btnReadingSettings` (40dp frosted squircle using existing `@drawable/ic_font_size`, `@color/mobile_icon_tint`) next to `btnToc`; add subtle `chapterProgressBar` (2dp horizontal); add `android:scrollbars="vertical"` and `android:fadeScrollbars="true"` on `webView`.

### `app/src/main/res/layout/activity_epub_viewer_tv.xml` — TV reader header, focus order & 3-state buttons
- **What:**
  - Add `btnReadingSettings` (48dp `selector_tv_icon_btn` with `@drawable/ic_font_size`) next to `btnToc` in `layoutTvHeader`.
  - Add subtle `chapterProgressBar` (3dp horizontal).
  - Replace plain `<Button>` for `btnPrevChapter` and `btnNextChapter` with `<com.google.android.material.button.MaterialButton>` using `android:background="@drawable/selector_tv_button"`, `app:backgroundTint="@null"`, `android:textColor="@color/tv_button_text_selector"`, `android:fontFamily="sans-serif-bold"`, fixing the washed-out white-on-bright-highlight contrast bug from `images/a.jpeg`.
  - Set explicit `nextFocusUp` / `nextFocusDown` between header, `scrollContainer`, and bottom bar.

### `app/src/main/res/layout/dialog_epub_toc.xml` & `app/src/main/res/layout/dialog_epub_toc_tv.xml` — Scrollbars & TV button standard
- **What:**
  - Add `android:scrollbars="vertical"` and `android:fadeScrollbars="true"` on `rvChapters` in both layouts.
  - In `dialog_epub_toc_tv.xml`, upgrade `btnCancel` to `MaterialButton` with `app:backgroundTint="@null"`, `android:background="@drawable/selector_tv_button"`, `android:textColor="@color/tv_button_text_selector"`, `android:fontFamily="sans-serif-bold"`.

### `app/src/main/AndroidManifest.xml` — Preserve WebView & temp extraction across rotation
- **What:** Add `android:configChanges="orientation|screenSize|screenLayout|smallestScreenSize"` to `EpubViewerActivity` (lines 1214–1216), matching `ImageViewerActivity`, so rotating a phone does not destroy/delete and re-extract large WebToEpub archives.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` — Backup registration
- **What:** Register `EpubPreferencesManager.PREFS_NAME` (`"epub_reader_prefs"`) in `getAvailableBackupItems()` (~line 338) and `parseBackupContent()` (`prefsMapping`, ~line 799) with `R.string.backup_pref_epub_reader`.

### `app/src/main/res/values/strings.xml` — Localized strings
- **What:** Add new translatable string resources (no existing strings modified, so no stale-translation deletions needed):
  - `epub_reading_settings` ("Reading Settings")
  - `epub_font_size` ("Font Size")
  - `epub_font_small`, `epub_font_normal`, `epub_font_large`, `epub_font_xlarge`
  - `epub_theme` ("Reading Theme")
  - `epub_theme_system`, `epub_theme_light`, `epub_theme_sepia`, `epub_theme_dark`
  - `backup_pref_epub_reader` ("EPUB Reader Settings & Progress")
- Final implementation task will run `python -u translate_strings.py verify` per `CLAUDE.md`.

---

## Data Model

### `EpubParser.EpubChapter` (updated)
```kotlin
data class EpubChapter(
    val id: String,
    val title: String,
    val absolutePath: String,
    val relativePath: String   // POSIX relative path from extraction root, e.g. "OEBPS/Text/Chapter 1.xhtml"
)
```

### `EpubPreferencesManager` (new)
```kotlin
enum class ReadingTheme(val id: Int) { SYSTEM(0), LIGHT(1), SEPIA(2), DARK(3) }
enum class FontSize(val id: Int, val px: Int) { SMALL(0, 14), NORMAL(1, 17), LARGE(2, 21), XLARGE(3, 26) }
data class ReadingPosition(val chapterIndex: Int, val scrollRatio: Float)
```
Stored in `SharedPreferences("epub_reader_prefs")`:
- `"font_size"` (`Int`)
- `"reading_theme"` (`Int`)
- `"reading_positions"` (`String` — compact JSON object `{ "<bookKey>": { "c": 3, "r": 0.42, "t": 1735123456789 } }`, max 200 entries)

---

## Dependencies
- **No new third-party dependencies required.**
- Reuses existing project dependencies already in `app/build.gradle.kts`:
  - `org.apache.commons:commons-compress:1.28.0` (for SAF `ZipArchiveInputStream` with `allowStoredEntriesWithDataDescriptor = true`)
  - `com.google.code.gson:gson:2.11.0` or `org.json.JSONObject` (for compact position JSON)
  - Existing built-in drawable `@drawable/ic_font_size` (no new icon registration needed).
- Zero ProGuard/R8 rule additions needed; zero impact on R8 optimization scores or FOSS/F-Droid compliance.

---

## Test Plan
1. **Unit Tests (Plain JUnit — `./gradlew testMobileGoogleDebugUnitTest`):**
   - `EpubParserTest`: verify standard EPUB 2 & EPUB 3, WebToEpub EPUB 2 & EPUB 3 fixtures (BOM, `&nbsp;` entities in `nav.xhtml`, `epub:type="toc"`, nested `<a><span>`, `#`/`?`/`%`/`+`/spaces/Unicode paths, `../` relative paths, `linear="no"` fallback, 500-chapter spine), case-insensitive `container.xml`, Zip Slip rejection, and corrupt archive handling.
   - `EpubAssetInterceptorTest`: verify RFC 3986 segment encoding/decoding, `.xhtml` → `text/html` MIME override, `<head>` CSS injection for Light/Sepia/Dark themes, canonical containment, internal chapter/anchor resolution, and external host blocking.
2. **Build Verification (All Flavours):**
   - `./gradlew assembleMobileGoogleDebug assembleTvGoogleDebug assembleMobileFossDebug`
3. **Manual Verification (Android TV & Mobile):**
   - **TV Scrolling (FR-01, FR-02):** Open a long chapter on Android TV → verify `scrollContainer` gets focus → D-pad Down/Up scrolls smoothly, hold-to-scroll is fluid, Page Up/Down scrolls by ~1 viewport, Up at top escapes to header, Down at bottom escapes to `Previous`/`Next chapter`, Left/Right escapes cleanly.
   - **Mobile Scrolling (FR-03):** Open a long chapter on Mobile → verify smooth touch drag/fling, no clipped bottom lines, no horizontal overflow, rotation preserves chapter & scroll position.
   - **WebToEpub Compatibility (FR-04..FR-08):** Open real WebToEpub EPUB 2 & EPUB 3 files (including special chars in filenames and embedded images) → verify all chapters load, TOC matches, images display, internal links jump to target chapter, external links are blocked.
   - **Reading Polish (FR-09..FR-11):** Close and reopen an EPUB → resumes exact chapter & scroll ratio; change Font Size and Theme (System/Light/Sepia/Dark) → updates live without losing place; verify `EPUB Reader Settings & Progress` appears in Settings Backup/Restore.
   - **TV 3-State Focus/Readability (FR-12):** Verify Focused (yellow fill + dark text/icons), Selected/Checked (accent surface + 2dp border + white text), and Unfocused (frosted glass + crisp white text/icons) on `Previous chapter`, `Next chapter`, TOC rows, and Reading Settings options (including with Colorblind Palette enabled).

---

## Risks & Mitigations
- **Risk: `WebView.canScrollVertically()` or `scrollY` precision on chapters with CSS `height: 100%` or `overflow: hidden`:**
  - *Mitigation:* Injected reader CSS explicitly sets `html, body { height: auto !important; min-height: 0 !important; overflow-y: visible !important; overflow-x: hidden !important; }` so book stylesheets cannot lock scrolling or distort `contentHeight`.
- **Risk: Scroll position restoration racing WebView layout/image loading:**
  - *Mitigation:* Restore `scrollRatio` via `WebView.postVisualStateCallback` (API 23+) with a fallback `postDelayed` check once `contentHeight > 0`, and re-apply once if images expand layout height slightly.
- **Risk: Large WebToEpub books (500+ chapters / many images) slow to extract on open:**
  - *Mitigation:* Extract on `Dispatchers.IO` with buffered 32 KB streams and `ZipFile`, showing `progressBar`; keep `tempDir` across screen rotations via `android:configChanges`.
- **Risk: Inline book CSS overriding Dark/Sepia text or background colors:**
  - *Mitigation:* Injected `<style id="ufm-epub-theme">` targets `html, body` and descendants (`p, div, span, li, blockquote, h1..h6, td, th`) with `!important` text color and transparent child backgrounds while leaving `img`, `svg`, and `a` properly styled.
- **Risk: `UFMStandard` / TV focus regression on dialogs or buttons:**
  - *Mitigation:* Use `MaterialButton` with `app:backgroundTint="@null"`, `@drawable/selector_tv_button` / `@drawable/bg_tv_button_selector`, `@color/tv_button_text_selector`, and `@drawable/selector_tv_list_item` everywhere on TV.
