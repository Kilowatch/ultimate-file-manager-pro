# Code Review: EPUB Reader Scrolling, WebToEpub Compatibility & Reader Polish

## Summary
Reviewed all newly created and modified files (`EpubParser.kt`, `EpubAssetInterceptor.kt`, `EpubPreferencesManager.kt`, `EpubViewerActivity.kt`, `SettingsBackupManager.kt`, `AndroidManifest.xml`, and all 7 EPUB layouts) via two parallel adversarial reviews covering Core/Security and UI/TV Focus/Lifecycle. The overall architecture (virtual HTTPS origin, pure-JVM parser, 3-state TV controls, and Backup registration) is sound, and the review surfaced 6 Critical, 14 Major, 13 Minor, and 5 Suggestion items — all of which are pre-approved and applied immediately before Polish & Testing.

## Findings

### 🔴 Critical
1. **[EpubPreferencesManager.kt:120-124]** `Float.NaN.coerceIn(0f, 1f)` returns `Float.NaN`, causing `JSONObject.put("r", Double.NaN)` to throw an uncaught `JSONException`. — *Fix:* Guard with `if (scrollRatio.isFinite()) scrollRatio.coerceIn(0f, 1f) else 0f`.
2. **[EpubParser.kt:17-19,529-534]** `XmlPullParserFactory.newInstance()` resolves to the unmocked `android.jar` stub in plain JUnit tests (no `kxml2`/`xpp3` test dep). — *Fix:* Switch XML parsing to JDK-standard `javax.xml.parsers.DocumentBuilderFactory` with explicit XXE/DTD hardening (`disallow-doctype-decl`, external entities disabled) — works natively on Android API 1+ and plain JVM JUnit with zero new dependencies.
3. **[EpubAssetInterceptor.kt:255-281]** Uncaught `IOException`/`FileNotFoundException` in `intercept()` on Chromium's IO thread if `tempDir` is deleted during `onDestroy()`. — *Fix:* Wrap local file reads/streams in `try { ... } catch (_: IOException) { return emptyResponse(404, "Not Found") }`.
4. **[activity_epub_viewer_tv.xml:25-37,68-97]** TV header icons (`btnBack`, `btnReadingSettings`, `btnToc`) use static white vector fill without `app:tint`, rendering white-on-yellow when focused. — *Fix:* Add `app:tint="@color/tv_button_text_selector"`.
5. **[EpubViewerActivity.kt:231-238,268-283]** TV `KEYCODE_DPAD_DOWN` can trap focus if `canScrollVertically(1)` is true while `smoothScrollWebView` clamps `targetY == currentY` (and uses deprecated `webView.scale`). — *Fix:* Return `Boolean` from `smoothScrollWebView` (`false` if no movement) and use `resources.displayMetrics.density`.
6. **[dialog_epub_toc.xml:70, dialog_epub_toc_tv.xml:57]** `android:maxHeight` on `RecyclerView` is silently ignored by Android, pushing the TV Close button off-screen on 100+ chapter WebToEpub books. — *Fix:* Use `ConstraintLayout` with `app:layout_constraintHeight_max` + `app:layout_constraintHeight_default="wrap"` (or bounded height in dialog).

### 🟠 Major
7. **[EpubParser.kt:537, EpubAssetInterceptor.kt:256]** Unbounded `readBytes()` / `readText()` risks OOM on crafted oversized XML/HTML files. — *Fix:* Cap XML metadata reads at 16 MB and HTML style-injection reads at 32 MB.
8. **[EpubParser.kt:132-197]** No ZIP entry count cap (entry-count zip bomb) and dirty `canonicalDest` on `ZipFile` → `ZipArchiveInputStream` fallback. — *Fix:* Add `MAX_ENTRY_COUNT = 20_000` and clean `canonicalDest` before fallback.
9. **[EpubParser.kt:64,250,529-549]** `DOCTYPE_REGEX` truncates internal DTD subsets and is skipped for `container.xml`. — *Fix:* Strip subset-aware `DOCTYPE` on all XML inputs and enforce `DocumentBuilderFactory` XXE/DTD hardening.
10. **[EpubParser.kt:225-232]** `sanitizeZipEntry` permits `"."` resolving to `canonicalDest` itself. — *Fix:* Require strict `dest.path.startsWith(prefix)` and skip `"."`.
11. **[EpubParser.kt:577-589]** `decodeUriPath` splits UTF-16 surrogate pairs when `%` is also present. — *Fix:* Handle surrogate pairs together.
12. **[EpubAssetInterceptor.kt:42-45,175-199]** Self-closing XHTML `<title/>` / `<script .../>` served as `text/html` swallows `<body>`; `</head>` inside HTML comments misplaces CSS. — *Fix:* Normalize self-closing `<title/>` / `<script .../>` and inject outside HTML comments.
13. **[EpubAssetInterceptor.kt:247-291]** `intercept()` directly constructs `WebResourceResponse`, preventing plain-JUnit tests. — *Fix:* Extract pure-JVM `resolveAsset(scheme, host, rawPath): AssetResult` sealed class.
14. **[EpubViewerActivity.kt:292-330]** Stale `VisualStateCallback` on rapid chapter switches or post-`onDestroy()`, and `secondPass` can yank back manual user scroll. — *Fix:* Monotonic `scrollRestoreGeneration` ID, `isFinishing || isDestroyed` guard, and cancel `secondPass` on manual scroll.
15. **[EpubViewerActivity.kt:460-463,546-549,709-718]** Open dialogs not tracked/dismissed in `onDestroy()` (`WindowLeaked` + double-tap stacking). — *Fix:* Track `activeDialog: AlertDialog?` and dismiss cleanly.
16. **[EpubViewerActivity.kt:80,351-356,721-724]** `tempDir` race between `Dispatchers.IO` extraction and `onDestroy()` cleanup. — *Fix:* `@Volatile private var tempDir`, allocate before launch, clean up if destroyed after parse.
17. **[dialog_epub_toc.xml:11-21]** Bottom-sheet layout (`bg_bottom_sheet_glass` + drag handle) displayed inside centered `MaterialAlertDialogBuilder`. — *Fix:* Convert to `UFMStandard` glass dialog (`bg_dialog_glass`) with embedded Close button.
18. **[dialog_epub_toc_tv.xml:8, dialog_epub_settings_tv.xml:9]** `LayoutInflater.inflate(res, null)` discards root `650dp` width on TV dialogs. — *Fix:* Apply `dialog.window?.setLayout((650 * density).toInt(), WRAP_CONTENT)` after `dialog.show()` on TV.
19. **[EpubViewerActivity.kt:252-263,560-585, activity_epub_viewer_tv.xml:125-146]** TV focus gaps: add `descendantFocusability="blocksDescendants"` on `scrollContainer`, dynamic `nextFocusDownId` on last chapter, 1-chapter Left/Right guard, TOC dismiss/selection focus restore, and `doOnLayout` for TV active TOC focus.
20. **[EpubViewerActivity.kt:690-718]** WebView lifecycle: forward `onPause()`/`onResume()`, detach from parent + clear listener/interceptor before `destroy()`, and defer `onConfigurationChanged` restore via `doOnNextLayout`.

### 🟡 Minor
21. **[EpubParser.kt:424-447]** Scope `parseNcx` strictly to `<navMap>` / `<navPoint>` / `<navLabel>` so `<docTitle>`/`<docAuthor>` cannot leak into chapter titles.
22. **[EpubParser.kt:465-468]** Support EPUB 3.2 `role="doc-toc"` and exact token matching for `toc` in `parseNavDoc`.
23. **[EpubAssetInterceptor.kt:85-99,247-250]** Strip `"."` segments in `decodeVirtualPath` and validate `scheme == VIRTUAL_SCHEME`.
24. **[EpubAssetInterceptor.kt:263,276]** Add defense-in-depth `Content-Security-Policy` and `X-Content-Type-Options: nosniff` headers.
25. **[EpubAssetInterceptor.kt:126-151]** Override fixed publisher `p`/`div`/`li` font sizes with `font-size: inherit !important` so Font Size settings work on all books.
26. **[EpubParser.kt:206]** Fix `if (read <= 0)` → `if (read < 0)` in `copyWithLimit`.
27. **[EpubPreferencesManager.kt:149]** Replace `String.format("%02x", b)` with lookup table (no `DefaultLocale` lint).
28. **[EpubAssetInterceptor.kt:226]** Cache `canonicalRoot` via `by lazy`.
29. **[EpubPreferencesManager.kt:112-144]** Annotate `savePosition` with `@Synchronized`.
30. **[dialog_epub_settings_tv.xml, activity_epub_viewer_tv.xml, dialog_epub_toc_tv.xml]** Set `android:insetTop="0dp"`, `android:insetBottom="0dp"` on TV `MaterialButton`s and `maxLines="1"`, `ellipsize="end"`, `paddingHorizontal="8dp"` on TV settings option buttons.
31. **[activity_epub_viewer.xml, dialog_epub_settings.xml, EpubViewerActivity.kt]** Accessibility: 44–48dp mobile nav buttons, `isSelected = isActive` on mobile TOC rows, `importantForAccessibility="no"` on `chapterProgressBar`, align TV `btnBack` to `@string/cd_back`.
32. **[EpubViewerActivity.kt:434,561]** Remove redundant double `saveCurrentPosition()` calls.
33. **[EpubViewerActivity.kt:623]** Use `holder.bindingAdapterPosition` in `TocAdapter`.

### 🔵 Suggestions
34. **[EpubAssetInterceptor.kt:125-171]** Validate hex color format and clamp `fontSizePx` in `buildStyleTag`.
35. **[EpubParser.kt:27-60]** Expand `HTML_ENTITIES` with common Latin-1 accented characters so non-English TOC titles aren't mangled.
36. **[SettingsBackupManager.kt:378,803]** Import `EpubPreferencesManager` instead of repeating FQN inline.
37. **[EpubViewerActivity.kt:410,412]** Dim parent `FrameLayout` on mobile for disabled Prev/Next buttons.
38. **[activity_epub_viewer_tv.xml:145]** Keep `fadeScrollbars="false"` on TV full-screen WebView to match sibling TV viewers (`activity_pdf_viewer_tv.xml`, `activity_policy_tv.xml`).

## Verdict
**Apply all findings immediately (pre-approved per task list), then proceed to Polish & Testing.**
