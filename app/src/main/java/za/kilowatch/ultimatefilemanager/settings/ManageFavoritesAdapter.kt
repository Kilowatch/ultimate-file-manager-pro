package za.kilowatch.ultimatefilemanager.settings

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.NetworkShare
import za.kilowatch.ultimatefilemanager.network.NetworkShareRepository
import za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository
import za.kilowatch.ultimatefilemanager.network.ShareType
import za.kilowatch.ultimatefilemanager.util.ThemeColors

data class FavoriteUiItem(
    val favorite: FavoritesManager.FavoriteItem,
    val unseenCount: Int = 0
)

class ManageFavoritesAdapter(
    private val isTv: Boolean,
    private val onItemClick: (FavoritesManager.FavoriteItem) -> Unit,
    private val onDeleteClick: (FavoritesManager.FavoriteItem) -> Unit
) : ListAdapter<FavoriteUiItem, ManageFavoritesAdapter.FavoriteViewHolder>(FavoriteDiffCallback) {

    private object FavoriteDiffCallback : DiffUtil.ItemCallback<FavoriteUiItem>() {
        override fun areItemsTheSame(
            oldItem: FavoriteUiItem,
            newItem: FavoriteUiItem
        ): Boolean = oldItem.favorite.id == newItem.favorite.id

        override fun areContentsTheSame(
            oldItem: FavoriteUiItem,
            newItem: FavoriteUiItem
        ): Boolean = oldItem == newItem
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FavoriteViewHolder {
        val layoutRes = if (isTv) R.layout.item_manage_favorite_tv else R.layout.item_manage_favorite
        val view = LayoutInflater.from(parent.context).inflate(layoutRes, parent, false)
        return FavoriteViewHolder(view)
    }

    override fun onBindViewHolder(holder: FavoriteViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class FavoriteViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val txtLabel: TextView = itemView.findViewById(R.id.txtLabel)
        private val txtPath: TextView = itemView.findViewById(R.id.txtPath)
        private val txtDestinationBadge: TextView? = itemView.findViewById(R.id.txtDestinationBadge)
        private val txtFavBadgeCount: TextView? = itemView.findViewById(R.id.txtFavBadgeCount)
        private val imgIcon: ImageView = itemView.findViewById(R.id.imgIcon)
        private val btnDelete: ImageView = itemView.findViewById(R.id.btnDelete)
        private val btnDeleteContainer: View? = itemView.findViewById(R.id.btnDeleteContainer)
        private val card: MaterialCardView = itemView.findViewById(R.id.cardFavorite)

        private var currentItem: FavoritesManager.FavoriteItem? = null

        init {
            val deleteTarget: View = btnDeleteContainer ?: btnDelete
            deleteTarget.setOnClickListener {
                currentItem?.let(onDeleteClick)
            }
            card.setOnClickListener {
                currentItem?.let(onItemClick)
            }
            if (isTv) {
                setupTvCardFocusOnce()
            }
        }

        fun bind(uiItem: FavoriteUiItem) {
            val item = uiItem.favorite
            currentItem = item
            val ctx = itemView.context
            txtLabel.text = FileNameDisplayHelper.formatDisplayName(
                item.label,
                isDirectory = item.isFolder,
                showExtensions = ScrollingTextPreferenceManager.isShowFileExtensions(ctx)
            )

            var resolvedNetShare: NetworkShare? = null
            val displayPath = if (item.isNetwork && item.shareId != null) {
                val netShare = NetworkShareRepository.getInstance(ctx).getById(item.shareId)
                if (netShare != null) {
                    resolvedNetShare = netShare
                    if (netShare.type == ShareType.SMB) {
                        val cleanPath = item.path.trimStart('/').replace('/', '\\')
                        "\\\\${netShare.host}\\$cleanPath"
                    } else {
                        "${netShare.name}:${item.path}"
                    }
                } else {
                    val onlineShare = OnlineStorageRepository.getInstance(ctx).getById(item.shareId)
                    if (onlineShare != null) {
                        resolvedNetShare = onlineShare.toNetworkShare()
                        "${onlineShare.displayName}:${item.path}"
                    } else {
                        item.path
                    }
                }
            } else {
                item.path
            }

            val proto = FavoritesManager.getFavoriteProtocolLabel(ctx, item.isNetwork, item.shareId, resolvedNetShare)
            txtPath.text = "$proto \u2022 $displayPath"
            val destLabel = when (item.getDestination(isTv)) {
                FavoritesManager.FavoriteDestination.NONE -> ctx.getString(R.string.fav_badge_none)
                FavoritesManager.FavoriteDestination.MAIN_MENU -> ctx.getString(R.string.fav_badge_main_menu)
                FavoritesManager.FavoriteDestination.DEVICE_HOME -> ctx.getString(R.string.fav_badge_device_home)
                FavoritesManager.FavoriteDestination.BOTH -> ctx.getString(R.string.fav_badge_both)
            }
            txtDestinationBadge?.text = if (item.monitorNewFiles) {
                val monLabel = if (item.backgroundNotify) {
                    ctx.getString(R.string.fav_badge_monitoring_bg_active)
                } else {
                    ctx.getString(R.string.fav_badge_monitoring_active)
                }
                "$destLabel \u2022 $monLabel"
            } else {
                destLabel
            }

            val badgeCount = if (item.monitorNewFiles) uiItem.unseenCount else 0
            val badgeText = FavoriteBadgeDiffEngine.formatBadgeCount(badgeCount)
            if (badgeText != null && txtFavBadgeCount != null) {
                txtFavBadgeCount.visibility = View.VISIBLE
                txtFavBadgeCount.text = badgeText
                txtFavBadgeCount.contentDescription = ctx.resources.getQuantityString(
                    R.plurals.fav_badge_new_files_cd,
                    badgeCount,
                    item.label.ifBlank { item.path },
                    badgeCount
                )
                val bgColor = try {
                    ColorblindPalette.statusError(ctx)
                } catch (_: Exception) {
                    android.graphics.Color.parseColor("#D93025")
                }
                txtFavBadgeCount.backgroundTintList = ColorStateList.valueOf(bgColor)
                txtFavBadgeCount.setTextColor(android.graphics.Color.WHITE)
            } else {
                txtFavBadgeCount?.visibility = View.GONE
                txtFavBadgeCount?.contentDescription = null
            }

            val iconTint = if (isTv) ctx.getColor(R.color.tv_accent) else ThemeColors.primary(ctx)
            if (item.isFolder) {
                val isNetworkFolder = !item.path.startsWith("/") && !item.path.startsWith("content://")
                val isCustomBitmap = IconCustomizationManager.applyFolderIcon(
                    ctx, imgIcon, isNetwork = isNetworkFolder, defaultTint = iconTint
                )
                if (isCustomBitmap) {
                    imgIcon.clearColorFilter()
                } else {
                    imgIcon.setColorFilter(iconTint)
                }
            } else {
                val isCustomBitmap = IconCustomizationManager.applyFileExtensionIcon(
                    ctx, imgIcon, item.path.substringAfterLast('.', ""), defaultTint = iconTint
                )
                if (isCustomBitmap) {
                    imgIcon.clearColorFilter()
                } else {
                    imgIcon.setColorFilter(iconTint)
                }
            }

            if (isTv) {
                applyTvFocusState(card.isFocused, btnDelete.isFocused)
            } else {
                card.setCardBackgroundColor(ctx.getColor(R.color.mobile_glass_card))
                txtLabel.setTextColor(ctx.getColor(R.color.mobile_card_text_primary))
                txtPath.setTextColor(ctx.getColor(R.color.mobile_text_secondary))
                txtDestinationBadge?.setTextColor(ThemeColors.primary(ctx))
            }
        }

        private fun setupTvCardFocusOnce() {
            card.setOnFocusChangeListener { _, hasFocus ->
                applyTvFocusState(hasFocus, btnDelete.isFocused)
            }
            btnDelete.setOnFocusChangeListener { _, hasFocus ->
                applyTvFocusState(card.isFocused, hasFocus)
            }
        }

        private fun applyTvFocusState(cardFocused: Boolean, deleteFocused: Boolean) {
            val ctx = card.context
            val focusFill = ColorblindPalette.focusFill(ctx)
            val focusText = ColorblindPalette.focusFillText(ctx)
            val glassColor = ctx.getColor(R.color.tv_glass_white_10)
            val primaryText = ctx.getColor(R.color.tv_text_primary)
            val secondText = ctx.getColor(R.color.tv_text_secondary)

            if (cardFocused) {
                card.setCardBackgroundColor(focusFill)
                txtLabel.setTextColor(focusText)
                txtPath.setTextColor(focusText)
                txtDestinationBadge?.setTextColor(focusText)
            } else {
                card.setCardBackgroundColor(glassColor)
                txtLabel.setTextColor(primaryText)
                txtPath.setTextColor(secondText)
                txtDestinationBadge?.setTextColor(primaryText)
            }

            val deleteTint = when {
                deleteFocused -> ColorblindPalette.tvErrorRed(ctx)
                cardFocused -> focusText
                else -> secondText
            }
            btnDelete.imageTintList = ColorStateList.valueOf(deleteTint)
        }
    }
}
