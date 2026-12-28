package za.kilowatch.ultimatefilemanager.storage.recents

import za.kilowatch.ultimatefilemanager.indexing.recents.RecentFileItem
import za.kilowatch.ultimatefilemanager.storage.MainMenuViewModeManager

const val HOME_RECENTS_MIN_COUNT = 1
const val HOME_RECENTS_DEFAULT_COUNT = 5
const val HOME_RECENTS_MAX_COUNT = 200
const val HOME_RECENTS_INLINE_THRESHOLD = 10
const val HOME_RECENTS_QUERY_BUFFER = 15

/**
 * UI state for the mobile-only Home Page Recent Files category in Modern Categorized mode.
 */
sealed class HomeRecentFilesState {
    data object Loading : HomeRecentFilesState()
    data object TrackingDisabled : HomeRecentFilesState()
    data object PermissionRequired : HomeRecentFilesState()
    data object Empty : HomeRecentFilesState()
    data class Ready(val items: List<RecentFileItem>) : HomeRecentFilesState()
}

/**
 * Clamps a requested display count into the supported range [HOME_RECENTS_MIN_COUNT]..[HOME_RECENTS_MAX_COUNT].
 */
fun clampHomeRecentsCount(count: Int): Int {
    return count.coerceIn(HOME_RECENTS_MIN_COUNT, HOME_RECENTS_MAX_COUNT)
}

/**
 * Computes how many rows to query from Room so that even if a few top entries were deleted
 * externally before the next purge, up to [maxCount] valid surviving files can still be shown.
 */
fun computeHomeRecentsQueryLimit(maxCount: Int): Int {
    val clamped = clampHomeRecentsCount(maxCount)
    return minOf(HOME_RECENTS_MAX_COUNT, clamped + HOME_RECENTS_QUERY_BUFFER)
}

/**
 * Parses and validates a custom count string entered by the user.
 * Accepts ASCII digits only and returns the parsed count when strictly within
 * [HOME_RECENTS_MIN_COUNT]..[HOME_RECENTS_MAX_COUNT], or `null` otherwise.
 */
fun parseHomeRecentsCountInput(raw: String): Int? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || !trimmed.all { it in '0'..'9' }) return null
    val parsed = trimmed.toIntOrNull() ?: return null
    return if (parsed in HOME_RECENTS_MIN_COUNT..HOME_RECENTS_MAX_COUNT) parsed else null
}

/**
 * Resolves the UI state for the Home Page Recent Files category from tracking, access,
 * loading status, and observed items. Strictly caps [HomeRecentFilesState.Ready.items] to [maxCount].
 */
fun resolveHomeRecentFilesState(
    isTrackingEnabled: Boolean,
    hasAccess: Boolean,
    isLoading: Boolean,
    items: List<RecentFileItem>,
    maxCount: Int = HOME_RECENTS_DEFAULT_COUNT
): HomeRecentFilesState {
    if (!isTrackingEnabled) return HomeRecentFilesState.TrackingDisabled
    if (!hasAccess) return HomeRecentFilesState.PermissionRequired
    val capped = items.take(clampHomeRecentsCount(maxCount))
    if (capped.isNotEmpty()) return HomeRecentFilesState.Ready(capped)
    if (isLoading) return HomeRecentFilesState.Loading
    return HomeRecentFilesState.Empty
}

/**
 * Returns true when [mode] supports the mobile Home Page Recent Files experience
 * (Modern Categorized category or Custom Canvas bento card).
 */
fun isHomeRecentFilesSupportedMode(mode: MainMenuViewModeManager.ViewMode): Boolean {
    return mode == MainMenuViewModeManager.ViewMode.MODERN_CATEGORIZED ||
        mode == MainMenuViewModeManager.ViewMode.CUSTOM_CANVAS
}
