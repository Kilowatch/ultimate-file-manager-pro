package za.kilowatch.ultimatefilemanager.canvas

import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.ImageButton
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnLayout
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.storage.CustomTileManager
import za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import androidx.core.content.FileProvider
import za.kilowatch.ultimatefilemanager.storage.StorageItem
import za.kilowatch.ultimatefilemanager.storage.TileColorBottomSheet
import za.kilowatch.ultimatefilemanager.storage.TileColorConfig
import za.kilowatch.ultimatefilemanager.storage.TileColorManager
import za.kilowatch.ultimatefilemanager.storage.TileIconManager
import java.io.File
import java.util.UUID

/**
 * Coordinates the embedded mobile-only Custom Canvas Home Screen inside [StorageBrowserActivity].
 * Owns View <-> Edit Mode state, Undo/Redo stack, wallpaper & glass style sheets,
 * `.ufmcanvas` preset export/import with preview & Undo, and card tap routing.
 */
class CustomCanvasController(
    private val activity: AppCompatActivity,
    private val rootView: View,
    private val launchers: Launchers,
    private val onEditModeChanged: (Boolean) -> Unit,
    private val onTileClicked: (StorageItem) -> Unit,
    private val homeRecentFilesCallbacks: za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesCallbacks? = null,
    private val onHomeRecentSettingChanged: (() -> Unit)? = null
) : CustomCanvasView.Listener {

    private val wallpaperLayer: CustomCanvasWallpaperLayer = rootView.findViewById(R.id.canvasWallpaperLayer)
    private val scrollView: NestedScrollView = rootView.findViewById(R.id.canvasScrollView)
    private val canvasView: CustomCanvasView = rootView.findViewById(R.id.customCanvasView)
    private val editTopBar: View = rootView.findViewById(R.id.canvasEditTopBar)
    private val editBottomBar: View = rootView.findViewById(R.id.canvasEditBottomBar)
    private val btnToolEditTile: View = rootView.findViewById(R.id.btnCanvasToolEditTile)
    private val btnUndo: ImageButton = rootView.findViewById(R.id.btnCanvasUndo)
    private val btnRedo: ImageButton = rootView.findViewById(R.id.btnCanvasRedo)
    private val btnDone: View = rootView.findViewById(R.id.btnCanvasDone)

    private val binder = CustomCanvasCardBinder(activity, activity.lifecycleScope).apply {
        this.homeRecentFilesCallbacks = this@CustomCanvasController.homeRecentFilesCallbacks
        this.onRecentCardLongPress = { card -> onCardLongPress(card) }
    }
    private val undoRedo = CanvasUndoRedoStack<CanvasState>()

    fun updateHomeRecentFilesState(
        recentState: za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesState
    ) {
        binder.updateHomeRecentFilesState(recentState)
    }

    fun release() {
        binder.cancelActiveLoads()
    }

    private var state: CanvasState = CustomCanvasRepository.loadOrCreateDefault(activity)
    private var editMode: Boolean = false
    private var selectedCardId: String? = null
    private var knownTilesById: Map<String, StorageItem> = emptyMap()

    private var layoutWaitListener: View.OnLayoutChangeListener? = null
    private var pendingPickMode: PickMode = PickMode.NONE
    private var pendingRelinkCardId: String? = null
    private var pendingCoverCardId: String? = null
    private var pendingExportIncludeWallpaper: Boolean = true

    fun saveInstanceState(outState: android.os.Bundle) {
        outState.putString(KEY_PENDING_PICK_MODE, pendingPickMode.name)
        outState.putString(KEY_PENDING_RELINK_ID, pendingRelinkCardId)
        outState.putString(KEY_PENDING_COVER_ID, pendingCoverCardId)
        outState.putBoolean(KEY_PENDING_EXPORT_WP, pendingExportIncludeWallpaper)
    }

    fun restoreInstanceState(savedState: android.os.Bundle?) {
        if (savedState == null) return
        val name = savedState.getString(KEY_PENDING_PICK_MODE)
        pendingPickMode = PickMode.entries.firstOrNull { it.name == name } ?: PickMode.NONE
        pendingRelinkCardId = savedState.getString(KEY_PENDING_RELINK_ID)
        pendingCoverCardId = savedState.getString(KEY_PENDING_COVER_ID)
        pendingExportIncludeWallpaper = savedState.getBoolean(KEY_PENDING_EXPORT_WP, true)
    }

    private enum class PickMode {
        NONE,
        WALLPAPER,
        CARD_COVER,
        ADD_IMAGE_TILE,
        ADD_PINNED_FILE,
        ADD_PINNED_FOLDER,
        RELINK_FOLDER,
        RELINK_FILE,
        RELINK_IMAGE
    }

    class Launchers(
        val internalPicker: ActivityResultLauncher<Intent>,
        val importPreset: ActivityResultLauncher<Array<String>>,
        val exportPreset: ActivityResultLauncher<String>
    )

    private val internalPickerLauncher: ActivityResultLauncher<Intent> get() = launchers.internalPicker
    private val importPresetLauncher: ActivityResultLauncher<Array<String>> get() = launchers.importPreset
    private val exportPresetLauncher: ActivityResultLauncher<String> get() = launchers.exportPreset

    private fun launchInternalImagePicker() {
        val intent = Intent(activity, StorageBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_PICKER_MODE, true)
            putExtra(FileBrowserActivity.EXTRA_PICKER_EXTENSIONS, "png,jpg,jpeg,webp,gif,bmp,heic,heif,avif,jxl")
        }
        internalPickerLauncher.launch(intent)
    }

    private fun launchInternalFilePicker() {
        val intent = Intent(activity, StorageBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_PICKER_MODE, true)
        }
        internalPickerLauncher.launch(intent)
    }

    private fun launchInternalFolderPicker() {
        val intent = Intent(activity, StorageBrowserActivity::class.java).apply {
            putExtra(StorageBrowserActivity.EXTRA_LOCATION_PICKER, true)
        }
        internalPickerLauncher.launch(intent)
    }

    init {
        canvasView.listener = this
        btnUndo.setOnClickListener { performUndo() }
        btnRedo.setOnClickListener { performRedo() }
        btnDone.setOnClickListener { setEditMode(false) }

        rootView.findViewById<View>(R.id.btnCanvasToolAdd).setOnClickListener { showAddCardSheet() }
        rootView.findViewById<View>(R.id.btnCanvasToolWallpaper).setOnClickListener { showWallpaperSheet() }
        rootView.findViewById<View>(R.id.btnCanvasToolStyle).setOnClickListener { showStyleSheet() }
        rootView.findViewById<View>(R.id.btnCanvasToolPresets).setOnClickListener { showPresetsSheet() }
        btnToolEditTile.setOnClickListener { openSelectedTileEditor() }
        attachDraggableBar(editTopBar)
    }

    private fun attachDraggableBar(bar: View) {
        var downRawX = 0f
        var downRawY = 0f
        var startTx = 0f
        var startTy = 0f
        val touchSlop = android.view.ViewConfiguration.get(activity).scaledTouchSlop
        var dragging = false
        bar.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startTx = v.translationX
                    startTy = v.translationY
                    dragging = false
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                        dragging = true
                        v.elevation = 16f * activity.resources.displayMetrics.density
                    }
                    if (dragging) {
                        val maxTx = ((rootView.width - v.width) / 2f).coerceAtLeast(0f)
                        val minTx = -maxTx
                        val minTy = -v.top.toFloat()
                        val maxTy = (rootView.height - v.bottom).toFloat().coerceAtLeast(0f)
                        v.translationX = (startTx + dx).coerceIn(minTx, maxTx)
                        v.translationY = (startTy + dy).coerceIn(minTy, maxTy)
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    v.elevation = 8f * activity.resources.displayMetrics.density
                    if (!dragging) v.performClick()
                    dragging = false
                    true
                }
                else -> false
            }
        }
    }

    private fun updateContextualEditButton() {
        btnToolEditTile.visibility = if (editMode && selectedCardId != null) View.VISIBLE else View.GONE
    }

    private fun openSelectedTileEditor() {
        val selected = selectedCardId?.let { id -> state.cards.firstOrNull { it.id == id } } ?: return
        val editorKey = CustomCanvasCardBinder.editorKeyFor(selected)
        val knownTile = if (selected.type == CanvasCardType.MAIN_MENU_TILE) {
            knownTilesById[selected.tileId]
        } else {
            null
        }
        val defaultIconRes = when {
            knownTile != null -> knownTile.iconRes
            selected.type == CanvasCardType.PINNED_FOLDER -> R.drawable.ic_folder
            selected.type == CanvasCardType.PINNED_FILE -> R.drawable.ic_file
            selected.type == CanvasCardType.STORAGE_BAR -> R.drawable.ic_storage_internal
            selected.type == CanvasCardType.IMAGE_TILE -> R.drawable.ic_file_image
            selected.type == CanvasCardType.RECENT_FILES -> R.drawable.ic_history
            else -> R.drawable.ic_folder
        }
        val tileName = knownTile?.label?.ifBlank { selected.label } ?: selected.label
        val tileSubtitle = knownTile?.subtitle
        val config = TileColorManager.getTileColor(activity, editorKey)
        val customIconPath = TileIconManager.getTileIcon(activity, editorKey)
        val sheet = TileColorBottomSheet.newInstance(
            tileId = editorKey,
            tileName = tileName,
            tileIconRes = defaultIconRes,
            tileSubtitle = tileSubtitle,
            config = config,
            isListView = selected.spanX >= 2,
            customIconPath = customIconPath
        )
        sheet.setOnColorChangedListener { cfg ->
            TileColorManager.saveTileColor(activity, editorKey, cfg)
            refresh()
        }.setOnIconChangedListener { iconCfg ->
            if (iconCfg.selectedIconRes != 0) {
                TileIconManager.saveTileIconRes(activity, editorKey, iconCfg.selectedIconRes)
            } else if (!iconCfg.customIconPath.isNullOrEmpty()) {
                TileIconManager.saveTileIcon(activity, editorKey, iconCfg.customIconPath)
            } else {
                TileIconManager.clearTileIcon(activity, editorKey)
            }
            refresh()
        }.setOnResetListener {
            TileColorManager.saveTileColor(activity, editorKey, TileColorConfig())
            TileIconManager.clearTileIcon(activity, editorKey)
            refresh()
        }.setOnDoneListener {
            refresh()
        }
        sheet.show(activity.supportFragmentManager, "canvas_tile_color_editor")
    }

    fun isEditMode(): Boolean = editMode

    private fun loadAllCanvasTiles(): List<StorageItem> {
        val base = StorageBrowserActivity.buildAllKnownTiles(activity).toMutableList()
        val existingIds = base.map { it.id }.toMutableSet()
        val badgeCountsById = za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeManager.getAllUnseenCounts(activity)
        for (ct in CustomTileManager.loadCustomTiles(activity)) {
            if (!existingIds.add(ct.id)) continue
            val childIds = CustomTileManager.getChildTiles(activity, ct.id)
            val aggregatedBadge = za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeDiffEngine.aggregateCounts(
                childIds,
                badgeCountsById
            )
            base.add(
                StorageItem(
                    id = ct.id,
                    label = ct.title,
                    iconRes = if (ct.iconRes != 0) ct.iconRes else R.drawable.ic_folder,
                    totalBytes = 0,
                    usedBytes = 0,
                    mountPath = "",
                    isCustomTile = true,
                    badgeCount = aggregatedBadge,
                    subtitle = ct.subtitle.ifEmpty { null }
                )
            )
        }
        return base
    }

    private fun showLocalStoragePickerSheet(storages: List<StorageItem>) {
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(activity, R.style.UFM_Dialog)
        val root = android.view.LayoutInflater.from(activity)
            .inflate(R.layout.sheet_canvas_storage_picker, null)
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bottom = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom
            val basePad = (24 * activity.resources.displayMetrics.density).toInt()
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, basePad + bottom)
            insets
        }
        val listContainer = root.findViewById<android.widget.LinearLayout>(R.id.containerStoragePickerList)
        val inflater = android.view.LayoutInflater.from(activity)
        val iconTint = android.content.res.ColorStateList.valueOf(
            androidx.core.content.ContextCompat.getColor(activity, R.color.mobile_icon_tint)
        )
        for (item in storages) {
            val row = inflater.inflate(R.layout.item_canvas_tile_picker_row, listContainer, false)
            val icon = row.findViewById<android.widget.ImageView>(R.id.imgTileRowIcon)
            val title = row.findViewById<android.widget.TextView>(R.id.txtTileRowTitle)
            val sub = row.findViewById<android.widget.TextView>(R.id.txtTileRowSub)
            icon.setImageResource(item.iconRes)
            icon.imageTintList = iconTint
            title.text = item.label
            val subtitleText = item.subtitle?.takeIf { it.isNotBlank() } ?: item.mountPath
            sub.text = subtitleText
            sub.visibility = if (subtitleText.isBlank()) View.GONE else View.VISIBLE
            row.setOnClickListener {
                dialog.dismiss()
                addStorageBarCard(item)
            }
            listContainer.addView(row)
        }
        root.findViewById<View>(R.id.btnStoragePickerCancel).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun addStorageBarCard(storage: StorageItem?) {
        val mount = storage?.mountPath ?: android.os.Environment.getExternalStorageDirectory().absolutePath
        val card = CanvasCard(
            id = "card_${UUID.randomUUID().toString().take(8)}",
            type = CanvasCardType.STORAGE_BAR,
            label = storage?.label ?: activity.getString(R.string.canvas_default_internal_storage),
            storageId = storage?.id ?: "primary",
            storageMountPath = mount,
            orderIndex = state.cards.size,
            spanX = 4,
            spanY = 1
        )
        commitEdit(state.copy(cards = state.cards + card))
    }

    fun refresh() {
        val tiles = loadAllCanvasTiles()
        knownTilesById = tiles.associateBy { it.id }
        state = CustomCanvasRepository.loadOrCreateDefault(activity)
        val wpFallback = wallpaperLayer.apply(state.wallpaper)
        WallpaperContrastHelper.applyAdaptiveChrome(activity, state.wallpaper)
        if (wpFallback != null) {
            Toast.makeText(activity, wpFallback, Toast.LENGTH_SHORT).show()
        }
        renderGrid()
        updateUndoRedoButtons()
    }

    fun enterEditMode(preselectCardId: String? = null) {
        selectedCardId = preselectCardId
        setEditMode(true)
    }

    fun exitEditMode(): Boolean {
        if (!editMode) return false
        setEditMode(false)
        return true
    }

    private var pendingWallpaperPickedCallback: (() -> Unit)? = null

    fun launchGalleryWallpaperPicker(onApplied: (() -> Unit)? = null) {
        pendingWallpaperPickedCallback = onApplied
        pendingPickMode = PickMode.WALLPAPER
        launchInternalImagePicker()
    }

    fun showPresetsSheet() {
        CanvasPresetsSheet.show(activity, object : CanvasPresetsSheet.Callback {
            override fun onExportPreset(includeWallpaper: Boolean) {
                pendingExportIncludeWallpaper = includeWallpaper
                exportPresetLauncher.launch("ufm_layout.${CanvasPresetCodec.FILE_EXTENSION}")
            }

            override fun onImportPreset() {
                importPresetLauncher.launch(arrayOf("*/*"))
            }

            override fun onResetToDefault() {
                applyStateWithUndoSnapshot(CanvasDefaults.buildStarterState(activity))
                Snackbar.make(rootView, R.string.canvas_preset_applied, Snackbar.LENGTH_LONG)
                    .setAction(R.string.canvas_preset_undo_restore) {
                        val prev = CustomCanvasRepository.consumePreviousSnapshot(activity)
                        if (prev != null) {
                            state = prev
                            CustomCanvasRepository.save(activity, state)
                            wallpaperLayer.apply(state.wallpaper)
                            renderGrid()
                        }
                    }
                    .show()
            }
        })
    }

    fun updateBottomClearance(bottomPx: Int) {
        scrollView.setPadding(
            scrollView.paddingLeft,
            scrollView.paddingTop,
            scrollView.paddingRight,
            bottomPx.coerceAtLeast((88 * activity.resources.displayMetrics.density).toInt())
        )
    }

    private fun setEditMode(enabled: Boolean) {
        editMode = enabled
        if (!enabled) selectedCardId = null
        editTopBar.visibility = if (enabled) View.VISIBLE else View.GONE
        editBottomBar.visibility = if (enabled) View.VISIBLE else View.GONE
        val density = activity.resources.displayMetrics.density
        val topPad = if (enabled) (72 * density).toInt() else (12 * density).toInt()
        scrollView.setPadding(scrollView.paddingLeft, topPad, scrollView.paddingRight, scrollView.paddingBottom)
        if (!enabled) {
            editTopBar.translationX = 0f
            editTopBar.translationY = 0f
        }
        onEditModeChanged(enabled)
        updateContextualEditButton()
        renderGrid()
        updateUndoRedoButtons()
    }

    private fun buildDefaultRecentFilesCard(insertIndex: Int): CanvasCard {
        return CanvasCard(
            id = "recent_files_card",
            type = CanvasCardType.RECENT_FILES,
            label = activity.getString(R.string.main_menu_category_recent_files),
            orderIndex = insertIndex,
            spanX = 4,
            spanY = 2
        )
    }

    private fun insertRecentFilesCardInto(cards: List<CanvasCard>): List<CanvasCard> {
        val firstStorageIdx = cards.indexOfFirst { it.type == CanvasCardType.STORAGE_BAR }
        val insertIdx = if (firstStorageIdx >= 0) firstStorageIdx + 1 else 0
        val mutable = cards.toMutableList()
        mutable.add(insertIdx.coerceIn(0, mutable.size), buildDefaultRecentFilesCard(insertIdx))
        return CanvasGridLayoutEngine.reindex(mutable)
    }

    private fun renderGrid() {
        val availW = scrollView.width - scrollView.paddingLeft - scrollView.paddingRight
        if (availW <= 0) {
            if (layoutWaitListener == null) {
                val listener = object : View.OnLayoutChangeListener {
                    override fun onLayoutChange(
                        v: View, left: Int, top: Int, right: Int, bottom: Int,
                        oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int
                    ) {
                        val w = (right - left) - scrollView.paddingLeft - scrollView.paddingRight
                        if (w > 0) {
                            scrollView.removeOnLayoutChangeListener(this)
                            layoutWaitListener = null
                            renderGrid()
                        }
                    }
                }
                layoutWaitListener = listener
                scrollView.addOnLayoutChangeListener(listener)
            }
            return
        }

        val homeRecentsEnabled = za.kilowatch.ultimatefilemanager.indexing.recents.RecentsSettingsManager
            .isShowOnHomePageEnabled(activity)
        if (homeRecentsEnabled &&
            state.cards.none { it.type == CanvasCardType.RECENT_FILES } &&
            !za.kilowatch.ultimatefilemanager.indexing.recents.RecentsSettingsManager.isCanvasCardRemoved(activity) &&
            state.cards.size < CanvasState.MAX_CARDS
        ) {
            state = state.copy(cards = insertRecentFilesCardInto(state.cards))
            CustomCanvasRepository.save(activity, state)
        }

        val visibleState = if (homeRecentsEnabled) {
            state
        } else {
            state.copy(cards = state.cards.filterNot { it.type == CanvasCardType.RECENT_FILES })
        }

        canvasView.render(
            state = visibleState,
            editMode = editMode,
            selectedCardId = selectedCardId,
            knownTilesById = knownTilesById,
            binder = binder,
            availableWidthPx = availW
        )
    }

    private fun commitEdit(newState: CanvasState) {
        undoRedo.push(state)
        state = newState
        CustomCanvasRepository.save(activity, state)
        val wpFallback = wallpaperLayer.apply(state.wallpaper)
        WallpaperContrastHelper.applyAdaptiveChrome(activity, state.wallpaper)
        if (wpFallback != null) {
            Toast.makeText(activity, wpFallback, Toast.LENGTH_SHORT).show()
        }
        renderGrid()
        updateUndoRedoButtons()
    }

    private fun applyStateWithUndoSnapshot(newState: CanvasState) {
        CustomCanvasRepository.savePreviousSnapshot(activity, state)
        undoRedo.clear()
        state = newState
        CustomCanvasRepository.save(activity, state)
        wallpaperLayer.apply(state.wallpaper)
        renderGrid()
        updateUndoRedoButtons()
    }

    private fun syncRecentsRemovedFlag(previousState: CanvasState, nextState: CanvasState) {
        val hadRecent = previousState.cards.any { it.type == CanvasCardType.RECENT_FILES }
        val hasRecent = nextState.cards.any { it.type == CanvasCardType.RECENT_FILES }
        if (hadRecent != hasRecent) {
            za.kilowatch.ultimatefilemanager.indexing.recents.RecentsSettingsManager
                .setCanvasCardRemoved(activity, !hasRecent)
            onHomeRecentSettingChanged?.invoke()
        }
    }

    private fun performUndo() {
        val prev = undoRedo.undo(state) ?: return
        val oldState = state
        state = prev
        syncRecentsRemovedFlag(oldState, prev)
        CustomCanvasRepository.save(activity, state)
        wallpaperLayer.apply(state.wallpaper)
        renderGrid()
        updateUndoRedoButtons()
    }

    private fun performRedo() {
        val next = undoRedo.redo(state) ?: return
        val oldState = state
        state = next
        syncRecentsRemovedFlag(oldState, next)
        CustomCanvasRepository.save(activity, state)
        wallpaperLayer.apply(state.wallpaper)
        renderGrid()
        updateUndoRedoButtons()
    }

    private fun updateUndoRedoButtons() {
        btnUndo.alpha = if (undoRedo.canUndo) 1f else 0.35f
        btnUndo.isEnabled = undoRedo.canUndo
        btnRedo.alpha = if (undoRedo.canRedo) 1f else 0.35f
        btnRedo.isEnabled = undoRedo.canRedo
    }

    private fun showAddCardSheet() {
        if (state.cards.size >= CanvasState.MAX_CARDS) {
            Toast.makeText(
                activity,
                activity.getString(R.string.canvas_card_limit_reached, CanvasState.MAX_CARDS),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val allTiles = loadAllCanvasTiles()
        knownTilesById = allTiles.associateBy { it.id }

        val placedIds = buildSet {
            for (c in state.cards) {
                when (c.type) {
                    CanvasCardType.MAIN_MENU_TILE -> c.tileId?.takeIf { it.isNotBlank() }?.let { add(it) }
                    CanvasCardType.STORAGE_BAR -> c.storageId?.takeIf { it.isNotBlank() }?.let { add(it) }
                    else -> Unit
                }
            }
        }
        val availableTiles = allTiles.filterNot { it.id in placedIds }

        CanvasAddCardSheet.show(activity, availableTiles, object : CanvasAddCardSheet.Callback {
            override fun onPickPinnedFolder() {
                pendingRelinkCardId = null
                pendingPickMode = PickMode.ADD_PINNED_FOLDER
                launchInternalFolderPicker()
            }

            override fun onPickPinnedFile() {
                pendingRelinkCardId = null
                pendingPickMode = PickMode.ADD_PINNED_FILE
                launchInternalFilePicker()
            }

            override fun onPickImageTile() {
                pendingRelinkCardId = null
                pendingPickMode = PickMode.ADD_IMAGE_TILE
                launchInternalImagePicker()
            }

            override fun onAddStorageBar(storage: StorageItem?) {
                val localStorages = loadAllCanvasTiles().filter { item ->
                    item.isActualStorage &&
                        !item.isNetworkRoot &&
                        !item.isNetworkTile &&
                        !item.favoriteIsNetwork &&
                        item.mountPath.isNotBlank() &&
                        !item.mountPath.contains("://") &&
                        File(item.mountPath).exists()
                }
                if (localStorages.size > 1) {
                    showLocalStoragePickerSheet(localStorages)
                } else {
                    addStorageBarCard(localStorages.firstOrNull() ?: storage)
                }
            }

            override fun onAddRecentFilesCard() {
                val wasEnabled = za.kilowatch.ultimatefilemanager.indexing.recents.RecentsSettingsManager
                    .isShowOnHomePageEnabled(activity)
                za.kilowatch.ultimatefilemanager.indexing.recents.RecentsSettingsManager
                    .setShowOnHomePageEnabled(activity, true)
                if (state.cards.any { it.type == CanvasCardType.RECENT_FILES }) {
                    if (wasEnabled) {
                        Toast.makeText(activity, R.string.canvas_recent_files_already_added, Toast.LENGTH_SHORT).show()
                    }
                    renderGrid()
                } else {
                    commitEdit(state.copy(cards = insertRecentFilesCardInto(state.cards)))
                }
                onHomeRecentSettingChanged?.invoke()
            }

            override fun onAddMainMenuTile(tile: StorageItem) {
                val card = CanvasCard(
                    id = "card_${UUID.randomUUID().toString().take(8)}",
                    type = CanvasCardType.MAIN_MENU_TILE,
                    label = tile.label,
                    tileId = tile.id,
                    orderIndex = state.cards.size,
                    spanX = 2,
                    spanY = 1
                )
                commitEdit(state.copy(cards = state.cards + card))
            }
        })
    }

    private fun showWallpaperSheet() {
        CanvasWallpaperSheet.show(activity, state.wallpaper, object : CanvasWallpaperSheet.Callback {
            override fun onWallpaperChanged(config: CanvasWallpaperConfig) {
                commitEdit(
                    state.copy(
                        wallpaper = config,
                        style = state.style.copy(glassOpacityPercent = config.tileOpacityPercent)
                    )
                )
            }

            override fun onPickGalleryWallpaper() {
                pendingPickMode = PickMode.WALLPAPER
                launchInternalImagePicker()
            }
        })
    }

    private fun showStyleSheet() {
        val selected = selectedCardId?.let { id -> state.cards.firstOrNull { it.id == id } }
        if (selected != null) {
            CanvasStyleSheet.showForCard(activity, selected, state.style, object : CanvasStyleSheet.CardCallback {
                override fun onCardStyleChanged(updatedCard: CanvasCard) {
                    val updatedList = state.cards.map { if (it.id == updatedCard.id) updatedCard else it }
                    commitEdit(state.copy(cards = updatedList))
                }

                override fun onPickCoverImage(card: CanvasCard) {
                    pendingCoverCardId = card.id
                    pendingPickMode = PickMode.CARD_COVER
                    launchInternalImagePicker()
                }
            })
        } else {
            CanvasStyleSheet.showGlobal(activity, state.style, object : CanvasStyleSheet.GlobalCallback {
                override fun onGlobalStyleChanged(style: CanvasStyleConfig) {
                    commitEdit(state.copy(style = style))
                }
            })
        }
    }

    // ── CustomCanvasView.Listener ───────────────────────────────────

    override fun onCardClick(card: CanvasCard) {
        if (card.isPlaceholder) {
            handleRelink(card)
            return
        }
        when (card.type) {
            CanvasCardType.MAIN_MENU_TILE -> {
                val tile = knownTilesById[card.tileId]
                if (tile != null) {
                    onTileClicked(tile)
                } else {
                    handleRelink(card)
                }
            }
            CanvasCardType.STORAGE_BAR -> {
                val path = card.storageMountPath
                if (!path.isNullOrBlank() && File(path).exists()) {
                    val intent = Intent(activity, FileBrowserActivity::class.java).apply {
                        putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, path)
                        putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, card.label)
                    }
                    activity.startActivity(intent)
                } else {
                    handleRelink(card)
                }
            }
            CanvasCardType.PINNED_FOLDER -> {
                val path = card.targetPath
                if (!path.isNullOrBlank() && File(path).exists()) {
                    val intent = Intent(activity, FileBrowserActivity::class.java).apply {
                        putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, path)
                        putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, card.label)
                    }
                    activity.startActivity(intent)
                } else {
                    handleRelink(card)
                }
            }
            CanvasCardType.PINNED_FILE,
            CanvasCardType.IMAGE_TILE -> {
                val path = card.targetPath
                val file = path?.let { File(it) }
                if (file != null && file.exists()) {
                    za.kilowatch.ultimatefilemanager.viewer.ProtectedFileOpener.openFile(
                        activity = activity,
                        scope = activity.lifecycleScope,
                        file = file,
                        transitionView = null,
                        onRequestSaf = { handleRelink(card) },
                        onFallbackExternal = { resolvedFile ->
                            try {
                                val contentUri = FileProvider.getUriForFile(
                                    activity,
                                    "${activity.packageName}.fileprovider",
                                    resolvedFile
                                )
                                val mime = android.webkit.MimeTypeMap.getSingleton()
                                    .getMimeTypeFromExtension(resolvedFile.extension.lowercase()) ?: "*/*"
                                val openIntent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(contentUri, mime)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                activity.startActivity(Intent.createChooser(openIntent, card.label))
                            } catch (_: Exception) {
                                Toast.makeText(activity, R.string.canvas_open_failed, Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                } else if (!card.targetUri.isNullOrBlank()) {
                    try {
                        val uri = Uri.parse(card.targetUri)
                        val openIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, activity.contentResolver.getType(uri) ?: "*/*")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        activity.startActivity(Intent.createChooser(openIntent, card.label))
                    } catch (_: Exception) {
                        Toast.makeText(activity, R.string.canvas_open_failed, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    handleRelink(card)
                }
            }
            CanvasCardType.RECENT_FILES -> {
                homeRecentFilesCallbacks?.onViewAllClick?.invoke()
            }
        }
    }

    override fun onCardLongPress(card: CanvasCard) {
        enterEditMode(preselectCardId = card.id)
    }

    override fun onEmptyAreaLongPress() {
        enterEditMode(preselectCardId = null)
    }

    override fun onCardRemoved(card: CanvasCard) {
        selectedCardId = null
        val removedRecent = (card.type == CanvasCardType.RECENT_FILES)
        if (removedRecent) {
            za.kilowatch.ultimatefilemanager.indexing.recents.RecentsSettingsManager
                .setCanvasCardRemoved(activity, true)
        }
        commitEdit(state.copy(cards = state.cards.filterNot { it.id == card.id }))
        if (removedRecent) {
            onHomeRecentSettingChanged?.invoke()
        }
        scheduleAssetCleanup()
    }

    private fun scheduleAssetCleanup() {
        val protectedStates = undoRedo.allStates() + state
        activity.lifecycleScope.launch {
            CustomCanvasRepository.cleanupUnusedAssets(activity, protectedStates)
        }
    }

    override fun onCardResized(card: CanvasCard, newSize: CanvasCardSize) {
        val resized = CanvasGridLayoutEngine.resizeCard(state.cards, card.id, newSize)
        commitEdit(state.copy(cards = resized))
    }

    override fun onCardMoved(cardId: String, targetCol: Int, targetRow: Int, columns: Int) {
        val reordered = CanvasGridLayoutEngine.reorderCards(state.cards, cardId, targetCol, targetRow, columns)
        commitEdit(state.copy(cards = reordered))
    }

    override fun onCardSelected(cardId: String?) {
        selectedCardId = cardId
        updateContextualEditButton()
        renderGrid()
    }

    // ── Document / Folder / Preset Results ──────────────────────────

    private fun handleRelink(card: CanvasCard) {
        pendingRelinkCardId = card.id
        when (card.type) {
            CanvasCardType.PINNED_FOLDER -> {
                pendingPickMode = PickMode.RELINK_FOLDER
                launchInternalFolderPicker()
            }
            CanvasCardType.IMAGE_TILE -> {
                pendingPickMode = PickMode.RELINK_IMAGE
                launchInternalImagePicker()
            }
            CanvasCardType.PINNED_FILE -> {
                pendingPickMode = PickMode.RELINK_FILE
                launchInternalFilePicker()
            }
            CanvasCardType.MAIN_MENU_TILE,
            CanvasCardType.STORAGE_BAR,
            CanvasCardType.RECENT_FILES -> {
                enterEditMode(preselectCardId = card.id)
            }
        }
    }

    fun handleInternalPickerPath(selectedPath: String) {
        val mode = pendingPickMode
        pendingPickMode = PickMode.NONE
        val file = File(selectedPath)
        val uri = Uri.fromFile(file)

        when (mode) {
            PickMode.ADD_PINNED_FOLDER, PickMode.RELINK_FOLDER -> {
                val label = file.name.ifBlank { "Folder" }
                val relinkId = pendingRelinkCardId
                pendingRelinkCardId = null
                if (mode == PickMode.RELINK_FOLDER && relinkId != null) {
                    val updated = state.cards.map { c ->
                        if (c.id == relinkId) {
                            c.copy(label = label, targetPath = selectedPath, targetUri = null, isPlaceholder = false)
                        } else c
                    }
                    commitEdit(state.copy(cards = updated))
                } else {
                    val card = CanvasCard(
                        id = "card_${UUID.randomUUID().toString().take(8)}",
                        type = CanvasCardType.PINNED_FOLDER,
                        label = label,
                        targetPath = selectedPath,
                        orderIndex = state.cards.size,
                        spanX = 2,
                        spanY = 2
                    )
                    commitEdit(state.copy(cards = state.cards + card))
                }
            }
            PickMode.WALLPAPER -> {
                activity.lifecycleScope.launch {
                    val asset = CustomCanvasRepository.saveAssetFromUri(
                        activity, uri, "wp", CustomCanvasRepository.MAX_WALLPAPER_EDGE_PX
                    )
                    if (asset != null) {
                        val wp = state.wallpaper.copy(source = WallpaperSource.GALLERY_IMAGE, assetFileName = asset)
                        commitEdit(state.copy(wallpaper = wp))
                        scheduleAssetCleanup()
                        val cb = pendingWallpaperPickedCallback
                        pendingWallpaperPickedCallback = null
                        cb?.invoke()
                    } else {
                        pendingWallpaperPickedCallback = null
                        Toast.makeText(activity, R.string.canvas_wp_pick_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            PickMode.CARD_COVER -> {
                val cardId = pendingCoverCardId ?: return
                pendingCoverCardId = null
                activity.lifecycleScope.launch {
                    val asset = CustomCanvasRepository.saveAssetFromUri(
                        activity, uri, "cov", CustomCanvasRepository.MAX_COVER_EDGE_PX
                    )
                    if (asset != null) {
                        val updated = state.cards.map { c ->
                            if (c.id == cardId) {
                                val nextOv = (c.override ?: CardStyleOverride()).copy(
                                    frameStyle = CanvasFrameStyle.PHOTO_COVER,
                                    coverAssetName = asset
                                )
                                c.copy(override = nextOv)
                            } else c
                        }
                        commitEdit(state.copy(cards = updated))
                        scheduleAssetCleanup()
                    } else {
                        Toast.makeText(activity, R.string.canvas_wp_pick_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            PickMode.ADD_IMAGE_TILE, PickMode.RELINK_IMAGE -> {
                val relinkId = pendingRelinkCardId
                pendingRelinkCardId = null
                activity.lifecycleScope.launch {
                    val asset = CustomCanvasRepository.saveAssetFromUri(
                        activity, uri, "img", CustomCanvasRepository.MAX_COVER_EDGE_PX
                    )
                    val label = file.nameWithoutExtension
                        .ifBlank { activity.getString(R.string.canvas_default_polaroid_caption) }
                    if (asset != null) {
                        if (mode == PickMode.RELINK_IMAGE && relinkId != null) {
                            val updated = state.cards.map { c ->
                                if (c.id == relinkId) {
                                    c.copy(
                                        label = label,
                                        targetPath = selectedPath,
                                        targetUri = null,
                                        isPlaceholder = false,
                                        override = (c.override ?: CardStyleOverride()).copy(coverAssetName = asset)
                                    )
                                } else c
                            }
                            commitEdit(state.copy(cards = updated))
                        } else {
                            val card = CanvasCard(
                                id = "card_${UUID.randomUUID().toString().take(8)}",
                                type = CanvasCardType.IMAGE_TILE,
                                label = label,
                                targetPath = selectedPath,
                                orderIndex = state.cards.size,
                                spanX = 2,
                                spanY = 2,
                                override = CardStyleOverride(
                                    frameStyle = CanvasFrameStyle.POLAROID,
                                    polaroidTiltDeg = -2.5f,
                                    coverAssetName = asset
                                )
                            )
                            commitEdit(state.copy(cards = state.cards + card))
                        }
                    } else {
                        Toast.makeText(activity, R.string.canvas_wp_pick_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            PickMode.ADD_PINNED_FILE, PickMode.RELINK_FILE -> {
                val relinkId = pendingRelinkCardId
                pendingRelinkCardId = null
                val label = file.name.ifBlank { "File" }
                if (mode == PickMode.RELINK_FILE && relinkId != null) {
                    val updated = state.cards.map { c ->
                        if (c.id == relinkId) {
                            c.copy(label = label, targetPath = selectedPath, targetUri = null, isPlaceholder = false)
                        } else c
                    }
                    commitEdit(state.copy(cards = updated))
                } else {
                    val card = CanvasCard(
                        id = "card_${UUID.randomUUID().toString().take(8)}",
                        type = CanvasCardType.PINNED_FILE,
                        label = label,
                        targetPath = selectedPath,
                        orderIndex = state.cards.size,
                        spanX = 2,
                        spanY = 2
                    )
                    commitEdit(state.copy(cards = state.cards + card))
                }
            }
            PickMode.NONE -> Unit
        }
    }

    fun handleExportPreset(uri: Uri) {
        activity.lifecycleScope.launch(Dispatchers.IO) {
            try {
                val wpBytes = if (pendingExportIncludeWallpaper && state.wallpaper.source == WallpaperSource.GALLERY_IMAGE) {
                    CustomCanvasRepository.readAssetBytes(activity, state.wallpaper.assetFileName)
                } else {
                    null
                }
                val encoded = CanvasPresetCodec.encode(
                    state = state,
                    includeWallpaper = pendingExportIncludeWallpaper && wpBytes != null,
                    wallpaperBytes = wpBytes,
                    wallpaperMime = "image/webp"
                )
                activity.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(encoded.json.toByteArray(Charsets.UTF_8))
                }
                withContext(Dispatchers.Main) {
                    val msg = if (encoded.redactedCount > 0) {
                        activity.getString(R.string.canvas_preset_exported_redacted, encoded.redactedCount)
                    } else {
                        activity.getString(R.string.canvas_preset_exported)
                    }
                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(activity, R.string.canvas_preset_export_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun handleImportPreset(uri: Uri) {
        activity.lifecycleScope.launch(Dispatchers.IO) {
            val raw = try {
                activity.contentResolver.openInputStream(uri)?.use { input ->
                    val maxBytes = CanvasPresetCodec.MAX_PRESET_BYTES_WITH_WALLPAPER + 1024
                    readStreamBounded(input, maxBytes)?.toString(Charsets.UTF_8)
                }
            } catch (_: Exception) {
                null
            }
            val decoded = raw?.let { CanvasPresetCodec.decodeAndValidate(it) }
            if (decoded !is CanvasPresetCodec.PresetDecodeResult.Success) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(activity, R.string.canvas_preset_import_failed, Toast.LENGTH_LONG).show()
                }
                return@launch
            }
            val knownIds = loadAllCanvasTiles().map { it.id }.toSet()
            val preview = CanvasPresetCodec.buildImportPreview(
                decoded = decoded,
                knownTileIds = knownIds,
                pathExists = { File(it).exists() },
                storageExists = { File(it).exists() }
            )
            withContext(Dispatchers.Main) {
                CanvasPresetsSheet.showImportPreviewDialog(activity, preview) {
                    activity.lifecycleScope.launch {
                        var nextState = preview.resolvedState
                        if (decoded.wallpaperBytes != null) {
                            val asset = CustomCanvasRepository.saveAssetBytes(
                                activity, decoded.wallpaperBytes, "wp_import", "webp"
                            )
                            if (asset != null) {
                                nextState = nextState.copy(
                                    wallpaper = nextState.wallpaper.copy(
                                        source = WallpaperSource.GALLERY_IMAGE,
                                        assetFileName = asset
                                    )
                                )
                            }
                        }
                        applyStateWithUndoSnapshot(nextState)
                        Snackbar.make(rootView, R.string.canvas_preset_applied, Snackbar.LENGTH_LONG)
                            .setAction(R.string.canvas_preset_undo_restore) {
                                val prev = CustomCanvasRepository.consumePreviousSnapshot(activity)
                                if (prev != null) {
                                    state = prev
                                    CustomCanvasRepository.save(activity, state)
                                    wallpaperLayer.apply(state.wallpaper)
                                    renderGrid()
                                }
                            }
                            .show()
                    }
                }
            }
        }
    }

    private fun readStreamBounded(input: java.io.InputStream, maxBytes: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        private const val KEY_PENDING_PICK_MODE = "canvas_pending_pick_mode"
        private const val KEY_PENDING_RELINK_ID = "canvas_pending_relink_id"
        private const val KEY_PENDING_COVER_ID = "canvas_pending_cover_id"
        private const val KEY_PENDING_EXPORT_WP = "canvas_pending_export_wp"
    }

    private fun resolveLocalPathIfPossible(uri: Uri): String? {
        if (uri.scheme == "file") return uri.path
        val docId = try {
            android.provider.DocumentsContract.getDocumentId(uri)
        } catch (_: Exception) {
            try {
                android.provider.DocumentsContract.getTreeDocumentId(uri)
            } catch (_: Exception) {
                return null
            }
        }
        val parts = docId.split(':')
        if (parts.size == 2 && parts[0].equals("primary", ignoreCase = true)) {
            val candidate = File(android.os.Environment.getExternalStorageDirectory(), parts[1])
            if (candidate.exists()) return candidate.absolutePath
        }
        return null
    }
}
