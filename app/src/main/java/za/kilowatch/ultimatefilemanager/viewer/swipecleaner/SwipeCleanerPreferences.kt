package za.kilowatch.ultimatefilemanager.viewer.swipecleaner

import android.content.Context

/**
 * SharedPreferences manager for Mobile Swipe Cleaner Mode (Issue #101).
 *
 * Image Viewer and Slideshow remember their Swipe Cleaner Mode toggle independently,
 * both OFF by default. The first-run guide flag is stored in "ufm_prefs" (matching
 * UFM's Interactive Guide standard), while mode toggles and Review Activity view mode
 * live in "swipe_cleaner_prefs" (registered in SettingsBackupManager mobile-only block).
 */
object SwipeCleanerPreferences {
    const val PREFS_NAME = "swipe_cleaner_prefs"
    private const val UFM_PREFS_NAME = "ufm_prefs"

    private const val KEY_IMAGE_VIEWER_ENABLED = "image_viewer_swipe_cleaner_enabled"
    private const val KEY_SLIDESHOW_ENABLED = "slideshow_swipe_cleaner_enabled"
    private const val KEY_REVIEW_VIEW_MODE = "review_view_mode"
    private const val KEY_GUIDE_SEEN = "swipe_cleaner_guide_seen"

    private const val VIEW_MODE_GRID = "grid"
    private const val VIEW_MODE_LIST = "list"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun ufmPrefs(context: Context) =
        context.applicationContext.getSharedPreferences(UFM_PREFS_NAME, Context.MODE_PRIVATE)

    fun isImageViewerEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_IMAGE_VIEWER_ENABLED, false)

    fun setImageViewerEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_IMAGE_VIEWER_ENABLED, enabled).apply()
    }

    fun isSlideshowEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SLIDESHOW_ENABLED, false)

    fun setSlideshowEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SLIDESHOW_ENABLED, enabled).apply()
    }

    fun isReviewGridMode(context: Context): Boolean =
        prefs(context).getString(KEY_REVIEW_VIEW_MODE, VIEW_MODE_GRID) != VIEW_MODE_LIST

    fun setReviewGridMode(context: Context, isGrid: Boolean) {
        prefs(context).edit()
            .putString(KEY_REVIEW_VIEW_MODE, if (isGrid) VIEW_MODE_GRID else VIEW_MODE_LIST)
            .apply()
    }

    fun hasSeenGuide(context: Context): Boolean =
        ufmPrefs(context).getBoolean(KEY_GUIDE_SEEN, false)

    fun markGuideSeen(context: Context) {
        ufmPrefs(context).edit().putBoolean(KEY_GUIDE_SEEN, true).apply()
    }
}
