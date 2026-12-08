package za.kilowatch.ultimatefilemanager.viewer.tools

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager

data class PlayerButtonSlot(
    val actionId: String,
    val visible: Boolean,
    val order: Int
)

/**
 * Customizable & reorderable player quick-action buttons across
 * Portrait, Landscape, and Android TV profiles (plain-JUnit safe, zero android.util.Log).
 */
object PlayerButtonConfig {

    const val PROFILE_PORTRAIT = "portrait"
    const val PROFILE_LANDSCAPE = "landscape"
    const val PROFILE_TV = "tv"

    // Action IDs
    const val ACTION_QUICK_MENU = "quick_menu"   // Protected (cannot hide)
    const val ACTION_SUBTITLES = "subtitles"
    const val ACTION_AUDIO_TRACK = "audio_track"
    const val ACTION_ASPECT = "aspect"
    const val ACTION_SPEED = "speed"
    const val ACTION_SCREEN_LOCK = "screen_lock" // Mobile only
    const val ACTION_ROTATE = "rotate"           // Mobile only
    const val ACTION_REPEAT = "repeat"
    const val ACTION_SHUFFLE = "shuffle"
    const val ACTION_INFO = "info"
    const val ACTION_CHAPTERS = "chapters"
    const val ACTION_DELAY_SYNC = "delay_sync"
    const val ACTION_AB_LOOP = "ab_loop"
    const val ACTION_FRAME_STEP = "frame_step"
    const val ACTION_SCREENSHOT = "screenshot"
    const val ACTION_VIDEO_TUNING = "video_tuning"
    const val ACTION_AUDIO_TUNING = "audio_tuning"
    const val ACTION_SHADERS = "shaders"
    const val ACTION_SLEEP_TIMER = "sleep_timer"
    const val ACTION_HISTORY = "history"

    /** Essential actions that can never be hidden so the user cannot lock themselves out. */
    val PROTECTED_ACTIONS = setOf(ACTION_QUICK_MENU)

    fun defaultSlots(profile: String): List<PlayerButtonSlot> {
        val base = when (profile) {
            PROFILE_TV -> listOf(
                ACTION_QUICK_MENU to true,
                ACTION_SUBTITLES to true,
                ACTION_AUDIO_TRACK to true,
                ACTION_ASPECT to true,
                ACTION_SPEED to true,
                ACTION_REPEAT to true,
                ACTION_SHUFFLE to true,
                ACTION_INFO to true,
                ACTION_CHAPTERS to false,
                ACTION_DELAY_SYNC to false,
                ACTION_AB_LOOP to false,
                ACTION_FRAME_STEP to false,
                ACTION_SCREENSHOT to false,
                ACTION_VIDEO_TUNING to false,
                ACTION_AUDIO_TUNING to false,
                ACTION_SHADERS to false,
                ACTION_SLEEP_TIMER to false,
                ACTION_HISTORY to false
            )
            PROFILE_LANDSCAPE -> listOf(
                ACTION_QUICK_MENU to true,
                ACTION_SCREEN_LOCK to true,
                ACTION_ROTATE to true,
                ACTION_ASPECT to true,
                ACTION_SPEED to true,
                ACTION_AUDIO_TRACK to true,
                ACTION_SUBTITLES to true,
                ACTION_SCREENSHOT to true,
                ACTION_INFO to true,
                ACTION_REPEAT to false,
                ACTION_SHUFFLE to false,
                ACTION_CHAPTERS to false,
                ACTION_DELAY_SYNC to false,
                ACTION_AB_LOOP to false,
                ACTION_FRAME_STEP to false,
                ACTION_VIDEO_TUNING to false,
                ACTION_AUDIO_TUNING to false,
                ACTION_SHADERS to false,
                ACTION_SLEEP_TIMER to false,
                ACTION_HISTORY to false
            )
            else -> listOf(
                ACTION_QUICK_MENU to true,
                ACTION_SCREEN_LOCK to true,
                ACTION_ROTATE to true,
                ACTION_ASPECT to true,
                ACTION_AUDIO_TRACK to true,
                ACTION_SUBTITLES to true,
                ACTION_INFO to true,
                ACTION_REPEAT to true,
                ACTION_SHUFFLE to true,
                ACTION_SPEED to false,
                ACTION_CHAPTERS to false,
                ACTION_DELAY_SYNC to false,
                ACTION_AB_LOOP to false,
                ACTION_FRAME_STEP to false,
                ACTION_SCREENSHOT to false,
                ACTION_VIDEO_TUNING to false,
                ACTION_AUDIO_TUNING to false,
                ACTION_SHADERS to false,
                ACTION_SLEEP_TIMER to false,
                ACTION_HISTORY to false
            )
        }
        return base.mapIndexed { idx, (id, vis) -> PlayerButtonSlot(id, vis, idx) }
    }

    fun encode(slots: List<PlayerButtonSlot>): String {
        val arr = JSONArray()
        enforceProtection(slots).forEachIndexed { idx, s ->
            arr.put(
                JSONObject().apply {
                    put("id", s.actionId)
                    put("visible", s.visible)
                    put("order", idx)
                }
            )
        }
        return arr.toString()
    }

    fun decode(json: String?, profile: String): List<PlayerButtonSlot> {
        val defaults = defaultSlots(profile)
        if (json.isNullOrBlank()) return defaults
        return try {
            val arr = JSONArray(json)
            val parsed = LinkedHashMap<String, PlayerButtonSlot>()
            val validIds = defaults.map { it.actionId }.toSet()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                if (id !in validIds) continue
                parsed[id] = PlayerButtonSlot(
                    actionId = id,
                    visible = o.optBoolean("visible", true),
                    order = o.optInt("order", i)
                )
            }
            // Append any newly introduced defaults not yet present in saved JSON
            var nextOrder = parsed.size
            for (d in defaults) {
                if (d.actionId !in parsed) {
                    parsed[d.actionId] = d.copy(order = nextOrder++)
                }
            }
            enforceProtection(parsed.values.sortedBy { it.order })
        } catch (_: Exception) {
            defaults
        }
    }

    fun enforceProtection(slots: List<PlayerButtonSlot>): List<PlayerButtonSlot> {
        return slots.sortedBy { it.order }.mapIndexed { idx, slot ->
            val vis = if (slot.actionId in PROTECTED_ACTIONS) true else slot.visible
            slot.copy(visible = vis, order = idx)
        }
    }

    fun move(slots: List<PlayerButtonSlot>, actionId: String, delta: Int): List<PlayerButtonSlot> {
        val list = slots.sortedBy { it.order }.toMutableList()
        val idx = list.indexOfFirst { it.actionId == actionId }
        if (idx < 0) return list
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return list
        val item = list.removeAt(idx)
        list.add(target, item)
        return enforceProtection(list.mapIndexed { i, s -> s.copy(order = i) })
    }

    fun toggleVisibility(slots: List<PlayerButtonSlot>, actionId: String, visible: Boolean): List<PlayerButtonSlot> {
        if (actionId in PROTECTED_ACTIONS) return enforceProtection(slots)
        return enforceProtection(slots.map { if (it.actionId == actionId) it.copy(visible = visible) else it })
    }

    fun load(context: Context, profile: String): List<PlayerButtonSlot> =
        decode(PlayerPreferencesManager.getButtonConfigJson(context, profile), profile)

    fun save(context: Context, profile: String, slots: List<PlayerButtonSlot>) {
        PlayerPreferencesManager.setButtonConfigJson(context, profile, encode(slots))
    }

    fun reset(context: Context, profile: String): List<PlayerButtonSlot> {
        PlayerPreferencesManager.setButtonConfigJson(context, profile, null)
        return defaultSlots(profile)
    }
}
