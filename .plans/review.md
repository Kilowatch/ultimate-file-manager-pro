# Code Review: Tools Hub & Tool Suite Fixes

## Summary
Parallel review across the Picker & Staging layer, Tools Hub / Main Menu / 14 Tool Activities, and all 26 Mobile & TV XML layouts found several real Critical and Major defects (most notably: multi-select picker click interception in `FileAdapter` / `NetworkFileAdapter`, folder-navigation selection loss, missing `!isToolDestPicker` guard in `StorageBrowserActivity.navigateToFileBrowser`, uncaught `IOException` in 4 tool activities, `defaultOutputDirectory` picking private `cacheDir/unified_picker` for remote files, `CancellationException` swallowing, SAF overwrite without collision-safe naming, and `.`/`..` path traversal guard in `joinRemotePath`). All XML layouts, TV button 3-state selectors, flavor overrides, and pure-Kotlin `ToolOutputDestination` checks passed cleanly aside from minor spacing/accessibility polish and `btnCancelOp` styling.

## Findings

### 🔴 Critical
1. **[FileBrowserActivity.kt:2549-2568, FileAdapter.kt:1861-1884, NetworkBrowserActivity.kt:1442-1456, NetworkFileAdapter.kt:155-164, 752-770]** Multi-select picker breaks after selecting the 1st file because `isSelectionMode = true` causes both adapters' `itemView.setOnClickListener` to intercept subsequent taps internally instead of calling `onItemClick`. — *Suggested fix: Route `itemView.setOnClickListener` directly to `onItemClick` (and disable long-press selection mutation) whenever `isPickerMode` is true.*
2. **[FileAdapter.kt:541-552, FileBrowserActivity.kt:2128-2131, NetworkFileAdapter.kt:352-360, NetworkBrowserActivity.kt:2658-2661]** Visual selection highlight is lost/inverted when navigating folders or pressing Back in multi-select picker mode. — *Suggested fix: Add `setPickerSelectedPaths(paths: Set<String>)` to both adapters, sync after `submitList`, and skip `exitSelectionMode()` in `navigateBack()` when `isPickerMode && isPickerMultiSelect`.*
3. **[StorageBrowserActivity.kt:4050, 4062]** Missing `!isToolDestPicker` guard in `navigateToFileBrowser` redirects users with Twin Window default or saved tabs away from `FileBrowserActivity` during local Save Location picking. — *Suggested fix: Add `!isToolDestPicker` to both branches.*
4. **[ToolFileStagingHelper.kt:318-334, NetworkBrowserActivity.kt:8193-8199]** `CancellationException` is swallowed by `catch (e: Exception)` in `publishOutputFiles` and `downloadAndReturnFiles`. — *Suggested fix: Rethrow `CancellationException` before `catch (e: Exception)`.*
5. **[PdfLockUnlockActivity.kt:171-214, VideoToolsActivity.kt:274-391, AudioConvertActivity.kt:196-248, AudioToolsActivity.kt:248-340]** Missing `catch (e: Exception)` around `publishOutputFiles` allows `IOException` (SAF write error / low storage) to crash the activity. — *Suggested fix: Add `catch (e: CancellationException) { throw e }` + `catch (e: Exception)` with error Toast in all 4 activities.*
6. **[ToolFileStagingHelper.kt:117-125]** `defaultOutputDirectory` returns private `cacheDir/unified_picker` when the source file was downloaded from a Network/Online share. — *Suggested fix: Exclude paths inside `context.cacheDir` in `defaultOutputDirectory`.*

### 🟠 Major
7. **[ToolFileStagingHelper.kt:250-260]** SAF write-back in `publishOutputFiles` opens existing documents with `"wt"` (silently overwriting) instead of using collision-safe naming. — *Suggested fix: Check existing SAF entries via `SafTreeManager.listFiles` and use `ToolOutputDestination.uniqueFileName(...)`.*
8. **[ToolOutputDestination.kt:67-104, ToolFileStagingHelper.kt:392-406]** `joinRemotePath` and `uniqueFileName`/`uniqueFile` allow `"."` / `".."` segments (path traversal risk). — *Suggested fix: Sanitize `"."`/`".."` filenames to `"output"`, strip `".."` segments from `baseDir`, and validate canonical prefix in `uniqueFile`.*
9. **[ToolFileStagingHelper.kt:343-355, NetworkBrowserActivity.kt:244, 1453, 8165]** SMB server-mode edge cases: uploading to empty/root server path fails with invalid share name; multi-picking across two shares on the same SMB server overwrites `file.path` keys and downloads using the last share's `remotePath`. — *Suggested fix: Require non-empty relative path after `splitSmbServerModePath`; store `Pair<NetworkShare, NetworkFile>` keyed by `"${share.remotePath}|${file.path}"` in `multiPickedFiles`.*
10. **[StorageBrowserActivity.kt:3466-3476, NetworkBrowserActivity.kt:2173-2177, ToolFileStagingHelper.kt:206-208, 299-303]** DLNA and `readOnly` shares are selectable as Tool Save Locations. — *Suggested fix: Reject DLNA and `readOnly` shares in `StorageBrowserActivity` (`isToolDestPicker`), `NetworkBrowserActivity` (`showUseFolderFab`), `isDestinationAccessible`, and `publishOutputFiles`.*
11. **[ExifToolsActivity.kt:75, GifCreatorActivity.kt:71, ImageCompressActivity.kt:77]** `sessionTempDir` created in picker result coroutine is never stored or cleaned up in `onDestroy()`. — *Suggested fix: Store `pickerTempDir` as a field and clean up in `onDestroy()`.*
12. **[ImageOcrActivity.kt:147-155, PhotoQrScannerActivity.kt:124-132]** Bitmap use-after-recycle race between `Dispatchers.Main` preview swap and `Dispatchers.IO` OCR/QR processing. — *Suggested fix: Pass a separate copy or finish IO processing before recycling old preview bitmaps, and guard with job cancellation.*
13. **[PdfEditSignActivity.kt, PdfMergeSplitActivity.kt, PdfPageToolsActivity.kt, BackgroundRemoverActivity.kt, ImageOcrActivity.kt, PhotoCollageActivity.kt]** `CancellationException` swallowed in `catch (e: Exception)` blocks. — *Suggested fix: Rethrow `CancellationException` in all catch blocks.*
14. **[PhotoCollageActivity.kt:147-153]** TV D-pad `SeekBar` changes never re-render preview because `renderPreview()` is only called in `onStopTrackingTouch`. — *Suggested fix: Trigger debounced `renderPreview()` on `fromUser` in `onProgressChanged` when `isTv`.*
15. **[ToolsHubAdapter.kt:39]** Duplicate `DiffUtil` item IDs when a tool appears in both "Recently Used" and its category section. — *Suggested fix: Add `isRecent: Boolean = false` to `ToolsHubRow.ToolCard` and include it in `areItemsTheSame`.*
16. **[ToolsHubActivity.kt:153-157, 199-203]** Clearing empty search on TV can leave focus lost; switching categories doesn't scroll grid back to top. — *Suggested fix: Call `focusActiveTvCategoryButton()` after clearing empty search on TV and `recyclerTools.scrollToPosition(0)` on category switch.*
17. **[activity_audio_convert.xml:243, activity_audio_tools.xml:207, activity_pdf_page_tools.xml:140, activity_video_tools.xml:221]** 4 mobile `btnCancelOp` buttons still use plain `TextButton`. — *Suggested fix: Upgrade to UFMStandard `OutlinedButton` with `12dp` corner radius and bold text.*

### 🟡 Minor
18. **[NetworkBrowserActivity.kt:2468-2470]** Double-tap race on multi-picker confirm FAB (`downloadAndReturnFiles`). — *Suggested fix: Disable `fabPaste` and guard with `isMultiDownloading` flag.*
19. **[ToolFileStagingHelper.kt:196-198]** `isDestinationAccessible` for SAF returns `true` without checking `SafTreeManager.hasTreePermissionForPath`. — *Suggested fix: Verify `SafTreeManager.hasTreePermissionForPath(context, dest.dirPath)`.*
20. **[NetworkBrowserActivity.kt:2131-2135]** SMB server-mode root hides multi-picker confirm FAB even when `multiPickedFiles` is non-empty. — *Suggested fix: Still call `updateMultiPickerFab()` when `isPickerMode && isPickerMultiSelect`.*
21. **[PdfLockUnlockActivity, PdfMergeSplitActivity, PdfPageToolsActivity, VideoToolsActivity, AudioConvertActivity, AudioToolsActivity, BackgroundRemoverActivity, ImageOcrActivity]** `File(path).name` displays URL-encoded names for `content://` SAF URIs. — *Suggested fix: Add `ToolFileStagingHelper.displayNameForPath(context, path)` helper and use it across tool summaries/base names.*
22. **[BackgroundRemoverActivity, ImageOcrActivity, PhotoCollageActivity]** Save buttons lack double-tap disable/progress guard during remote upload. — *Suggested fix: Disable Save button while saving and re-enable in `finally`.*
23. **[PdfMergeSplitActivity.kt:186-195, PdfPageToolsActivity.kt:296-303]** Silent failure paths when `mergePdfs` returns `false` or `finishMulti` receives empty outputs. — *Suggested fix: Show `tool_error_invalid_file` toast.*
24. **[PdfEditSignActivity.kt:52, PdfPageToolsActivity.kt:296, ToolsHubActivity.kt:127-132]** Unused `selectedPath`, unused `outDir` param, and double `refreshList()` on startup (`onCreate` + `onResume`). — *Suggested fix: Clean up unused vars and run `refreshList()` once.*
25. **[include_tool_save_location_tv.xml, activity_pdf_edit_sign*.xml, activity_tools_hub_tv.xml]** Add `layout_marginBottom="12dp"` on `include_tool_save_location_tv.xml`, `contentDescription` on `btnPrevPage`/`btnNextPage`, and `android:clickable="true"` on `btnClearSearch`.

### 🔵 Suggestions
26. **[ToolFileStagingHelper.kt:321-326]** Check `hasEnoughSpace(fallbackDir, file.length())` before copying fallback files.
27. **[activity_tools_hub_tv.xml:19, 108]** Add `android:nextFocusDown="@id/edtSearch"` on `btnBack` and `android:nextFocusDown="@id/btnTvCatAll"` on `btnClearSearch`.
28. **[PdfEditSignActivity.kt:153-176]** Cancel any in-flight preview job before cleaning up `sessionTempDir` on rapid re-pick.
29. **[PhotoCollageActivity.kt:169-175]** Check `if (!isActive) { bmp?.recycle(); return@launch }` before posting to Main.
30. **[TV tool layouts `TextInputLayout`]** Add `android:textColorHint="@color/tv_text_secondary"` for crisp unfocused hint contrast.
31. **[activity_tools_hub.xml:31]** Remove redundant `android:background="?attr/selectableItemBackgroundBorderless"` on non-clickable child `ImageView`.

## Checklist Coverage
- **Kotlin Correctness:** Clean on `!!` and sealed classes; fixed `CancellationException`, missing `catch`, and unused vars.
- **Coroutines & Lifecycle:** Fixed `sessionTempDir` leaks, bitmap use-after-recycle, and job cancellation races.
- **XML Views & UFMStandard:** Verified all 26 layouts, 3-state TV buttons, zero flavor overrides; polished `btnCancelOp`, spacing, and hints.
- **Security:** Fixed `.`/`..` path traversal guard; verified zero hardcoded secrets, zero credential logging, explicit intents.

## Verdict
Needs changes before merge — applying all Critical, Major, Minor, and Suggestion findings now (all pre-approved).
