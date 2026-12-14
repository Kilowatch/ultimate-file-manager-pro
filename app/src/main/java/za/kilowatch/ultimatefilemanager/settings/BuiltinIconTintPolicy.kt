package za.kilowatch.ultimatefilemanager.settings

import za.kilowatch.ultimatefilemanager.R

/**
 * Pure-Kotlin tint eligibility policy for built-in drawable resources.
 * Kept free of Android framework state so plain-JUnit tests can verify it directly.
 */
object BuiltinIconTintPolicy {

    val NON_TINTED_BUILTIN_ICONS: Set<Int> = setOf(
        R.drawable.ic_shield_check,
        R.drawable.ic_shield_alert,
        R.drawable.ic_status_success,
        R.drawable.ic_status_warning,
        R.drawable.ic_status_error,
        R.drawable.ic_success,
        R.drawable.ic_remote_enabled,
        R.drawable.ic_tv_remote,
        R.drawable.ic_ribbon_medal,
        R.drawable.ic_drifting_scanner,
        R.drawable.ic_tip_jar_glow,
        R.drawable.ic_lightning,
        R.drawable.ic_remove_circle,
        R.drawable.ic_vpn_warning,
        R.drawable.ic_active_dot,
        R.drawable.ic_add_photo,
        R.drawable.ic_heart_outline
    )

    /**
     * Returns true when [resId] is a monochrome built-in icon that should receive
     * a theme contrast tint, and false for semantic or multi-color icons (or 0).
     */
    fun shouldTintBuiltinIcon(resId: Int): Boolean =
        resId != 0 && resId !in NON_TINTED_BUILTIN_ICONS
}
