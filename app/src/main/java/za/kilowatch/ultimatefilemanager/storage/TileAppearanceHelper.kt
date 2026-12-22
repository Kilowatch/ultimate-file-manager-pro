package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView
import za.kilowatch.ultimatefilemanager.R

/**
 * Shared helper for resolving custom tile title/subtitle text, applying independent
 * outer-card and inner-icon corner radii, and collapsing unused text space in both
 * Grid and List tile layouts (actual tiles and live previews).
 *
 * Pure Kotlin helpers ([resolveTitle], [resolveSubtitle], [mergeStyleOnly]) have no
 * Android framework or logging dependencies so they can be exercised by plain-JUnit tests.
 */
object TileAppearanceHelper {

    const val RADIUS_UNSET = -1
    const val DEFAULT_TILE_RADIUS_DP = 20
    const val DEFAULT_ICON_RADIUS_DP_MOBILE = 12
    const val DEFAULT_ICON_RADIUS_DP_TV = 16
    const val TILE_RADIUS_MAX_DP = 40
    const val ICON_RADIUS_MAX_DP = 55
    const val TV_RADIUS_STEP_DP = 2
    const val MAX_CUSTOM_TITLE_LENGTH = 60
    const val MAX_CUSTOM_SUBTITLE_LENGTH = 80

    /**
     * Sanitizes a persisted or imported corner radius value.
     * Values below 0 become [RADIUS_UNSET]; values above [maxDp] are clamped.
     */
    fun sanitizeRadius(raw: Int, maxDp: Int): Int {
        if (raw < 0) return RADIUS_UNSET
        return raw.coerceAtMost(maxDp)
    }

    /**
     * Resolves the effective title text for a tile.
     * Returns `null` when title display is disabled or the resulting text is blank.
     */
    fun resolveTitle(config: TileColorConfig, defaultTitle: String): String? {
        if (!config.showTitle) return null
        return config.customTitle.trim().ifEmpty { defaultTitle.trim() }.ifEmpty { null }
    }

    /**
     * Resolves the effective subtitle text for a tile.
     * Returns `null` when subtitle display is disabled or the resulting text is blank.
     */
    fun resolveSubtitle(config: TileColorConfig, defaultSubtitle: String): String? {
        if (!config.showSubtitle) return null
        return config.customSubtitle.trim().ifEmpty { defaultSubtitle.trim() }.ifEmpty { null }
    }

    /**
     * Copies style properties (colors, visibility toggles, and both corner radii) from
     * [source] onto [target] while preserving [target]'s own custom title and subtitle text.
     */
    fun mergeStyleOnly(target: TileColorConfig, source: TileColorConfig): TileColorConfig {
        return target.copy(
            ringColor = source.ringColor,
            iconColor = source.iconColor,
            iconBgColor = source.iconBgColor,
            tileBgColor = source.tileBgColor,
            labelColor = source.labelColor,
            showIcon = source.showIcon,
            showTitle = source.showTitle,
            showSubtitle = source.showSubtitle,
            tileCornerRadiusDp = source.tileCornerRadiusDp,
            iconCornerRadiusDp = source.iconCornerRadiusDp
        )
    }

    /**
     * Applies outer tile card radius and inner icon container radius/background.
     * When [TileColorConfig.iconCornerRadiusDp] is >= 0, it ALWAYS visibly rounds the
     * icon container — even when the icon background color is default (transparent).
     */
    fun applyRadii(
        context: Context,
        card: MaterialCardView,
        iconContainer: View?,
        config: TileColorConfig,
        isTv: Boolean,
        defaultCardRadiusPx: Float,
        defaultIconBgRes: Int = if (isTv) R.drawable.bg_glass_card else R.drawable.bg_btn_icon_frosted
    ) {
        val density = context.resources.displayMetrics.density

        // Outer card corner radius (MaterialCardView stroke/ring follows card.radius automatically)
        card.radius = if (config.tileCornerRadiusDp >= 0) {
            config.tileCornerRadiusDp * density
        } else {
            defaultCardRadiusPx
        }

        if (iconContainer == null) return
        iconContainer.visibility = if (config.showIcon) View.VISIBLE else View.GONE
        if (!config.showIcon) return

        val hasCustomIconRadius = config.iconCornerRadiusDp >= 0
        val hasCustomIconBg = config.iconBgColor != Color.TRANSPARENT

        if (hasCustomIconRadius) {
            val fillColor = if (hasCustomIconBg) {
                config.iconBgColor
            } else {
                ContextCompat.getColor(
                    context,
                    if (isTv) R.color.tv_glass_white_10 else R.color.mobile_glass_card
                )
            }
            val drawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = config.iconCornerRadiusDp * density
                setColor(fillColor)
                if (!isTv) {
                    setStroke(
                        (1 * density).toInt().coerceAtLeast(1),
                        ContextCompat.getColor(context, R.color.mobile_glass_stroke)
                    )
                }
            }
            iconContainer.background = drawable
        } else if (hasCustomIconBg) {
            if (isTv) {
                val drawable = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(config.iconBgColor)
                }
                iconContainer.background = drawable
            } else {
                val drawable = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10 * density
                    setColor(config.iconBgColor)
                    setStroke(
                        (1 * density).toInt().coerceAtLeast(1),
                        ContextCompat.getColor(context, R.color.mobile_glass_stroke)
                    )
                }
                iconContainer.background = drawable
            }
        } else {
            iconContainer.setBackgroundResource(defaultIconBgRes)
        }
    }

    /**
     * Resolves title/subtitle text and optimizes vertical space in Grid tiles so hidden
     * text views collapse completely instead of leaving blank gaps.
     */
    fun applyGridReflow(
        label: TextView,
        capacity: TextView,
        config: TileColorConfig,
        defaultTitle: String,
        defaultSubtitle: String,
        titleTopMarginDp: Int,
        subtitleTopMarginDp: Int
    ) {
        val density = label.resources.displayMetrics.density
        val titleText = resolveTitle(config, defaultTitle)
        val subtitleText = resolveSubtitle(config, defaultSubtitle)

        if (titleText != null) {
            label.text = titleText
            label.visibility = View.VISIBLE
            setTopMargin(label, (titleTopMarginDp * density).toInt())
        } else {
            label.text = ""
            label.visibility = View.GONE
            setTopMargin(label, 0)
        }

        if (subtitleText != null) {
            capacity.text = subtitleText
            capacity.visibility = View.VISIBLE
            val topDp = if (titleText != null) subtitleTopMarginDp else titleTopMarginDp
            setTopMargin(capacity, (topDp * density).toInt())
        } else {
            capacity.text = ""
            capacity.visibility = View.GONE
            setTopMargin(capacity, 0)
        }
    }

    /**
     * Resolves title/subtitle text and optimizes space in List tiles.
     * When both title and subtitle are hidden AND [hasProgressOrTrailing] is false,
     * the text column collapses and [iconContainer] centers horizontally inside the card.
     */
    fun applyListReflow(
        iconContainer: View?,
        textColumn: View?,
        label: TextView,
        capacity: TextView,
        hasProgressOrTrailing: Boolean,
        config: TileColorConfig,
        defaultTitle: String,
        defaultSubtitle: String,
        subtitleTopMarginDp: Int,
        isTv: Boolean
    ) {
        val density = label.resources.displayMetrics.density
        val titleText = resolveTitle(config, defaultTitle)
        val subtitleText = resolveSubtitle(config, defaultSubtitle)

        if (titleText != null) {
            label.text = titleText
            label.visibility = View.VISIBLE
        } else {
            label.text = ""
            label.visibility = View.GONE
        }

        if (subtitleText != null) {
            capacity.text = subtitleText
            capacity.visibility = View.VISIBLE
            val topDp = if (titleText != null) subtitleTopMarginDp else 0
            setTopMargin(capacity, (topDp * density).toInt())
        } else {
            capacity.text = ""
            capacity.visibility = View.GONE
            setTopMargin(capacity, 0)
        }

        val noText = titleText == null && subtitleText == null
        val centerIconOnly = noText && !hasProgressOrTrailing

        if (!isTv) {
            // Mobile List uses LinearLayout row + LinearLayout textColumn
            if (textColumn != null) {
                textColumn.visibility = if (centerIconOnly) View.GONE else View.VISIBLE
            }
            val row = iconContainer?.parent as? LinearLayout
            if (row != null) {
                row.gravity = if (centerIconOnly) Gravity.CENTER else Gravity.CENTER_VERTICAL
            }
        } else {
            // TV List uses ConstraintLayout; collapse textColumn if present and center icon horizontally
            if (textColumn != null) {
                textColumn.visibility = if (centerIconOnly) View.GONE else View.VISIBLE
            }
            val lp = iconContainer?.layoutParams as? ConstraintLayout.LayoutParams
            if (lp != null) {
                val targetEnd = if (centerIconOnly) {
                    ConstraintLayout.LayoutParams.PARENT_ID
                } else {
                    ConstraintLayout.LayoutParams.UNSET
                }
                if (lp.endToEnd != targetEnd) {
                    lp.endToEnd = targetEnd
                    iconContainer.layoutParams = lp
                }
            }
        }
    }

    private fun setTopMargin(view: View, marginPx: Int) {
        val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (lp.topMargin != marginPx) {
            lp.topMargin = marginPx
            view.layoutParams = lp
        }
    }
}
