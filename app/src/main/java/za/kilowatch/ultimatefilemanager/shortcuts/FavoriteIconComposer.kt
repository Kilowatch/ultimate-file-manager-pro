package za.kilowatch.ultimatefilemanager.shortcuts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeDiffEngine
import za.kilowatch.ultimatefilemanager.settings.FavoritesManager
import za.kilowatch.ultimatefilemanager.settings.IconCustomizationManager
import za.kilowatch.ultimatefilemanager.util.FileTypeIconProvider
import za.kilowatch.ultimatefilemanager.util.ThemeColors

/**
 * Composes home-screen launcher shortcut icons with the signature gold star badge at top-right.
 */
object FavoriteIconComposer {

    private const val BITMAP_SIZE = 192 // xxxhdpi shortcut icon size

    /**
     * Builds an [IconCompat] representing the favorite item with an overlaid gold star badge
     * (or a high-contrast numeric count badge when [badgeCount] > 0).
     */
    fun createShortcutIcon(
        context: Context,
        item: FavoritesManager.FavoriteItem,
        badgeCount: Int = 0
    ): IconCompat {
        val bitmap = composeIconBitmap(context, item, badgeCount)
        return IconCompat.createWithBitmap(bitmap)
    }

    /**
     * Renders a 192x192 bitmap containing:
     * 1. A circular frosted dark background disk.
     * 2. The centered file/folder icon (tinted with theme accent).
     * 3. The gold star badge (or numeric new-file badge when [badgeCount] > 0) in the top-right quadrant.
     */
    fun composeIconBitmap(
        context: Context,
        item: FavoritesManager.FavoriteItem,
        badgeCount: Int = 0
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(BITMAP_SIZE, BITMAP_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // 1. Draw rounded frosted background backing
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#22272E")
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#384252")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        val bgRect = RectF(6f, 6f, (BITMAP_SIZE - 6).toFloat(), (BITMAP_SIZE - 6).toFloat())
        val cornerRadius = 42f
        canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, bgPaint)
        canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, borderPaint)

        // 2. Draw base file/folder icon centered
        val iconRes = if (item.isFolder) {
            IconCustomizationManager.getEffectiveIconRes(context, "folder_default", R.drawable.ic_folder)
        } else {
            val ext = item.path.substringAfterLast('.', "")
            FileTypeIconProvider.iconForExtension(ext)
        }

        val baseDrawable = try {
            ContextCompat.getDrawable(context, iconRes)?.mutate()
        } catch (_: Exception) {
            null
        }
        if (baseDrawable != null) {
            val iconTint = try { ThemeColors.primary(context) } catch (_: Exception) { Color.WHITE }
            baseDrawable.setTint(iconTint)
            val iconPadding = 44
            baseDrawable.setBounds(
                iconPadding,
                iconPadding,
                BITMAP_SIZE - iconPadding,
                BITMAP_SIZE - iconPadding
            )
            baseDrawable.draw(canvas)
        }

        // 3. Draw numeric new-file badge (when badgeCount > 0) or gold star badge inside the
        // adaptive icon safe zone so MIUI 14 / OEM circular & squircle masks never clip it (Issue #109).
        val badgeText = FavoriteBadgeDiffEngine.formatBadgeCount(badgeCount)
        if (badgeText != null) {
            drawNumericBadge(canvas, badgeText, BITMAP_SIZE - 22f, 20f, 48f, 24f)
        } else {
            val starBadge = try {
                ContextCompat.getDrawable(context, R.drawable.ic_star_badge)?.mutate()
            } catch (_: Exception) {
                null
            }
            if (starBadge != null) {
                val badgeSize = 48
                val badgeRight = BITMAP_SIZE - 22
                val badgeTop = 20
                starBadge.setBounds(badgeRight - badgeSize, badgeTop, badgeRight, badgeTop + badgeSize)
                starBadge.draw(canvas)
            }
        }

        // 4. If network favorite, draw protocol pill badge at bottom
        if (item.isNetwork) {
            val protoLabel = FavoritesManager.getFavoriteProtocolLabel(context, item)
            val protoBadgeText = when (protoLabel.uppercase()) {
                "WEBDAV" -> "WDAV"
                "SMB" -> "SMB"
                "NFS" -> "NFS"
                "FTP" -> "FTP"
                "SFTP" -> "SFTP"
                "SCP" -> "SCP"
                "TV" -> "TV"
                "DLNA" -> "DLNA"
                "GOOGLE DRIVE" -> "GDRV"
                "ONEDRIVE" -> "1DRV"
                "DROPBOX" -> "DROP"
                "MEGA" -> "MEGA"
                "AMAZON S3" -> "S3"
                "IDRIVE E2" -> "E2"
                else -> protoLabel.take(4).uppercase()
            }

            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 19f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
            }

            val textWidth = textPaint.measureText(protoBadgeText)
            val pillPaddingH = 12f
            val pillWidth = textWidth + (pillPaddingH * 2)
            val pillHeight = 30f
            val pillLeft = (BITMAP_SIZE - pillWidth) / 2f
            val pillTop = BITMAP_SIZE - pillHeight - 14f
            val pillRect = RectF(pillLeft, pillTop, pillLeft + pillWidth, pillTop + pillHeight)

            val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#1B2129")
                style = Paint.Style.FILL
            }
            val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#4B5563")
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
            }

            canvas.drawRoundRect(pillRect, 10f, 10f, pillBgPaint)
            canvas.drawRoundRect(pillRect, 10f, 10f, pillStrokePaint)

            val textY = pillTop + (pillHeight / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
            canvas.drawText(protoBadgeText, pillRect.centerX(), textY, textPaint)
        }

        return bitmap
    }

    internal fun drawNumericBadge(
        canvas: Canvas,
        badgeText: String,
        right: Float,
        top: Float,
        height: Float,
        textSizePx: Float
    ) {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = textSizePx
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        val textWidth = textPaint.measureText(badgeText)
        val pillWidth = maxOf(height, textWidth + (height * 0.52f))
        val rect = RectF(right - pillWidth, top, right, top + height)
        val radius = height / 2f

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D93025")
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = maxOf(3f, height * 0.065f)
        }
        canvas.drawRoundRect(rect, radius, radius, fillPaint)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)

        val textY = rect.centerY() - ((textPaint.descent() + textPaint.ascent()) / 2f)
        canvas.drawText(badgeText, rect.centerX(), textY, textPaint)
    }
}
