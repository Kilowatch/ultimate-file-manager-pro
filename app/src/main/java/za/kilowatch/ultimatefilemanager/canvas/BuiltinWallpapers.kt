package za.kilowatch.ultimatefilemanager.canvas

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import za.kilowatch.ultimatefilemanager.R

/**
 * Curated offline wallpaper presets bundled as lightweight vector gradients.
 */
object BuiltinWallpapers {

    data class Entry(
        val id: String,
        @param:StringRes val nameRes: Int,
        @param:DrawableRes val drawableRes: Int
    )

    val ALPINE_MIST = Entry("alpine_mist", R.string.canvas_wp_name_alpine_mist, R.drawable.bg_canvas_wp_alpine_mist)
    val AURORA_NIGHT = Entry("aurora_night", R.string.canvas_wp_name_aurora_night, R.drawable.bg_canvas_wp_aurora_night)
    val DEEP_SLATE = Entry("deep_slate", R.string.canvas_wp_name_deep_slate, R.drawable.bg_canvas_wp_deep_slate)
    val OBSIDIAN_BLUE = Entry("obsidian_blue", R.string.canvas_wp_name_obsidian_blue, R.drawable.bg_canvas_wp_obsidian_blue)
    val WARM_DUSK = Entry("warm_dusk", R.string.canvas_wp_name_warm_dusk, R.drawable.bg_canvas_wp_warm_dusk)
    val FOREST_SHADOW = Entry("forest_shadow", R.string.canvas_wp_name_forest_shadow, R.drawable.bg_canvas_wp_forest_shadow)

    val ALL: List<Entry> = listOf(
        ALPINE_MIST,
        AURORA_NIGHT,
        DEEP_SLATE,
        OBSIDIAN_BLUE,
        WARM_DUSK,
        FOREST_SHADOW
    )

    fun findById(id: String?): Entry? = ALL.firstOrNull { it.id == id }
}
