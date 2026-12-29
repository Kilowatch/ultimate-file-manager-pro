package za.kilowatch.ultimatefilemanager.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.recyclerview.widget.RecyclerView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.IconCustomizationManager
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager
import za.kilowatch.ultimatefilemanager.storage.QuickAccessManager

/**
 * Floating pill-shaped bottom action bar for mobile selection mode.
 * Dynamically renders user-configured quick action buttons (max 6),
 * handles paired dynamic toggles (Protect/Unprotect, Hide/Unhide, Pin/Unpin),
 * and provides smooth enter/exit slide animations.
 */
class FloatingQuickActionBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    data class SelectionState(
        val selectedCount: Int = 0,
        val isAllSelected: Boolean = false,
        val hasHidden: Boolean = false,
        val hasVisible: Boolean = false,
        val hasProtected: Boolean = false,
        val hasUnprotected: Boolean = false,
        val hasPinned: Boolean = false,
        val hasUnpinned: Boolean = false,
        val hasArchiveSelected: Boolean = false,
        val allImagesSelected: Boolean = false,
        val allAudioSelected: Boolean = false,
        val allVideosSelected: Boolean = false,
        val hasDirectories: Boolean = false,
        val allDirectoriesSelected: Boolean = false,
        val hasEncryptedFiles: Boolean = false,
        val hasUnencryptedFiles: Boolean = false,
        val allowInPlaceCrypto: Boolean = false
    )

    private val cardPill: LiquidGlassBarView
    private val actionsContainer: LinearLayout
    private val lensOverlay: LiquidGlassLensOverlay
    private var actionClickListener: ((actionId: String) -> Unit)? = null
    private var autoHideController: AutoHideScrollController? = null
    private var isAnimating = false

    init {
        // Prevent the tight wrap_content FrameLayout from clipping cardPill's rounded shadow
        clipChildren = false
        clipToPadding = false
        val view = LayoutInflater.from(context).inflate(R.layout.layout_floating_quick_bar, this, true)
        cardPill = view.findViewById(R.id.cardQuickBarPill)
        actionsContainer = view.findViewById(R.id.layoutQuickActionsContainer)
        lensOverlay = view.findViewById(R.id.lensQuickBar)
        lensOverlay.attach(cardPill, actionsContainer)
        applyGlassStyle()
        visibility = View.GONE
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val parentGroup = parent as? ViewGroup
        if (parentGroup != null) {
            for (i in 0 until parentGroup.childCount) {
                val child = parentGroup.getChildAt(i)
                if (child is eightbitlab.com.blurview.BlurTarget) {
                    cardPill.setupBlurTarget(child)
                    break
                }
            }
        }
        applyGlassStyle()
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        isAnimating = false
        autoHideController?.detach()
        super.onDetachedFromWindow()
    }

    /**
     * Attaches scroll-driven auto-hide to the host screen's file list [RecyclerView].
     * Translates only this bar without changing its visibility so sibling FAB anchors never jump.
     */
    fun attachToScrollable(recyclerView: RecyclerView?) {
        if (recyclerView == null) return
        val controller = autoHideController ?: AutoHideScrollController(
            barView = this,
            touchBlocker = { blocked -> cardPill.touchBlocked = blocked },
            isFeatureEnabled = { QuickAccessManager.isAutoHideOnScroll(context) },
            areAnimationsEnabled = { QuickAccessManager.areSystemAnimationsEnabled(context) },
            isBarActive = { visibility == View.VISIBLE && !isAnimating }
        ).also { autoHideController = it }
        controller.attach(recyclerView)
    }

    private fun applyGlassStyle() {
        val effects = QuickAccessManager.isEffectsEnabled(context)
        val animations = QuickAccessManager.areAnimationsActive(context)
        val isLight = ThemeHelper.isLightTheme(context)
        val screenBg = ThemeHelper.getRootBackgroundColor(context)
        val bg = ContextCompat.getColor(context, R.color.quick_bar_bg)
        val stroke = ContextCompat.getColor(context, R.color.quick_bar_stroke)

        cardPill.configureGlassStyle(
            baseTintColor = bg,
            baseStrokeColor = stroke,
            screenBgColor = screenBg,
            lightTheme = isLight
        )
        cardPill.configureFlatStyle(
            bgColor = bg,
            strokeColor = stroke,
            cornerRadiusDp = 28f,
            elevationDp = LiquidGlassBarView.GLASS_ELEVATION_DP
        )
        cardPill.pillMode = effects
        cardPill.glassEnabled = effects

        lensOverlay.isLightTheme = isLight
        lensOverlay.lensEnabled = effects
        lensOverlay.animationsEnabled = animations
    }

    fun setOnActionClickListener(listener: (actionId: String) -> Unit) {
        this.actionClickListener = listener
    }

    /**
     * Rebuilds and binds the quick bar action items given current selection state.
     */
    fun bindSelection(state: SelectionState) {
        val pm = ToolbarIconsPreferenceManager
        val actionIds = pm.getQuickBarItems(context).filter { actionId ->
            when (actionId) {
                pm.ACTION_COPY -> pm.isIconEnabled(context, pm.KEY_COPY)
                pm.ACTION_MOVE -> pm.isIconEnabled(context, pm.KEY_MOVE)
                pm.ACTION_DELETE -> pm.isIconEnabled(context, pm.KEY_DELETE)
                pm.ACTION_RENAME -> pm.isIconEnabled(context, pm.KEY_RENAME)
                pm.ACTION_SHARE -> pm.isIconEnabled(context, pm.KEY_SHARE)
                pm.ACTION_COMPRESS -> pm.isIconEnabled(context, pm.KEY_COMPRESS)
                pm.ACTION_EXTRACT -> pm.isIconEnabled(context, pm.KEY_EXTRACT)
                pm.ACTION_FAVORITE -> pm.isIconEnabled(context, pm.KEY_FAVORITE)
                pm.ACTION_PROTECT_UNPROTECT -> pm.isIconEnabled(context, pm.KEY_PROTECT) || pm.isIconEnabled(context, pm.KEY_UNPROTECT)
                pm.ACTION_ENCRYPT_DECRYPT -> state.allowInPlaceCrypto && pm.isIconEnabled(context, pm.KEY_ENCRYPT_DECRYPT)
                pm.ACTION_HIDE_UNHIDE -> pm.isIconEnabled(context, pm.KEY_HIDE) || pm.isIconEnabled(context, pm.KEY_UNHIDE)
                pm.ACTION_PIN_UNPIN -> pm.isIconEnabled(context, pm.KEY_PIN) || pm.isIconEnabled(context, pm.KEY_UNPIN)
                pm.ACTION_COPY_ENCRYPT -> pm.isIconEnabled(context, pm.KEY_COPY_ENCRYPT)
                pm.ACTION_MOVE_ENCRYPT -> pm.isIconEnabled(context, pm.KEY_MOVE_ENCRYPT)
                pm.ACTION_IMAGE_COMPRESS -> pm.isIconEnabled(context, pm.KEY_IMAGE_COMPRESS)
                pm.ACTION_CREATE_GIF -> pm.isIconEnabled(context, pm.KEY_CREATE_GIF)
                pm.ACTION_EXIF_TOOLS -> pm.isIconEnabled(context, pm.KEY_EXIF_TOOLS)
                pm.ACTION_SET_HOME_WALLPAPER -> pm.isIconEnabled(context, pm.KEY_SET_HOME_WALLPAPER) && state.allImagesSelected && state.selectedCount == 1
                pm.ACTION_SET_LOCK_WALLPAPER -> pm.isIconEnabled(context, pm.KEY_SET_LOCK_WALLPAPER) && state.allImagesSelected && state.selectedCount == 1
                pm.ACTION_SET_RINGTONE -> pm.isIconEnabled(context, pm.KEY_SET_RINGTONE) && state.allAudioSelected && state.selectedCount == 1
                pm.ACTION_SET_NOTIFICATION -> pm.isIconEnabled(context, pm.KEY_SET_NOTIFICATION) && state.allAudioSelected && state.selectedCount == 1
                pm.ACTION_SET_ALARM -> pm.isIconEnabled(context, pm.KEY_SET_ALARM) && state.allAudioSelected && state.selectedCount == 1
                pm.ACTION_MUSIC_TAGGER -> pm.isIconEnabled(context, pm.KEY_MUSIC_TAGGER) && state.allAudioSelected
                pm.ACTION_OPEN_WITH -> pm.isIconEnabled(context, pm.KEY_OPEN_WITH) && state.selectedCount == 1 && !state.hasDirectories
                pm.ACTION_OPEN_AS -> pm.isIconEnabled(context, pm.KEY_OPEN_AS) && state.selectedCount == 1 && !state.hasDirectories
                pm.ACTION_EXTRACT_SUBTITLES -> pm.isIconEnabled(context, pm.KEY_EXTRACT_SUBTITLES) && state.selectedCount == 1 && state.allVideosSelected && !state.hasDirectories
                pm.ACTION_EXTRACT_AUDIO -> pm.isIconEnabled(context, pm.KEY_EXTRACT_AUDIO) && state.selectedCount == 1 && state.allVideosSelected && !state.hasDirectories
                pm.ACTION_CONVERT_TO_MP4 -> pm.isIconEnabled(context, pm.KEY_CONVERT_TO_MP4) && state.selectedCount == 1 && state.allVideosSelected && !state.hasDirectories
                pm.ACTION_SELECT_ALL -> pm.isIconEnabled(context, pm.KEY_SELECT_ALL)
                pm.ACTION_INVERT_SELECTION -> pm.isIconEnabled(context, pm.KEY_INVERT_SELECTION)
                pm.ACTION_CHECKSUM -> pm.isIconEnabled(context, pm.KEY_CHECKSUM)
                pm.ACTION_TOOLS_HUB -> pm.isIconEnabled(context, pm.KEY_TOOLS_HUB)
                pm.ACTION_DELETE_RULES -> pm.isIconEnabled(context, pm.KEY_DELETE_RULES) && state.selectedCount > 0 && state.allDirectoriesSelected
                pm.ACTION_UPLOAD_OTHER_STORAGE -> pm.isIconEnabled(context, pm.KEY_UPLOAD_OTHER_STORAGE)
                pm.ACTION_MORE -> true
                else -> true
            }
        }
        val inflater = LayoutInflater.from(context)

        applyGlassStyle()
        // Selection changes must always reveal an auto-hidden Edit Mode bar
        if (visibility == View.VISIBLE) {
            autoHideController?.reveal(animate = true)
        }
        actionsContainer.removeAllViews()

        for (actionId in actionIds) {
            val buttonView = inflater.inflate(R.layout.item_quick_action_button, actionsContainer, false)
            val imgIcon = buttonView.findViewById<ImageView>(R.id.imgQuickActionIcon)
            val txtLabel = buttonView.findViewById<TextView>(R.id.txtQuickActionLabel)

            var resolvedIconRes: Int
            var resolvedNameRes: Int
            var customIconKey: String? = null
            var effectiveActionId = actionId

            when (actionId) {
                pm.ACTION_DELETE -> {
                    resolvedIconRes = R.drawable.ic_delete
                    resolvedNameRes = R.string.action_delete
                    customIconKey = "toolbar_delete"
                }
                pm.ACTION_COMPRESS -> {
                    resolvedIconRes = R.drawable.ic_compress
                    resolvedNameRes = R.string.action_compress
                    customIconKey = "toolbar_compress"
                }
                pm.ACTION_MOVE -> {
                    resolvedIconRes = R.drawable.ic_move
                    resolvedNameRes = R.string.action_move
                    customIconKey = "toolbar_move"
                }
                pm.ACTION_COPY -> {
                    resolvedIconRes = R.drawable.ic_copy
                    resolvedNameRes = R.string.action_copy
                    customIconKey = "toolbar_copy"
                }
                pm.ACTION_RENAME -> {
                    resolvedIconRes = R.drawable.ic_edit
                    resolvedNameRes = R.string.action_rename
                    customIconKey = "toolbar_rename"
                }
                pm.ACTION_SHARE -> {
                    resolvedIconRes = R.drawable.ic_share
                    resolvedNameRes = R.string.action_share
                    customIconKey = "toolbar_share"
                }
                pm.ACTION_PROTECT_UNPROTECT -> {
                    if (state.hasProtected && !state.hasUnprotected) {
                        resolvedIconRes = R.drawable.ic_shield_unprotected
                        resolvedNameRes = R.string.unprotect
                        customIconKey = "toolbar_unprotect"
                        effectiveActionId = "unprotect"
                    } else {
                        resolvedIconRes = R.drawable.ic_shield_protected
                        resolvedNameRes = R.string.protect
                        customIconKey = "toolbar_protect"
                        effectiveActionId = "protect"
                    }
                }
                pm.ACTION_ENCRYPT_DECRYPT -> {
                    if (state.hasEncryptedFiles && !state.hasUnencryptedFiles) {
                        resolvedIconRes = R.drawable.ic_file_ufm_encrypted
                        resolvedNameRes = R.string.action_decrypt
                        customIconKey = "file_ufm_encrypted"
                        effectiveActionId = "decrypt"
                    } else {
                        resolvedIconRes = R.drawable.ic_file_ufm_encrypted
                        resolvedNameRes = R.string.action_encrypt
                        customIconKey = "file_ufm_encrypted"
                        effectiveActionId = "encrypt"
                    }
                }
                pm.ACTION_HIDE_UNHIDE -> {
                    if (state.hasHidden && !state.hasVisible) {
                        resolvedIconRes = R.drawable.ic_eye
                        resolvedNameRes = R.string.unhide
                        customIconKey = "toolbar_unhide"
                        effectiveActionId = "unhide"
                    } else {
                        resolvedIconRes = R.drawable.ic_eye_off
                        resolvedNameRes = R.string.hide
                        customIconKey = "toolbar_hide"
                        effectiveActionId = "hide"
                    }
                }
                pm.ACTION_PIN_UNPIN -> {
                    if (state.hasPinned && !state.hasUnpinned) {
                        resolvedIconRes = R.drawable.ic_paperclip_off
                        resolvedNameRes = R.string.unpin
                        customIconKey = "toolbar_unpin"
                        effectiveActionId = "unpin"
                    } else {
                        resolvedIconRes = R.drawable.ic_paperclip
                        resolvedNameRes = R.string.pin
                        customIconKey = "toolbar_pin"
                        effectiveActionId = "pin"
                    }
                }
                pm.ACTION_FAVORITE -> {
                    resolvedIconRes = R.drawable.ic_star
                    resolvedNameRes = R.string.action_favorite
                    customIconKey = "toolbar_favorite"
                }
                pm.ACTION_SELECT_ALL -> {
                    resolvedIconRes = if (state.isAllSelected) R.drawable.ic_deselect_all else R.drawable.ic_select_all
                    resolvedNameRes = if (state.isAllSelected) R.string.action_deselect_all else R.string.action_select_all
                    customIconKey = "toolbar_select_all"
                }
                pm.ACTION_INVERT_SELECTION -> {
                    resolvedIconRes = R.drawable.ic_invert_selection
                    resolvedNameRes = R.string.action_invert_selection
                    customIconKey = "toolbar_invert_selection"
                }
                pm.ACTION_EXTRACT -> {
                    resolvedIconRes = R.drawable.ic_extract
                    resolvedNameRes = R.string.action_extract_here
                }
                pm.ACTION_IMAGE_COMPRESS -> {
                    resolvedIconRes = R.drawable.ic_compress_image
                    resolvedNameRes = R.string.action_compress_image
                    customIconKey = "toolbar_image_compress"
                }
                pm.ACTION_CREATE_GIF -> {
                    resolvedIconRes = R.drawable.ic_gif
                    resolvedNameRes = R.string.action_create_gif
                    customIconKey = "toolbar_create_gif"
                }
                pm.ACTION_EXIF_TOOLS -> {
                    resolvedIconRes = R.drawable.ic_exif_cleaner
                    resolvedNameRes = R.string.action_exif_cleaner_renamer
                    customIconKey = "toolbar_exif_cleaner"
                }
                pm.ACTION_TOOLS_HUB -> {
                    resolvedIconRes = R.drawable.ic_tools_hub
                    resolvedNameRes = R.string.tools_hub_title
                    customIconKey = "toolbar_tools_hub"
                }
                pm.ACTION_SET_HOME_WALLPAPER -> {
                    resolvedIconRes = R.drawable.ic_wallpaper_home
                    resolvedNameRes = R.string.action_set_home_wallpaper
                    customIconKey = "toolbar_set_home_wallpaper"
                }
                pm.ACTION_SET_LOCK_WALLPAPER -> {
                    resolvedIconRes = R.drawable.ic_wallpaper_lock
                    resolvedNameRes = R.string.action_set_lock_wallpaper
                    customIconKey = "toolbar_set_lock_wallpaper"
                }
                pm.ACTION_SET_RINGTONE -> {
                    resolvedIconRes = R.drawable.ic_ringtone
                    resolvedNameRes = R.string.action_set_ringtone
                    customIconKey = "toolbar_set_ringtone"
                }
                pm.ACTION_SET_NOTIFICATION -> {
                    resolvedIconRes = R.drawable.ic_notification_sound
                    resolvedNameRes = R.string.action_set_notification
                    customIconKey = "toolbar_set_notification"
                }
                pm.ACTION_SET_ALARM -> {
                    resolvedIconRes = R.drawable.ic_alarm_sound
                    resolvedNameRes = R.string.action_set_alarm
                    customIconKey = "toolbar_set_alarm"
                }
                pm.ACTION_MUSIC_TAGGER -> {
                    resolvedIconRes = R.drawable.ic_music_tag
                    resolvedNameRes = R.string.action_music_tagger
                    customIconKey = "toolbar_music_tagger"
                }
                pm.ACTION_DUPLICATE_FINDER -> {
                    resolvedIconRes = R.drawable.ic_duplicate_finder
                    resolvedNameRes = R.string.action_duplicate_finder
                    customIconKey = "toolbar_duplicate_finder"
                }
                pm.ACTION_LARGE_FILES_FINDER -> {
                    resolvedIconRes = R.drawable.ic_folder_large_files
                    resolvedNameRes = R.string.action_large_files_finder
                    customIconKey = "toolbar_large_files_finder"
                }
                pm.ACTION_CREATE_NEW -> {
                    resolvedIconRes = R.drawable.ic_create_new
                    resolvedNameRes = R.string.cd_create_new
                    customIconKey = "toolbar_create_new"
                }
                pm.ACTION_RETRIGGER_THUMBNAILS -> {
                    resolvedIconRes = R.drawable.ic_photo_video
                    resolvedNameRes = R.string.action_retrigger_thumbnails
                    customIconKey = "toolbar_retrigger_thumbnails"
                }
                pm.ACTION_COPY_ENCRYPT -> {
                    resolvedIconRes = R.drawable.ic_copy_encrypt
                    resolvedNameRes = R.string.action_copy_encrypt
                    customIconKey = "toolbar_copy_encrypt"
                }
                pm.ACTION_MOVE_ENCRYPT -> {
                    resolvedIconRes = R.drawable.ic_move_encrypt
                    resolvedNameRes = R.string.action_move_encrypt
                    customIconKey = "toolbar_move_encrypt"
                }
                pm.ACTION_CHECKSUM -> {
                    resolvedIconRes = R.drawable.ic_checksum
                    resolvedNameRes = R.string.action_checksum
                    customIconKey = "toolbar_checksum"
                }
                pm.ACTION_DELETE_RULES -> {
                    resolvedIconRes = R.drawable.ic_delete_rules
                    resolvedNameRes = R.string.action_delete_rules
                    customIconKey = "toolbar_delete_rules"
                }
                pm.ACTION_UPLOAD_OTHER_STORAGE -> {
                    resolvedIconRes = R.drawable.ic_cloud
                    resolvedNameRes = R.string.action_upload_other_storage
                    customIconKey = "toolbar_upload_other_storage"
                }
                pm.ACTION_OPEN_WITH -> {
                    resolvedIconRes = R.drawable.ic_apps
                    resolvedNameRes = R.string.toolbar_open_with
                    customIconKey = "toolbar_open_with"
                }
                pm.ACTION_OPEN_AS -> {
                    resolvedIconRes = R.drawable.ic_apps
                    resolvedNameRes = R.string.toolbar_open_as
                    customIconKey = "toolbar_open_as"
                }
                pm.ACTION_EXTRACT_SUBTITLES -> {
                    resolvedIconRes = R.drawable.ic_subtitles
                    resolvedNameRes = R.string.toolbar_extract_subtitles
                    customIconKey = "toolbar_extract_subtitles"
                }
                pm.ACTION_EXTRACT_AUDIO -> {
                    resolvedIconRes = R.drawable.ic_audio_track
                    resolvedNameRes = R.string.toolbar_extract_audio
                    customIconKey = "toolbar_extract_audio"
                }
                pm.ACTION_CONVERT_TO_MP4 -> {
                    resolvedIconRes = R.drawable.ic_convert_video
                    resolvedNameRes = R.string.toolbar_convert_to_mp4
                    customIconKey = "toolbar_convert_to_mp4"
                }
                pm.ACTION_MORE -> {
                    resolvedIconRes = R.drawable.ic_arrow_forward
                    resolvedNameRes = R.string.quick_bar_action_more
                }
                else -> {
                    resolvedIconRes = R.drawable.ic_more
                    resolvedNameRes = R.string.quick_bar_action_more
                }
            }

            imgIcon.setImageResource(resolvedIconRes)
            if (customIconKey != null) {
                IconCustomizationManager.applyToView(context, imgIcon, customIconKey, resolvedIconRes)
            }
            txtLabel.setText(resolvedNameRes)

            buttonView.setOnClickListener {
                actionClickListener?.invoke(effectiveActionId)
            }
            buttonView.setAccessibleTooltip(context.getString(resolvedNameRes))

            actionsContainer.addView(buttonView)
        }
    }

    /**
     * Shows the quick bar with a smooth slide-up and fade-in animation.
     */
    fun showAnimated(onShown: (() -> Unit)? = null) {
        applyGlassStyle()
        if (visibility == View.VISIBLE && alpha > 0.9f && autoHideController?.isHidden != true) {
            onShown?.invoke()
            return
        }
        autoHideController?.reset()
        animate().cancel()
        val effectsAnim = QuickAccessManager.areAnimationsActive(context)
        val systemAnim = QuickAccessManager.areSystemAnimationsEnabled(context)
        if (!systemAnim) {
            alpha = 1f
            translationY = 0f
            scaleX = 1f
            scaleY = 1f
            visibility = View.VISIBLE
            isAnimating = false
            onShown?.invoke()
            return
        }
        isAnimating = true
        alpha = 0f
        translationY = (36 * resources.displayMetrics.density)
        if (effectsAnim) {
            scaleX = 0.92f
            scaleY = 0.92f
        } else {
            scaleX = 1f
            scaleY = 1f
        }
        visibility = View.VISIBLE
        animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(if (effectsAnim) 260L else 220L)
            .setInterpolator(FastOutSlowInInterpolator())
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    isAnimating = false
                    onShown?.invoke()
                }
            })
            .start()
    }

    /**
     * Hides the quick bar with a smooth slide-down and fade-out animation.
     */
    fun hideAnimated(onHidden: (() -> Unit)? = null) {
        autoHideController?.reset()
        if (visibility != View.VISIBLE) {
            onHidden?.invoke()
            return
        }
        animate().cancel()
        if (!QuickAccessManager.areSystemAnimationsEnabled(context)) {
            visibility = View.GONE
            alpha = 1f
            translationY = 0f
            scaleX = 1f
            scaleY = 1f
            isAnimating = false
            onHidden?.invoke()
            return
        }
        val effectsAnim = QuickAccessManager.areAnimationsActive(context)
        isAnimating = true
        animate()
            .alpha(0f)
            .translationY((36 * resources.displayMetrics.density))
            .scaleX(if (effectsAnim) 0.94f else 1f)
            .scaleY(if (effectsAnim) 0.94f else 1f)
            .setDuration(180)
            .setInterpolator(DecelerateInterpolator())
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    visibility = View.GONE
                    scaleX = 1f
                    scaleY = 1f
                    isAnimating = false
                    onHidden?.invoke()
                }
            })
            .start()
    }
}
