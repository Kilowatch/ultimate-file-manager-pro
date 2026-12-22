# Code Review: Custom Canvas Home Screen (Mobile-Only)

## Summary
Audited all newly created Custom Canvas files (`canvas/*.kt`, `viewer/PdfThumbnailHelper.kt`, layouts) and integration edits (`StorageBrowserActivity.kt`, `MainMenuViewModeActivity.kt`, `SettingsBackupManager.kt`). Architecture, R8 hygiene (manual `org.json`, zero reflection), plain-JUnit separation (zero `android.util.Log` in pure logic), `UFMStandard` glass sheets/dialogs, and `registerForActivityResult` timing are all strong. However, parallel review caught **3 Critical**, **12 Major**, and multiple **Minor / Suggestion** items — all approved by the user to be fixed before running `T023`.

## Findings

### 🔴 Critical
1. **[CanvasStyleSheet.kt:140 / sheet_canvas_style.xml:118 / CustomCanvasController.kt:555]** Polaroid tilt `-2.5f` on `Slider(stepSize="1")` throws `IllegalStateException`. *Fix:* Set `stepSize="0.5"` and snap value to `0.5f` step.
2. **[CustomCanvasController.kt:167-172]** `scrollView.doOnLayout { renderGrid() }` recurses synchronously if laid out with `width == 0`. *Fix:* Use a guarded `OnLayoutChangeListener` that fires only when `availW > 0`.
3. **[CustomCanvasController.kt:633-636]** Unbounded `input.readBytes()` before size check risks OOM on large files. *Fix:* Stream in 8 KB chunks into `ByteArrayOutputStream` and abort immediately if exceeding `maxBytes`.

### 🟠 Major
1. **[CanvasPresetCodec.kt:247-270]** `buildImportPreview` skips sensitivity checks on `targetUri` / `storageMountPath` / `tileId` and leaves sensitive strings on placeholder cards. *Fix:* Check all fields and strip sensitive fields when marking placeholders.
2. **[CanvasModels.kt:180,205]** `polaroidTiltDeg` allows `NaN` through `coerceIn`, causing `JSONException` on `toJson()`. *Fix:* Filter `.takeIf { it.isFinite() }` before `coerceIn`.
3. **[CanvasPresetCodec.kt:211-221]** `wallpaperBase64` / `wallpaperMime` lacks MIME allowlist & image magic-byte check. *Fix:* Restrict to `image/webp`, `image/png`, `image/jpeg` and validate PNG/JPEG/RIFF-WEBP headers.
4. **[CustomCanvasRepository.kt:162-170]** `readAssetBytes` performs blocking disk I/O without `withContext(Dispatchers.IO)`. *Fix:* Make it `suspend` with `withContext(Dispatchers.IO)`.
5. **[CustomCanvasController.kt:392,488,512]** `cleanupUnusedAssets` deletes assets still referenced by Undo/Redo stack. *Fix:* Pass union of referenced assets across current `state` + `undoRedo` stack (or expose `allStates()`).
6. **[CustomCanvasCardBinder.kt:129,162,181,260]** Uncancelled async coroutines & leaked Coil `Disposable`s on re-render. *Fix:* Track active `Job`s & `Disposable`s and cancel them before every re-render and on detach.
7. **[CustomCanvasCardBinder.kt:68-85]** SAF-only pinned folders/files/images (`targetPath == null`, valid `targetUri`) immediately show as "Tap to link". *Fix:* Treat valid `targetUri` or `coverAssetName` as non-missing.
8. **[CustomCanvasController.kt:646-652]** `buildAllKnownTiles` and `File.exists()` in `buildImportPreview` run on `Dispatchers.Main`. *Fix:* Move to `Dispatchers.IO`.
9. **[CustomCanvasView.kt:266-278]** Vertical drag intercepted by `NestedScrollView` before `dp(10)` threshold. *Fix:* Call `requestDisallowInterceptTouchEvent(true)` on `ACTION_DOWN` for selected cards in edit mode.
10. **[CustomCanvasController.kt:56-59]** Pending picker state lost on config change / recreation. *Fix:* Add `saveInstanceState`/`restoreInstanceState` hooks called from `StorageBrowserActivity`.
11. **[CustomCanvasController.kt:486,502,531,655]** Async asset copy mutates stale `state` after `suspend`. *Fix:* Apply pure state transforms against the latest `state` on `Main`.
12. **[CanvasWallpaperSheet.kt:132-133]** Unclamped `sliderBlur`/`sliderDim` values risk `IllegalStateException`. *Fix:* Clamp to `0..100` and `0..90` snapped to `5f`.

### 🟡 Minor
- `CanvasModels.kt`: redundant `.let` in `CanvasStyleConfig.fromJson`; deduplicate card IDs in `CanvasState.fromJson`; reject leading-dot names & non-ASCII chars in `isSafeAssetName`; cap lengths on `id`/`tileId`/`targetPath`/`targetUri`/`storageId`/`storageMountPath`.
- `CanvasPresetCodec.kt`: collapse empty `CardStyleOverride` to `null` in `redactSensitiveData`; add `ftps`, `dav`, `davs` to `VIRTUAL_SCHEMES`; override `equals`/`hashCode` on `PresetDecodeResult.Success`.
- `CanvasGridLayoutEngine.kt`: bound `effSpanY`; insert after target when dropping past center in `reorderCards`; reindex in `moveCardToIndex` early return; avoid allocating rows in `canPlace`.
- `CanvasUndoRedoStack.kt`: `require(maxHistory > 0)` and expose `allStates(): List<T>` for safe asset cleanup.
- `CustomCanvasRepository.kt`: synchronize `loadOrCreateDefault`; catch specific IO/Security exceptions; skip `.tmp` in `cleanupUnusedAssets`; guard `maxEdgePx <= 0`, recycle `decoded` in `finally`, check `scaled.compress(...)` return value.
- `PdfThumbnailHelper.kt`: catch specific exceptions and recycle `bitmap` on render failure.
- `CustomCanvasView.kt`: `minHeight = dp(28)` on W×H pill badge; remove unused `activeDragView`; make corner resize grips interactive (cycle size); add TalkBack accessibility actions.
- `CanvasWallpaperSheet.kt`: add `contentDescription` on gradient swatches.
- `CanvasStyleSheet.kt`: only write `opacityPercent`/`cornerRadiusDp`/`borderVisible` into `CardStyleOverride` when actually changed from global/existing value.
- `CanvasAddCardSheet.kt`: switch `TilePickerAdapter` to `ListAdapter` + `DiffUtil`.
- `CanvasPresetsSheet.kt`: set Reset confirmation button label to `@string/canvas_reset_default`.
- `CustomCanvasWallpaperLayer.kt`: check/handle slow `WallpaperManager.drawable` safely on background thread if needed.
- `CustomCanvasCardBinder.kt`: run `StatFs` off main thread (cached on IO).

### 🔵 Suggestions
- `StorageBrowserActivity.kt`: keep `OnBackPressedCallback` enabled only when `customCanvasController?.isEditMode() == true`.
- `CustomCanvasView.kt`: expand remove badge / grip hit targets via `TouchDelegate`.

## Verdict
**Fixing all approved findings now before proceeding to `T023`.**
