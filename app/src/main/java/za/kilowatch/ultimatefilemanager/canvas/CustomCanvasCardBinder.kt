package za.kilowatch.ultimatefilemanager.canvas

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.os.StatFs
import android.text.format.Formatter
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import coil3.load
import coil3.request.Disposable
import coil3.request.crossfade
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.UfmApplication
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.storage.CategoryData
import za.kilowatch.ultimatefilemanager.storage.SortFilterSheet
import za.kilowatch.ultimatefilemanager.storage.StorageAnalyzerEngine
import za.kilowatch.ultimatefilemanager.storage.StorageItem
import za.kilowatch.ultimatefilemanager.storage.TileColorManager
import za.kilowatch.ultimatefilemanager.storage.TileIconManager
import za.kilowatch.ultimatefilemanager.storage.UsageBarsHelper
import za.kilowatch.ultimatefilemanager.storage.media.MediaThumbnailLoader
import za.kilowatch.ultimatefilemanager.viewer.PdfThumbnailHelper
import java.io.File

/**
 * Inflates and binds all 5 v1 Custom Canvas card types plus the "Tap to link" placeholder card.
 * Enforces global CanvasStyleConfig, optional per-card CardStyleOverride, and ColorblindPalette.
 */
class CustomCanvasCardBinder(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val inflater = LayoutInflater.from(context)
    private val activeJobs = mutableListOf<Job>()
    private val activeDisposables = mutableListOf<Disposable>()

    var homeRecentFilesState: za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesState =
        za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesState.Loading
    var homeRecentFilesCallbacks: za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesCallbacks? = null
    var onRecentCardLongPress: ((CanvasCard) -> Unit)? = null
    var isEditMode: Boolean = false
    private var folderBadgeCountByNormalizedPath: Map<String, Int>? = null

    fun prepareRenderCache() {
        val countsById = za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeManager.getAllUnseenCounts(context)
        if (countsById.isEmpty()) {
            folderBadgeCountByNormalizedPath = emptyMap()
            return
        }
        val favorites = za.kilowatch.ultimatefilemanager.settings.FavoritesManager.getFavorites(context)
        val byPath = HashMap<String, Int>(countsById.size)
        for (fav in favorites) {
            if (!fav.monitorNewFiles) continue
            if (!za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeDiffEngine.isEligible(
                    fav.isFolder, fav.isNetwork, fav.isStorageTileFavorite
                )
            ) continue
            val count = countsById[fav.id] ?: 0
            if (count <= 0) continue
            val norm = za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeDiffEngine.normalizePath(fav.path)
            if (norm.isNotEmpty()) {
                byPath[norm] = maxOf(byPath[norm] ?: 0, count)
            }
        }
        folderBadgeCountByNormalizedPath = byPath
    }

    private class RecentCardBinding(
        val recyclerView: androidx.recyclerview.widget.RecyclerView,
        val adapter: za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesListAdapter,
        val txtCount: TextView,
        val btnViewAll: com.google.android.material.button.MaterialButton,
        val layoutStatus: View,
        val progress: android.widget.ProgressBar,
        val txtStatus: TextView,
        val btnAction: com.google.android.material.button.MaterialButton,
        val isCompact: Boolean
    )

    private val activeRecentCardBindings = mutableListOf<RecentCardBinding>()

    fun updateHomeRecentFilesState(
        newState: za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesState
    ) {
        homeRecentFilesState = newState
        for (binding in activeRecentCardBindings) {
            applyHomeRecentStateToBinding(binding, newState)
        }
    }

    fun cancelActiveLoads() {
        for (job in activeJobs) job.cancel()
        activeJobs.clear()
        for (d in activeDisposables) d.dispose()
        activeDisposables.clear()
        for (binding in activeRecentCardBindings) {
            for (i in 0 until binding.recyclerView.childCount) {
                binding.recyclerView.getChildAt(i)
                    .findViewById<ImageView?>(R.id.imgRecentThumb)
                    ?.let { za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentThumbnailLoader.cancel(it) }
            }
            binding.recyclerView.adapter = null
        }
        activeRecentCardBindings.clear()
    }

    fun createAndBindCardView(
        parent: ViewGroup,
        card: CanvasCard,
        globalStyle: CanvasStyleConfig,
        knownTilesById: Map<String, StorageItem>
    ): View {
        val resolvedMissing = card.isPlaceholder || isCardTargetMissing(card, knownTilesById)
        val view = if (resolvedMissing) {
            bindPlaceholderCard(parent, card)
        } else {
            when (card.type) {
                CanvasCardType.PINNED_FOLDER -> bindFolderCard(parent, card, globalStyle)
                CanvasCardType.PINNED_FILE -> bindFileCard(parent, card, globalStyle)
                CanvasCardType.IMAGE_TILE -> bindImageCard(parent, card, globalStyle)
                CanvasCardType.STORAGE_BAR -> bindStorageBarCard(parent, card, globalStyle)
                CanvasCardType.MAIN_MENU_TILE -> bindShortcutCard(parent, card, globalStyle, knownTilesById)
                CanvasCardType.RECENT_FILES -> bindRecentFilesCard(parent, card, globalStyle)
            }
        }
        if (card.type != CanvasCardType.RECENT_FILES) {
            view.contentDescription = card.label
        }
        return view
    }

    private fun isCardTargetMissing(card: CanvasCard, knownTilesById: Map<String, StorageItem>): Boolean {
        return when (card.type) {
            CanvasCardType.PINNED_FOLDER,
            CanvasCardType.PINNED_FILE -> {
                val p = card.targetPath
                val hasLocal = !p.isNullOrBlank() && File(p).exists()
                val hasUri = !card.targetUri.isNullOrBlank()
                !hasLocal && !hasUri
            }
            CanvasCardType.IMAGE_TILE -> {
                val p = card.targetPath
                val hasLocal = !p.isNullOrBlank() && File(p).exists()
                val hasUri = !card.targetUri.isNullOrBlank()
                val hasCover = CustomCanvasRepository.getAssetFile(context, card.override?.coverAssetName) != null
                !hasLocal && !hasUri && !hasCover
            }
            CanvasCardType.STORAGE_BAR -> {
                val m = card.storageMountPath
                m.isNullOrBlank() || !File(m).exists()
            }
            CanvasCardType.MAIN_MENU_TILE -> {
                val tid = card.tileId
                tid.isNullOrBlank() || tid !in knownTilesById
            }
            CanvasCardType.RECENT_FILES -> false
        }
    }

    private fun bindRecentFilesCard(
        parent: ViewGroup,
        card: CanvasCard,
        globalStyle: CanvasStyleConfig
    ): View {
        val view = inflater.inflate(R.layout.item_canvas_card_recent_files, parent, false)
        val surface = view.findViewById<MaterialCardView>(R.id.canvasCardSurface)
        applySurfaceStyle(surface, globalStyle, card.override)
        val tileColors = za.kilowatch.ultimatefilemanager.storage.TileColorManager.getTileColor(context, editorKeyFor(card))
        applyTileColorSurface(surface, globalStyle, card.override, tileColors)

        val primaryText = if (tileColors.labelColor != Color.TRANSPARENT) {
            tileColors.labelColor
        } else {
            resolveTextColor(globalStyle)
        }
        val secondaryText = withAlpha(primaryText, 0.72f)
        val iconTint = if (tileColors.iconColor != Color.TRANSPARENT) tileColors.iconColor else primaryText

        val imgIcon = view.findViewById<ImageView>(R.id.imgCanvasRecentIcon)
        val iconFrame = imgIcon.parent as? View
        val txtTitle = view.findViewById<TextView>(R.id.txtCanvasRecentTitle)
        val txtCount = view.findViewById<TextView>(R.id.txtCanvasRecentCount)
        val btnViewAll = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCanvasRecentViewAll)
        val dividerHeader = view.findViewById<View>(R.id.dividerCanvasRecentHeader)
        val recycler = view.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recyclerCanvasRecentFiles)
        val layoutStatus = view.findViewById<View>(R.id.layoutCanvasRecentStatus)
        val progress = view.findViewById<android.widget.ProgressBar>(R.id.progressHomeRecents)
        val txtStatus = view.findViewById<TextView>(R.id.txtHomeRecentStatusMessage)
        val btnAction = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnHomeRecentAction)

        iconFrame?.visibility = if (tileColors.showIcon) View.VISIBLE else View.GONE
        imgIcon.imageTintList = android.content.res.ColorStateList.valueOf(iconTint)
        val resolvedTitle = tileColors.customTitle.trim().ifEmpty {
            card.label.ifBlank { context.getString(R.string.main_menu_category_recent_files) }
        }
        txtTitle.text = resolvedTitle
        txtTitle.visibility = if (tileColors.showTitle) View.VISIBLE else View.GONE
        txtTitle.setTextColor(primaryText)
        txtCount.setTextColor(secondaryText)
        txtStatus.setTextColor(secondaryText)
        btnViewAll.setTextColor(primaryText)
        btnAction.setTextColor(primaryText)
        progress.indeterminateTintList = android.content.res.ColorStateList.valueOf(primaryText)
        dividerHeader.setBackgroundColor(withAlpha(primaryText, 0.16f))

        val listAdapter = za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesListAdapter(
            scope = scope,
            onItemClick = { item, transitionView ->
                homeRecentFilesCallbacks?.onFileClick?.invoke(item, transitionView)
            },
            primaryTextColor = primaryText,
            secondaryTextColor = secondaryText,
            onItemLongClick = {
                onRecentCardLongPress?.invoke(card)
                true
            }
        )
        recycler.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(context)
        recycler.isNestedScrollingEnabled = false
        recycler.adapter = listAdapter
        recycler.addOnItemTouchListener(object : androidx.recyclerview.widget.RecyclerView.SimpleOnItemTouchListener() {
            private var lastRawY = 0f
            override fun onInterceptTouchEvent(
                rv: androidx.recyclerview.widget.RecyclerView,
                e: android.view.MotionEvent
            ): Boolean {
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        lastRawY = e.rawY
                        if (rv.canScrollVertically(1) || rv.canScrollVertically(-1)) {
                            rv.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dy = e.rawY - lastRawY
                        lastRawY = e.rawY
                        val canScroll = if (dy > 0f) {
                            rv.canScrollVertically(-1)
                        } else if (dy < 0f) {
                            rv.canScrollVertically(1)
                        } else {
                            true
                        }
                        rv.parent?.requestDisallowInterceptTouchEvent(canScroll)
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        rv.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                return false
            }
        })

        btnViewAll.setOnClickListener {
            homeRecentFilesCallbacks?.onViewAllClick?.invoke()
        }

        val binding = RecentCardBinding(
            recyclerView = recycler,
            adapter = listAdapter,
            txtCount = txtCount,
            btnViewAll = btnViewAll,
            layoutStatus = layoutStatus,
            progress = progress,
            txtStatus = txtStatus,
            btnAction = btnAction,
            isCompact = card.spanX <= 2
        )
        applyHomeRecentStateToBinding(binding, homeRecentFilesState)
        activeRecentCardBindings.add(binding)
        return view
    }

    private fun applyHomeRecentStateToBinding(
        binding: RecentCardBinding,
        state: za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesState
    ) {
        when (state) {
            is za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesState.Ready -> {
                binding.txtCount.text = if (state.items.size == 1) {
                    context.getString(R.string.home_recent_count_single)
                } else {
                    context.getString(R.string.home_recent_count_plural, state.items.size)
                }
                binding.btnViewAll.visibility = if (binding.isCompact) View.GONE else View.VISIBLE
                binding.layoutStatus.visibility = View.GONE
                binding.recyclerView.visibility = View.VISIBLE
                binding.adapter.submitList(state.items)
            }
            za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesState.Loading -> {
                binding.txtCount.text = context.getString(R.string.home_recent_loading)
                binding.btnViewAll.visibility = View.GONE
                binding.recyclerView.visibility = View.GONE
                binding.adapter.submitList(emptyList())
                binding.layoutStatus.visibility = View.VISIBLE
                binding.progress.visibility = View.VISIBLE
                binding.txtStatus.text = context.getString(R.string.home_recent_loading)
                binding.btnAction.visibility = View.GONE
            }
            za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesState.Empty -> {
                binding.txtCount.text = context.getString(R.string.home_recent_empty_message)
                binding.btnViewAll.visibility = View.GONE
                binding.recyclerView.visibility = View.GONE
                binding.adapter.submitList(emptyList())
                binding.layoutStatus.visibility = View.VISIBLE
                binding.progress.visibility = View.GONE
                binding.txtStatus.text = context.getString(R.string.home_recent_empty_message)
                binding.btnAction.visibility = View.GONE
            }
            za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesState.PermissionRequired -> {
                binding.txtCount.text = context.getString(R.string.home_recent_grant_access)
                binding.btnViewAll.visibility = View.GONE
                binding.recyclerView.visibility = View.GONE
                binding.adapter.submitList(emptyList())
                binding.layoutStatus.visibility = View.VISIBLE
                binding.progress.visibility = View.GONE
                binding.txtStatus.text = context.getString(R.string.home_recent_permission_desc)
                binding.btnAction.visibility = View.VISIBLE
                binding.btnAction.text = context.getString(R.string.home_recent_grant_access)
                binding.btnAction.setOnClickListener {
                    homeRecentFilesCallbacks?.onGrantPermissionClick?.invoke()
                }
            }
            za.kilowatch.ultimatefilemanager.storage.recents.HomeRecentFilesState.TrackingDisabled -> {
                binding.txtCount.text = context.getString(R.string.home_recent_tracking_disabled_desc)
                binding.btnViewAll.visibility = View.GONE
                binding.recyclerView.visibility = View.GONE
                binding.adapter.submitList(emptyList())
                binding.layoutStatus.visibility = View.VISIBLE
                binding.progress.visibility = View.GONE
                binding.txtStatus.text = context.getString(R.string.home_recent_tracking_disabled_desc)
                binding.btnAction.visibility = View.VISIBLE
                binding.btnAction.text = context.getString(R.string.home_recent_open_settings)
                binding.btnAction.setOnClickListener {
                    homeRecentFilesCallbacks?.onOpenSettingsClick?.invoke()
                }
            }
        }
    }

    private fun bindPlaceholderCard(parent: ViewGroup, card: CanvasCard): View {
        val view = inflater.inflate(R.layout.item_canvas_card_placeholder, parent, false)
        val txtTitle = view.findViewById<TextView>(R.id.txtPlaceholderTitle)
        val txtSub = view.findViewById<TextView>(R.id.txtPlaceholderSubtitle)
        txtTitle.text = context.getString(R.string.canvas_tap_to_link)
        txtSub.text = card.label.ifBlank { context.getString(R.string.canvas_placeholder_missing) }
        return view
    }

    private fun bindFolderCard(parent: ViewGroup, card: CanvasCard, globalStyle: CanvasStyleConfig): View {
        val view = inflater.inflate(R.layout.item_canvas_card_folder, parent, false)
        val surface = view.findViewById<MaterialCardView>(R.id.canvasCardSurface)
        val contentRoot = view.findViewById<LinearLayout>(R.id.containerFolderContent)
        val imgCover = view.findViewById<ImageView>(R.id.imgFolderCover)
        val scrim = view.findViewById<View>(R.id.viewCoverScrim)
        val txtTitle = view.findViewById<TextView>(R.id.txtFolderTitle)
        val txtSub = view.findViewById<TextView>(R.id.txtFolderSubtitle)
        val imgIcon = view.findViewById<ImageView>(R.id.imgFolderIcon)
        val badge = view.findViewById<View>(R.id.containerFolderBadge)
        val txtFavBadgeCount = view.findViewById<TextView?>(R.id.txtFavBadgeCount)

        val folderBadgeCount = if (isEditMode) 0 else resolveFolderCardBadgeCount(card)
        bindCanvasFavoriteBadge(txtFavBadgeCount, card.label, folderBadgeCount)

        val tileColors = TileColorManager.getTileColor(context, editorKeyFor(card))
        applySurfaceStyle(surface, globalStyle, card.override)
        applyTileColorSurface(surface, globalStyle, card.override, tileColors)
        val textColor = resolveTextColor(globalStyle, forceLight = false)
        val resolvedTitleColor = if (tileColors.labelColor != Color.TRANSPARENT) tileColors.labelColor else textColor
        val customTitle = tileColors.customTitle.trim()
        txtTitle.text = customTitle.ifEmpty { card.label }
        txtTitle.setTextColor(resolvedTitleColor)
        txtTitle.visibility = if (tileColors.showTitle) View.VISIBLE else View.GONE
        txtSub.setTextColor(withAlpha(resolvedTitleColor, 0.72f))
        badge.visibility = if (tileColors.showIcon) View.VISIBLE else View.GONE
        if (tileColors.showIcon) {
            if (tileColors.iconBgColor != Color.TRANSPARENT || tileColors.iconCornerRadiusDp >= 0) {
                val iconDensity = context.resources.displayMetrics.density
                val iconBg = if (tileColors.iconBgColor != Color.TRANSPARENT) tileColors.iconBgColor else Color.parseColor("#24FFFFFF")
                val iconRadius = if (tileColors.iconCornerRadiusDp >= 0) tileColors.iconCornerRadiusDp * iconDensity else 12f * iconDensity
                badge.backgroundTintList = null
                badge.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = iconRadius
                    setColor(iconBg)
                }
            }
            val customIconPath = TileIconManager.getTileIcon(context, editorKeyFor(card))
            val customIconRes = TileIconManager.getTileIconRes(context, editorKeyFor(card))
            if (!customIconPath.isNullOrEmpty() && File(customIconPath).exists()) {
                imgIcon.clearColorFilter()
                imgIcon.imageTintList = null
                imgIcon.load(File(customIconPath))
            } else {
                if (customIconRes != 0) imgIcon.setImageResource(customIconRes)
                val accent = if (tileColors.iconColor != Color.TRANSPARENT) tileColors.iconColor else ColorblindPalette.focusFill(context)
                imgIcon.clearColorFilter()
                imgIcon.imageTintList = ColorStateList.valueOf(accent)
            }
        }

        // Compact horizontal layout on 2x1 cards so icon badge never clips
        val density = context.resources.displayMetrics.density
        val center = card.override?.centerContent ?: globalStyle.centerContent
        val isShort = card.spanY == 1
        if (center) {
            contentRoot.orientation = LinearLayout.VERTICAL
            contentRoot.gravity = android.view.Gravity.CENTER
            val vPad = if (isShort) (6 * density).toInt() else (12 * density).toInt()
            contentRoot.setPadding(
                (10 * density).toInt(),
                vPad,
                (10 * density).toInt(),
                vPad
            )
            view.findViewById<View?>(R.id.spaceFolderSpacer)?.visibility = View.GONE
            val badgeSize = if (isShort) (28 * density).toInt() else (36 * density).toInt()
            (badge.layoutParams as? LinearLayout.LayoutParams)?.apply {
                width = badgeSize
                height = badgeSize
                bottomMargin = if (isShort) (3 * density).toInt() else (6 * density).toInt()
                marginEnd = 0
                gravity = android.view.Gravity.CENTER_HORIZONTAL
            }
            val iconSize = if (isShort) (16 * density).toInt() else (20 * density).toInt()
            (imgIcon.layoutParams as? android.widget.FrameLayout.LayoutParams)?.apply {
                width = iconSize
                height = iconSize
            }
            view.findViewById<View?>(R.id.containerFolderText)?.layoutParams =
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            txtTitle.gravity = android.view.Gravity.CENTER
            txtTitle.maxLines = 1
            txtTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isShort) 12.5f else 14f)
            txtSub.gravity = android.view.Gravity.CENTER
            txtSub.maxLines = 1
            txtSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        } else if (card.spanX >= 2 && card.spanY == 1) {
            contentRoot.orientation = LinearLayout.HORIZONTAL
            contentRoot.gravity = android.view.Gravity.CENTER_VERTICAL
            contentRoot.setPadding(
                (12 * density).toInt(),
                (8 * density).toInt(),
                (12 * density).toInt(),
                (8 * density).toInt()
            )
            view.findViewById<View?>(R.id.spaceFolderSpacer)?.visibility = View.GONE
            (badge.layoutParams as? LinearLayout.LayoutParams)?.apply {
                bottomMargin = 0
                marginEnd = (12 * density).toInt()
            }
            view.findViewById<View?>(R.id.containerFolderText)?.layoutParams =
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            txtTitle.maxLines = 1
        }

        val frameStyle = card.override?.frameStyle ?: CanvasFrameStyle.GLASS
        val coverFile = CustomCanvasRepository.getAssetFile(context, card.override?.coverAssetName)
        if (frameStyle == CanvasFrameStyle.PHOTO_COVER && coverFile != null) {
            imgCover.visibility = View.VISIBLE
            scrim.visibility = View.VISIBLE
            imgCover.load(coverFile) { crossfade(true) }
            txtTitle.setTextColor(Color.WHITE)
            txtSub.setTextColor(Color.parseColor("#DDFFFFFF"))
        } else {
            imgCover.visibility = View.GONE
            scrim.visibility = View.GONE
        }

        // Respect TileColorConfig showSubtitle & customSubtitle before falling back to child count
        val customSub = tileColors.customSubtitle.trim()
        if (!tileColors.showSubtitle) {
            txtSub.text = ""
            txtSub.visibility = View.GONE
        } else if (customSub.isNotEmpty()) {
            txtSub.text = customSub
            txtSub.visibility = View.VISIBLE
        } else {
            // Load lightweight direct child count asynchronously (no deep recursive walk on Home screen)
            val path = card.targetPath
            if (!path.isNullOrBlank()) {
                val job = scope.launch(Dispatchers.IO) {
                    val count = try {
                        File(path).list()?.size ?: 0
                    } catch (_: SecurityException) {
                        0
                    }
                    withContext(Dispatchers.Main) {
                        txtSub.text = context.resources.getQuantityString(R.plurals.media_properties_count, count, count)
                        txtSub.visibility = View.VISIBLE
                    }
                }
                activeJobs.add(job)
            }
        }
        return view
    }

    private fun bindFileCard(parent: ViewGroup, card: CanvasCard, globalStyle: CanvasStyleConfig): View {
        val view = inflater.inflate(R.layout.item_canvas_card_file, parent, false)
        val surface = view.findViewById<MaterialCardView>(R.id.canvasCardSurface)
        val imgPreview = view.findViewById<ImageView>(R.id.imgFilePreview)
        val imgIcon = view.findViewById<ImageView>(R.id.imgFileIcon)
        val txtTitle = view.findViewById<TextView>(R.id.txtFileTitle)

        val tileColors = TileColorManager.getTileColor(context, editorKeyFor(card))
        applySurfaceStyle(surface, globalStyle, card.override)
        applyTileColorSurface(surface, globalStyle, card.override, tileColors)
        val textColor = resolveTextColor(globalStyle)
        val resolvedTitleColor = if (tileColors.labelColor != Color.TRANSPARENT) tileColors.labelColor else textColor
        txtTitle.text = tileColors.customTitle.trim().ifEmpty { card.label }
        txtTitle.setTextColor(resolvedTitleColor)
        txtTitle.visibility = if (tileColors.showTitle) View.VISIBLE else View.GONE
        imgIcon.visibility = if (tileColors.showIcon) View.VISIBLE else View.GONE
        if (tileColors.showIcon) {
            val iconTint = if (tileColors.iconColor != Color.TRANSPARENT) tileColors.iconColor else textColor
            val customIconPath = TileIconManager.getTileIcon(context, editorKeyFor(card))
            val customIconRes = TileIconManager.getTileIconRes(context, editorKeyFor(card))
            if (!customIconPath.isNullOrEmpty() && File(customIconPath).exists()) {
                imgIcon.clearColorFilter()
                imgIcon.imageTintList = null
                imgIcon.load(File(customIconPath))
            } else {
                if (customIconRes != 0) imgIcon.setImageResource(customIconRes)
                imgIcon.imageTintList = ColorStateList.valueOf(iconTint)
            }
        }
        if (card.override?.centerContent ?: globalStyle.centerContent) {
            txtTitle.gravity = android.view.Gravity.CENTER
            (txtTitle.parent as? LinearLayout)?.gravity = android.view.Gravity.CENTER
        }

        val path = card.targetPath
        if (!path.isNullOrBlank()) {
            val ext = File(path).extension.lowercase()
            when {
                ext == "pdf" -> {
                    val job = scope.launch {
                        val bmp = PdfThumbnailHelper.loadFirstPageThumbnail(path, maxWidthPx = 380)
                        if (bmp != null) {
                            imgPreview.setImageBitmap(bmp)
                            imgPreview.visibility = View.VISIBLE
                            imgIcon.visibility = View.GONE
                        }
                    }
                    activeJobs.add(job)
                }
                ext in IMAGE_EXTS -> {
                    imgPreview.scaleType = ImageView.ScaleType.CENTER_CROP
                    imgPreview.visibility = View.VISIBLE
                    imgIcon.visibility = View.GONE
                    val disp = imgPreview.load(File(path)) { crossfade(true) }
                    activeDisposables.add(disp)
                }
                ext in VIDEO_EXTS -> {
                    imgPreview.scaleType = ImageView.ScaleType.CENTER_CROP
                    imgPreview.visibility = View.VISIBLE
                    imgIcon.visibility = View.GONE
                    MediaThumbnailLoader.load(
                        context = context,
                        imageView = imgPreview,
                        path = path,
                        filterType = SortFilterSheet.FilterType.VIDEOS,
                        scope = scope,
                        onDisposable = { d -> if (d != null) activeDisposables.add(d) },
                        onJob = { j -> if (j != null) activeJobs.add(j) }
                    )
                }
            }
        }
        return view
    }

    private fun bindImageCard(parent: ViewGroup, card: CanvasCard, globalStyle: CanvasStyleConfig): View {
        val view = inflater.inflate(R.layout.item_canvas_card_image, parent, false)
        val surface = view.findViewById<MaterialCardView>(R.id.canvasCardSurface)
        val containerFull = view.findViewById<View>(R.id.containerImageFull)
        val imgFull = view.findViewById<ImageView>(R.id.imgTilePhoto)
        val txtFull = view.findViewById<TextView>(R.id.txtImageCaption)
        val containerPolaroid = view.findViewById<View>(R.id.containerPolaroid)
        val imgPolaroid = view.findViewById<ImageView>(R.id.imgPolaroidPhoto)
        val txtPolaroid = view.findViewById<TextView>(R.id.txtPolaroidCaption)

        val tileColors = TileColorManager.getTileColor(context, editorKeyFor(card))
        applySurfaceStyle(surface, globalStyle, card.override)
        applyTileColorSurface(surface, globalStyle, card.override, tileColors)
        val frameStyle = card.override?.frameStyle ?: CanvasFrameStyle.POLAROID
        val imageFile = CustomCanvasRepository.getAssetFile(context, card.override?.coverAssetName)
            ?: card.targetPath?.let { File(it) }?.takeIf { it.exists() }

        if (frameStyle == CanvasFrameStyle.POLAROID) {
            containerFull.visibility = View.GONE
            containerPolaroid.visibility = View.VISIBLE
            containerPolaroid.rotation = (card.override?.polaroidTiltDeg ?: -2.5f).coerceIn(-6f, 6f)
            txtPolaroid.text = card.label
            if (imageFile != null) imgPolaroid.load(imageFile) { crossfade(true) }
        } else {
            containerPolaroid.visibility = View.GONE
            containerFull.visibility = View.VISIBLE
            txtFull.text = card.label
            if (imageFile != null) imgFull.load(imageFile) { crossfade(true) }
        }
        return view
    }

    private fun bindStorageBarCard(parent: ViewGroup, card: CanvasCard, globalStyle: CanvasStyleConfig): View {
        val view = inflater.inflate(R.layout.item_canvas_card_storage, parent, false)
        val surface = view.findViewById<MaterialCardView>(R.id.canvasCardSurface)
        val txtTitle = view.findViewById<TextView>(R.id.txtStorageTitle)
        val txtSummary = view.findViewById<TextView>(R.id.txtStorageSummary)
        val barTrack = view.findViewById<LinearLayout>(R.id.layoutStorageBarTrack)
        val legend = view.findViewById<LinearLayout>(R.id.layoutStorageLegend)

        val tileColors = TileColorManager.getTileColor(context, editorKeyFor(card))
        applySurfaceStyle(surface, globalStyle, card.override)
        applyTileColorSurface(surface, globalStyle, card.override, tileColors)
        val textColor = if (tileColors.labelColor != Color.TRANSPARENT) tileColors.labelColor else resolveTextColor(globalStyle)
        txtTitle.text = tileColors.customTitle.trim().ifEmpty { card.label }
        txtTitle.setTextColor(textColor)
        txtTitle.visibility = if (tileColors.showTitle) View.VISIBLE else View.GONE
        txtSummary.setTextColor(withAlpha(textColor, 0.80f))
        txtSummary.visibility = if (tileColors.showSubtitle) View.VISIBLE else View.GONE

        val mountPath = card.storageMountPath
        val density = context.resources.displayMetrics.density
        val isCompact = card.spanX <= 2
        val isExpanded = card.spanY >= 2

        // Adapt bar thickness & typography smoothly to card size (2x1 / 4x1 / 4x2)
        val barContainer = barTrack.parent as? View
        barContainer?.layoutParams = (barContainer?.layoutParams as? LinearLayout.LayoutParams)?.apply {
            height = when {
                isExpanded -> (16 * density).toInt()
                isCompact -> (8 * density).toInt()
                else -> (10 * density).toInt()
            }
            topMargin = if (isExpanded) (14 * density).toInt() else (8 * density).toInt()
        }
        if (isExpanded) {
            txtTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            txtSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        } else if (isCompact) {
            txtTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            txtSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        }

        if (!mountPath.isNullOrBlank()) {
            val job = scope.launch(Dispatchers.IO) {
                val stats = try {
                    val dir = File(mountPath)
                    if (!dir.exists()) null else {
                        val stat = StatFs(mountPath)
                        val total = stat.totalBytes.coerceAtLeast(1L)
                        val free = stat.freeBytes.coerceIn(0L, total)
                        val used = total - free
                        Triple(total, used, free)
                    }
                } catch (_: IllegalArgumentException) {
                    null
                } catch (_: SecurityException) {
                    null
                }
                if (stats == null) {
                    withContext(Dispatchers.Main) {
                        txtSummary.text = context.getString(R.string.canvas_placeholder_missing)
                        legend.visibility = View.GONE
                    }
                    return@launch
                }
                val (total, used, free) = stats
                val freePct = ((free.toDouble() / total.toDouble()) * 100).toInt()
                val usedStr = Formatter.formatShortFileSize(context, used)
                val totalStr = Formatter.formatShortFileSize(context, total)
                val summary = if (isCompact) {
                    context.getString(R.string.canvas_storage_used_of, usedStr, totalStr)
                } else {
                    "${context.getString(R.string.canvas_storage_used_of, usedStr, totalStr)} ${
                        context.getString(R.string.canvas_storage_free_pct, freePct)
                    }"
                }

                // STRICT gate: ONLY show category breakdown when this volume is FULLY indexed in Room
                val fullyIndexed = UsageBarsHelper.isIndexed(mountPath)
                val categories = if (fullyIndexed) {
                    try {
                        val (resolvedId, _, _) = IndexingRepository.resolveStorageForPath(mountPath)
                        if (resolvedId.isNotEmpty()) {
                            StorageAnalyzerEngine(context).getCategories(resolvedId, used)
                        } else {
                            emptyList()
                        }
                    } catch (_: Exception) {
                        emptyList()
                    }
                } else {
                    emptyList()
                }
                withContext(Dispatchers.Main) {
                    txtSummary.text = summary
                    if (fullyIndexed && categories.any { it.bytes > 0L }) {
                        renderCategoryBar(
                            track = barTrack,
                            legend = legend,
                            categories = categories,
                            usedBytes = used,
                            totalBytes = total,
                            textColor = textColor,
                            showLegend = !isCompact,
                            showSizes = isExpanded
                        )
                    } else {
                        legend.removeAllViews()
                        legend.visibility = View.GONE
                        renderSimpleUsedBar(barTrack, used, total)
                    }
                }
            }
            activeJobs.add(job)
        }
        return view
    }

    private fun renderSimpleUsedBar(track: LinearLayout, used: Long, total: Long) {
        track.removeAllViews()
        val usedFraction = (used.toFloat() / total.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        val freeFraction = (1f - usedFraction).coerceAtLeast(0f)
        if (usedFraction > 0f) {
            track.addView(View(context).apply {
                setBackgroundColor(ColorblindPalette.focusFill(context))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, usedFraction)
            })
        }
        if (freeFraction > 0f) {
            track.addView(View(context).apply {
                setBackgroundColor(Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, freeFraction)
            })
        }
    }

    private fun renderCategoryBar(
        track: LinearLayout,
        legend: LinearLayout,
        categories: List<CategoryData>,
        usedBytes: Long,
        totalBytes: Long,
        textColor: Int,
        showLegend: Boolean,
        showSizes: Boolean
    ) {
        track.removeAllViews()
        legend.removeAllViews()
        val safeTotal = totalBytes.coerceAtLeast(1L).toFloat()
        var indexedSum = 0L

        val colors = listOf(
            ColorblindPalette.analyzerImages(context),
            ColorblindPalette.analyzerVideos(context),
            ColorblindPalette.analyzerAudio(context),
            ColorblindPalette.analyzerDocuments(context),
            ColorblindPalette.analyzerApks(context),
            ColorblindPalette.analyzerOther(context)
        )

        categories.filter { it.bytes > 0L }.take(6).forEachIndexed { i, cat ->
            indexedSum += cat.bytes
            val weight = (cat.bytes.toFloat() / safeTotal).coerceAtLeast(0.01f)
            val color = colors.getOrElse(i) { ColorblindPalette.analyzerOther(context) }
            track.addView(View(context).apply {
                setBackgroundColor(color)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
            })
            if (showLegend && i < (if (showSizes) 6 else 4)) {
                val baseLabel = context.getString(cat.nameRes)
                val label = if (showSizes) {
                    "$baseLabel ${Formatter.formatShortFileSize(context, cat.bytes)}"
                } else {
                    baseLabel
                }
                legend.addView(buildLegendChip(label, color, textColor))
            }
        }
        // Fill the gap between indexed user files and actual StatFs used bytes (apps / OS / unindexed)
        val unindexedUsed = (usedBytes - indexedSum).coerceAtLeast(0L)
        if (unindexedUsed > 0L) {
            track.addView(View(context).apply {
                setBackgroundColor(ColorblindPalette.analyzerOther(context))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, unindexedUsed.toFloat() / safeTotal)
            })
        }
        val freeBytes = (totalBytes - maxOf(usedBytes, indexedSum)).coerceAtLeast(0L)
        if (freeBytes > 0L) {
            track.addView(View(context).apply {
                setBackgroundColor(Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, freeBytes.toFloat() / safeTotal)
            })
        }
        legend.orientation = if (showSizes) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        legend.visibility = if (showLegend && legend.childCount > 0) View.VISIBLE else View.GONE
    }

    private fun buildLegendChip(label: String, dotColor: Int, textColor: Int): View {
        val density = context.resources.displayMetrics.density
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = (10 * density).toInt()
            }
        }
        val dot = View(context).apply {
            val size = (7 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (4 * density).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColor)
            }
        }
        val txt = TextView(context).apply {
            text = label
            setTextColor(withAlpha(textColor, 0.85f))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            maxLines = 1
        }
        row.addView(dot)
        row.addView(txt)
        return row
    }

    private fun bindShortcutCard(
        parent: ViewGroup,
        card: CanvasCard,
        globalStyle: CanvasStyleConfig,
        knownTilesById: Map<String, StorageItem>
    ): View {
        val view = inflater.inflate(R.layout.item_canvas_card_shortcut, parent, false)
        val surface = view.findViewById<MaterialCardView>(R.id.canvasCardSurface)
        val container = view.findViewById<LinearLayout>(R.id.containerShortcutContent)
        val textContainer = view.findViewById<LinearLayout>(R.id.containerShortcutText)
        val iconContainer = view.findViewById<View>(R.id.containerShortcutIcon)
        val imgIcon = view.findViewById<ImageView>(R.id.imgShortcutIcon)
        val txtTitle = view.findViewById<TextView>(R.id.txtShortcutTitle)
        val txtSub = view.findViewById<TextView>(R.id.txtShortcutSubtitle)
        val txtFavBadgeCount = view.findViewById<TextView?>(R.id.txtFavBadgeCount)

        val tile = knownTilesById[card.tileId]
        bindCanvasFavoriteBadge(
            txtFavBadgeCount,
            tile?.label ?: card.label,
            if (isEditMode) 0 else (tile?.badgeCount ?: 0)
        )
        val density = context.resources.displayMetrics.density
        applySurfaceStyle(surface, globalStyle, card.override)
        val textColor = resolveTextColor(globalStyle)

        val tileColors = tile?.let { TileColorManager.getTileColor(context, it.id) }

        // Apply TileColorConfig surface overrides (tileBgColor, ringColor, tileCornerRadiusDp)
        applyTileColorSurface(surface, globalStyle, card.override, tileColors)

        // Wide 2x1 layout switches to horizontal arrangement for clean bento balance
        val center = card.override?.centerContent ?: globalStyle.centerContent
        val isWide = card.spanX >= 2 && card.spanY == 1
        val showIcon = tileColors?.showIcon ?: true
        if (center) {
            container.orientation = LinearLayout.VERTICAL
            container.gravity = android.view.Gravity.CENTER
            textContainer.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = if (showIcon) (6 * density).toInt() else 0
                marginStart = 0
            }
            txtTitle.gravity = android.view.Gravity.CENTER
            txtSub.gravity = android.view.Gravity.CENTER
            (txtTitle.layoutParams as? LinearLayout.LayoutParams)?.apply {
                topMargin = 0
                marginStart = 0
                txtTitle.layoutParams = this
            }
        } else if (isWide) {
            container.orientation = LinearLayout.HORIZONTAL
            container.gravity = android.view.Gravity.CENTER_VERTICAL
            textContainer.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                topMargin = 0
                marginStart = if (showIcon) (10 * density).toInt() else 0
            }
            txtTitle.gravity = android.view.Gravity.START
            txtSub.gravity = android.view.Gravity.START
            (txtTitle.layoutParams as? LinearLayout.LayoutParams)?.apply {
                topMargin = 0
                marginStart = 0
                txtTitle.layoutParams = this
            }
        } else {
            container.orientation = LinearLayout.VERTICAL
            container.gravity = android.view.Gravity.CENTER
            textContainer.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = if (showIcon) (6 * density).toInt() else 0
                marginStart = 0
            }
            txtTitle.gravity = android.view.Gravity.CENTER
            txtSub.gravity = android.view.Gravity.CENTER
            (txtTitle.layoutParams as? LinearLayout.LayoutParams)?.apply {
                topMargin = 0
                marginStart = 0
                txtTitle.layoutParams = this
            }
        }

        // Apply Title & Subtitle visibility + custom text overrides
        val resolvedTitleColor = if (tileColors != null && tileColors.labelColor != Color.TRANSPARENT) {
            tileColors.labelColor
        } else {
            textColor
        }
        val showTitle = tileColors?.showTitle ?: true
        val customTitle = tileColors?.customTitle?.trim().orEmpty()
        txtTitle.text = customTitle.ifEmpty { card.label.ifBlank { tile?.label.orEmpty() } }
        txtTitle.setTextColor(resolvedTitleColor)
        txtTitle.visibility = if (showTitle) View.VISIBLE else View.GONE

        val showSub = tileColors?.showSubtitle ?: true
        val customSub = tileColors?.customSubtitle?.trim().orEmpty()
        val finalSub = customSub.ifEmpty { tile?.subtitle.orEmpty() }
        if (showSub && finalSub.isNotEmpty()) {
            txtSub.text = finalSub
            txtSub.setTextColor(withAlpha(resolvedTitleColor, 0.72f))
            txtSub.visibility = View.VISIBLE
        } else {
            txtSub.visibility = View.GONE
        }

        iconContainer.visibility = if (showIcon) View.VISIBLE else View.GONE
        if (showIcon) {
            // Apply icon container background + corner radius
            val iconBgColor = when {
                tileColors != null && tileColors.iconBgColor != Color.TRANSPARENT -> tileColors.iconBgColor
                ThemeHelper.isLightTheme(context) -> Color.parseColor("#12000000")
                else -> Color.parseColor("#24FFFFFF")
            }
            val iconRadiusPx = if (tileColors != null && tileColors.iconCornerRadiusDp >= 0) {
                tileColors.iconCornerRadiusDp * density
            } else {
                12f * density
            }
            iconContainer.backgroundTintList = null
            iconContainer.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = iconRadiusPx
                setColor(iconBgColor)
            }

            if (tile != null) {
                val customPath = TileIconManager.getTileIcon(context, tile.id)
                val customRes = TileIconManager.getTileIconRes(context, tile.id)
                if (!customPath.isNullOrEmpty() && File(customPath).exists()) {
                    imgIcon.clearColorFilter()
                    imgIcon.imageTintList = null
                    imgIcon.load(File(customPath))
                } else {
                    imgIcon.setImageResource(customRes.takeIf { it != 0 } ?: tile.iconRes)
                    val tint = if (tileColors != null && tileColors.iconColor != Color.TRANSPARENT) {
                        tileColors.iconColor
                    } else {
                        textColor
                    }
                    imgIcon.clearColorFilter()
                    imgIcon.imageTintList = ColorStateList.valueOf(tint)
                }
            }
        }
        return view
    }

    private fun applySurfaceStyle(
        cardView: MaterialCardView,
        globalStyle: CanvasStyleConfig,
        override: CardStyleOverride?
    ) {
        val density = context.resources.displayMetrics.density
        val opacityPct = (override?.opacityPercent ?: globalStyle.glassOpacityPercent).coerceIn(10, 100)
        val radiusDp = (override?.cornerRadiusDp ?: globalStyle.cornerRadiusDp).coerceIn(4, 32)
        val borderVisible = override?.borderVisible ?: globalStyle.borderVisible
        val borderOpacity = globalStyle.borderOpacityPercent.coerceIn(0, 100)

        val isLight = ThemeHelper.isLightTheme(context)
        val baseColor = override?.tintColorInt ?: if (ThemeHelper.isOled(context)) {
            Color.parseColor("#FF10141A")
        } else if (isLight) {
            Color.parseColor("#FFFFFFFF")
        } else {
            Color.parseColor("#FF1E2630")
        }

        val effectiveOpacity = if (isLight && override?.opacityPercent == null) {
            opacityPct.coerceAtLeast(88)
        } else {
            opacityPct
        }
        val alpha = ((effectiveOpacity / 100f) * 255).toInt().coerceIn(25, 255)
        cardView.setCardBackgroundColor(Color.argb(alpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor)))
        cardView.radius = radiusDp * density
        cardView.cardElevation = if (isLight) 2f * density else 0f

        if (borderVisible) {
            val strokeAlpha = if (isLight) {
                ((borderOpacity / 100f) * 140).toInt().coerceIn(18, 80)
            } else {
                ((borderOpacity / 100f) * 255).toInt().coerceIn(0, 255)
            }
            val strokeBase = if (isLight) Color.BLACK else Color.WHITE
            cardView.strokeColor = Color.argb(strokeAlpha, Color.red(strokeBase), Color.green(strokeBase), Color.blue(strokeBase))
            cardView.strokeWidth = (1 * density).toInt().coerceAtLeast(1)
        } else {
            cardView.strokeWidth = 0
        }
    }

    private fun resolveTextColor(globalStyle: CanvasStyleConfig, forceLight: Boolean = false): Int {
        if (forceLight) return Color.WHITE
        return when (globalStyle.contrastMode) {
            ContrastMode.LIGHT_TEXT -> Color.WHITE
            ContrastMode.DARK_TEXT -> Color.parseColor("#FF111827")
            ContrastMode.AUTO -> if (ThemeHelper.isLightTheme(context)) Color.parseColor("#FF111827") else Color.WHITE
        }
    }

    private fun withAlpha(color: Int, factor: Float): Int {
        val alpha = (Color.alpha(color) * factor.coerceIn(0f, 1f)).toInt()
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun applyTileColorSurface(
        surface: MaterialCardView,
        globalStyle: CanvasStyleConfig,
        override: CardStyleOverride?,
        tileColors: za.kilowatch.ultimatefilemanager.storage.TileColorConfig?
    ) {
        if (tileColors == null) return
        val density = context.resources.displayMetrics.density
        if (tileColors.tileBgColor != Color.TRANSPARENT) {
            val opacityPct = (override?.opacityPercent ?: globalStyle.glassOpacityPercent).coerceIn(10, 100)
            val alpha = ((opacityPct / 100f) * 255).toInt().coerceIn(25, 255)
            val c = tileColors.tileBgColor
            surface.setCardBackgroundColor(Color.argb(alpha, Color.red(c), Color.green(c), Color.blue(c)))
        }
        if (tileColors.ringColor != Color.TRANSPARENT) {
            surface.strokeColor = tileColors.ringColor
            surface.strokeWidth = (2 * density).toInt().coerceAtLeast(2)
        }
        if (tileColors.tileCornerRadiusDp >= 0) {
            surface.radius = tileColors.tileCornerRadiusDp * density
        }
    }

    private fun resolveFolderCardBadgeCount(card: CanvasCard): Int {
        val rawPath = card.targetPath?.takeIf { it.isNotBlank() }
            ?: card.targetUri?.takeIf { it.isNotBlank() }
            ?: return 0
        val normalized = za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeDiffEngine.normalizePath(rawPath)
        if (normalized.isEmpty()) return 0
        val cached = folderBadgeCountByNormalizedPath
        if (cached != null) {
            return cached[normalized] ?: 0
        }
        val favorites = za.kilowatch.ultimatefilemanager.settings.FavoritesManager.getFavorites(context)
        val matching = favorites.firstOrNull { fav ->
            fav.monitorNewFiles &&
                za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeDiffEngine.isEligible(
                    fav.isFolder,
                    fav.isNetwork,
                    fav.isStorageTileFavorite
                ) &&
                za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeDiffEngine.normalizePath(fav.path) == normalized
        } ?: return 0
        return za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeManager.getUnseenCount(context, matching.id)
    }

    private fun bindCanvasFavoriteBadge(
        txtBadge: TextView?,
        label: String,
        badgeCount: Int
    ) {
        if (txtBadge == null) return
        val badgeText = za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeDiffEngine.formatBadgeCount(badgeCount)
        if (badgeText == null) {
            txtBadge.visibility = View.GONE
            txtBadge.contentDescription = null
            return
        }
        txtBadge.visibility = View.VISIBLE
        txtBadge.text = badgeText
        txtBadge.contentDescription = context.resources.getQuantityString(
            R.plurals.fav_badge_new_files_cd,
            badgeCount,
            label,
            badgeCount
        )
        val bgColor = try {
            ColorblindPalette.statusError(context)
        } catch (_: Exception) {
            Color.parseColor("#D93025")
        }
        txtBadge.backgroundTintList = ColorStateList.valueOf(bgColor)
        txtBadge.setTextColor(Color.WHITE)
    }

    companion object {
        private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "jxl")
        private val VIDEO_EXTS = setOf("mp4", "mkv", "avi", "mov", "webm", "m4v", "3gp", "wmv", "flv", "ts")

        fun editorKeyFor(card: CanvasCard): String = when (card.type) {
            CanvasCardType.MAIN_MENU_TILE -> card.tileId?.takeIf { it.isNotBlank() } ?: card.id
            CanvasCardType.STORAGE_BAR -> card.storageId?.takeIf { it.isNotBlank() } ?: card.id
            CanvasCardType.PINNED_FOLDER,
            CanvasCardType.PINNED_FILE,
            CanvasCardType.IMAGE_TILE,
            CanvasCardType.RECENT_FILES -> card.id
        }
    }
}
