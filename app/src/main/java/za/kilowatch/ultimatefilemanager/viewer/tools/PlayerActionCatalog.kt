package za.kilowatch.ultimatefilemanager.viewer.tools

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import za.kilowatch.ultimatefilemanager.R

/**
 * Shared metadata catalog mapping each [PlayerButtonConfig] action ID to its
 * display title and icon drawable for both the layout customizer preview/list
 * and the live player overlay.
 */
object PlayerActionCatalog {

    data class ActionMeta(
        @StringRes val titleRes: Int,
        @DrawableRes val iconRes: Int
    )

    private val entries: Map<String, ActionMeta> = mapOf(
        PlayerButtonConfig.ACTION_QUICK_MENU to ActionMeta(R.string.player_quick_menu_title, R.drawable.ic_player_more),
        PlayerButtonConfig.ACTION_SUBTITLES to ActionMeta(R.string.subtitles, R.drawable.ic_subtitles),
        PlayerButtonConfig.ACTION_AUDIO_TRACK to ActionMeta(R.string.audio_track, R.drawable.ic_audio_track),
        PlayerButtonConfig.ACTION_ASPECT to ActionMeta(R.string.player_aspect_title, R.drawable.ic_player_aspect),
        PlayerButtonConfig.ACTION_SPEED to ActionMeta(R.string.player_action_speed, R.drawable.ic_speed),
        PlayerButtonConfig.ACTION_SCREEN_LOCK to ActionMeta(R.string.player_screen_lock, R.drawable.ic_player_lock),
        PlayerButtonConfig.ACTION_ROTATE to ActionMeta(R.string.player_rotate_screen, R.drawable.ic_player_rotate),
        PlayerButtonConfig.ACTION_REPEAT to ActionMeta(R.string.repeat, R.drawable.ic_repeat),
        PlayerButtonConfig.ACTION_SHUFFLE to ActionMeta(R.string.icon_media_shuffle, R.drawable.ic_shuffle),
        PlayerButtonConfig.ACTION_SETTINGS to ActionMeta(R.string.settings_media_player_title, R.drawable.ic_gear),
        PlayerButtonConfig.ACTION_CHAPTERS to ActionMeta(R.string.player_action_chapters, R.drawable.ic_player_chapters),
        PlayerButtonConfig.ACTION_DELAY_SYNC to ActionMeta(R.string.player_action_delay_sync, R.drawable.ic_sync),
        PlayerButtonConfig.ACTION_AB_LOOP to ActionMeta(R.string.player_action_ab_loop, R.drawable.ic_player_ab_loop),
        PlayerButtonConfig.ACTION_FRAME_STEP to ActionMeta(R.string.player_action_frame_step_forward, R.drawable.ic_player_frame_step),
        PlayerButtonConfig.ACTION_SCREENSHOT to ActionMeta(R.string.player_action_screenshot, R.drawable.ic_player_screenshot),
        PlayerButtonConfig.ACTION_VIDEO_TUNING to ActionMeta(R.string.player_action_video_tuning, R.drawable.ic_player_tuning),
        PlayerButtonConfig.ACTION_AUDIO_TUNING to ActionMeta(R.string.player_action_audio_tuning, R.drawable.ic_player_eq),
        PlayerButtonConfig.ACTION_SHADERS to ActionMeta(R.string.player_action_shaders, R.drawable.ic_player_shaders),
        PlayerButtonConfig.ACTION_SLEEP_TIMER to ActionMeta(R.string.player_action_sleep_timer, R.drawable.ic_player_sleep_timer),
        PlayerButtonConfig.ACTION_HISTORY to ActionMeta(R.string.player_action_history, R.drawable.ic_player_history),
        PlayerButtonConfig.ACTION_LYRICS to ActionMeta(R.string.player_action_lyrics, R.drawable.ic_lyrics)
    )

    fun metaFor(actionId: String): ActionMeta? = entries[actionId]

    fun titleFor(context: Context, actionId: String): String =
        entries[actionId]?.let { context.getString(it.titleRes) } ?: actionId

    @DrawableRes
    fun iconFor(actionId: String): Int =
        entries[actionId]?.iconRes ?: R.drawable.ic_player_more
}
