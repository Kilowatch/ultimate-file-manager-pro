package za.kilowatch.ultimatefilemanager.settings

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.FileTypeIconProvider
import za.kilowatch.ultimatefilemanager.util.ThemeColors

class ManageFavoritesAdapter(
    private val isTv: Boolean,
    private val onDeleteClick: (FavoritesManager.FavoriteItem) -> Unit
) : RecyclerView.Adapter<ManageFavoritesAdapter.FavoriteViewHolder>() {

    private var favorites: MutableList<FavoritesManager.FavoriteItem> = mutableListOf()

    fun submitList(newList: List<FavoritesManager.FavoriteItem>) {
        favorites.clear()
        favorites.addAll(newList)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FavoriteViewHolder {
        val layoutRes = if (isTv) R.layout.item_manage_favorite_tv else R.layout.item_manage_favorite
        val view = LayoutInflater.from(parent.context).inflate(layoutRes, parent, false)
        return FavoriteViewHolder(view)
    }

    override fun onBindViewHolder(holder: FavoriteViewHolder, position: Int) {
        val favorite = favorites[position]
        holder.bind(favorite)
    }

    override fun getItemCount(): Int = favorites.size

    inner class FavoriteViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val txtLabel: TextView = itemView.findViewById(R.id.txtLabel)
        private val txtPath: TextView = itemView.findViewById(R.id.txtPath)
        private val imgIcon: ImageView = itemView.findViewById(R.id.imgIcon)
        private val btnDelete: ImageView = itemView.findViewById(R.id.btnDelete)
        private val btnDeleteContainer: View? = itemView.findViewById(R.id.btnDeleteContainer)
        private val card: MaterialCardView = itemView.findViewById(R.id.cardFavorite)

        fun bind(item: FavoritesManager.FavoriteItem) {
            val ctx = itemView.context
            txtLabel.text = FileNameDisplayHelper.formatDisplayName(
                item.label,
                isDirectory = item.isFolder,
                showExtensions = ScrollingTextPreferenceManager.isShowFileExtensions(ctx)
            )

            val displayPath = if (item.isNetwork && item.shareId != null) {
                val netRepo = za.kilowatch.ultimatefilemanager.network.NetworkShareRepository.getInstance(ctx)
                val netShare = netRepo.getById(item.shareId)
                if (netShare != null) {
                    if (netShare.type == za.kilowatch.ultimatefilemanager.network.ShareType.SMB) {
                        val cleanPath = item.path.trimStart('/').replace('/', '\\')
                        "\\\\${netShare.host}\\$cleanPath"
                    } else {
                        "${netShare.name}:${item.path}"
                    }
                } else {
                    val onlineRepo = za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(ctx)
                    val onlineShare = onlineRepo.getById(item.shareId)
                    if (onlineShare != null) {
                        "${onlineShare.displayName}:${item.path}"
                    } else {
                        item.path
                    }
                }
            } else {
                item.path
            }
            val proto = FavoritesManager.getFavoriteProtocolLabel(ctx, item)
            txtPath.text = "$proto \u2022 $displayPath"
            val iconTint = if (isTv) ctx.getColor(R.color.tv_accent) else ThemeColors.primary(ctx)
            if (item.isFolder) {
                val isNetwork = !item.path.startsWith("/") && !item.path.startsWith("content://")
                val isCustomBitmap = IconCustomizationManager.applyFolderIcon(ctx, imgIcon, isNetwork = isNetwork, defaultTint = iconTint)
                if (isCustomBitmap) {
                    imgIcon.clearColorFilter()
                } else {
                    imgIcon.setColorFilter(iconTint)
                }
            } else {
                val isCustomBitmap = IconCustomizationManager.applyFileExtensionIcon(ctx, imgIcon, item.path.substringAfterLast('.', ""), defaultTint = iconTint)
                if (isCustomBitmap) {
                    imgIcon.clearColorFilter()
                } else {
                    imgIcon.setColorFilter(iconTint)
                }
            }

            val deleteAction = { onDeleteClick(item) }
            btnDelete.setOnClickListener { deleteAction() }
            btnDeleteContainer?.setOnClickListener { deleteAction() }

            if (isTv) {
                card.setOnClickListener { deleteAction() }
                setupTvCardFocus(card, btnDelete)
            } else {
                card.setCardBackgroundColor(ctx.getColor(R.color.mobile_glass_card))
                txtLabel.setTextColor(ctx.getColor(R.color.mobile_card_text_primary))
                txtPath.setTextColor(ctx.getColor(R.color.mobile_text_secondary))
            }
        }

        private fun setupTvCardFocus(card: MaterialCardView, btnDelete: ImageView) {
            val yellowFill  = ColorblindPalette.focusFill(card.context)
            val blackText   = ColorblindPalette.focusFillText(card.context)
            val glassColor  = itemView.context.getColor(R.color.tv_glass_white_10)
            val primaryText = itemView.context.getColor(R.color.tv_text_primary)
            val secondText  = itemView.context.getColor(R.color.tv_text_secondary)

            // Initial
            card.setCardBackgroundColor(glassColor)
            txtLabel.setTextColor(primaryText)
            txtPath.setTextColor(secondText)
            btnDelete.setColorFilter(secondText)

            card.setOnFocusChangeListener { _, hasFocus ->
                // The FR-06 marker is NOT assigned here. This card declares
                // `@drawable/selector_tv_card` as its XML foreground, and that selector's
                // focused state already carries the marker. Writing to `foreground` would
                // overwrite the whole selector, and since `marker()` returns null on blur
                // the card would permanently lose its glow rings and accent border the
                // first time it was focused -- with Colorblind Mode Off (FR-19).
                if (hasFocus) {
                    card.setCardBackgroundColor(yellowFill)
                    txtLabel.setTextColor(blackText)
                    txtPath.setTextColor(Color.parseColor("#333333"))
                    btnDelete.setColorFilter(blackText)
                } else {
                    card.setCardBackgroundColor(glassColor)
                    txtLabel.setTextColor(primaryText)
                    txtPath.setTextColor(secondText)
                    btnDelete.setColorFilter(secondText)
                }
            }

            btnDelete.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    btnDelete.setColorFilter(ColorblindPalette.tvErrorRed(card.context))
                } else {
                    if (card.hasFocus()) {
                        btnDelete.setColorFilter(blackText)
                    } else {
                        btnDelete.setColorFilter(secondText)
                    }
                }
            }
        }
    }
}
