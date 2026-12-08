package za.kilowatch.ultimatefilemanager.viewer.dialogs

import android.widget.LinearLayout
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.viewer.tools.PlayerButtonConfig
import za.kilowatch.ultimatefilemanager.viewer.tools.PlayerButtonSlot

/**
 * Customizable & reorderable player controls dialog supporting separate profiles
 * for Mobile Portrait, Mobile Landscape, and Android TV.
 */
class PlayerLayoutCustomizerDialog : BasePlayerPanelDialog() {

    var initialProfile: String = PlayerButtonConfig.PROFILE_PORTRAIT
    var onLayoutChanged: ((String) -> Unit)? = null

    private var activeProfile: String = PlayerButtonConfig.PROFILE_PORTRAIT
    private var slots: List<PlayerButtonSlot> = emptyList()
    private var listContainer: LinearLayout? = null

    override fun panelTitle(): String = getString(R.string.player_action_customize_controls)

    override fun buildContent(container: LinearLayout, footer: LinearLayout) {
        activeProfile = if (isTv) PlayerButtonConfig.PROFILE_TV else initialProfile

        if (!isTv) {
            addSectionHeader(container, getString(R.string.player_layout_profile))
            val profiles = listOf(
                PlayerButtonConfig.PROFILE_PORTRAIT to getString(R.string.player_layout_portrait),
                PlayerButtonConfig.PROFILE_LANDSCAPE to getString(R.string.player_layout_landscape)
            )
            val chips = addChipRow(container, profiles.map { it.second to (it.first == activeProfile) }) {}
            chips.forEachIndexed { idx, btn ->
                btn.setOnClickListener {
                    activeProfile = profiles[idx].first
                    chips.forEachIndexed { j, b -> b.isSelected = (j == idx) }
                    loadAndRender()
                }
            }
        }

        listContainer = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(listContainer)
        loadAndRender()

        addActionRow(footer, getString(R.string.player_layout_reset_default)) {
            slots = PlayerButtonConfig.reset(requireContext(), activeProfile)
            renderSlots()
            onLayoutChanged?.invoke(activeProfile)
        }
    }

    private fun loadAndRender() {
        slots = PlayerButtonConfig.load(requireContext(), activeProfile)
        renderSlots()
    }

    private fun renderSlots() {
        val target = listContainer ?: return
        target.removeAllViews()
        slots.forEach { slot ->
            val isProtected = slot.actionId in PlayerButtonConfig.PROTECTED_ACTIONS
            val label = labelForAction(slot.actionId)
            val status = when {
                isProtected -> getString(R.string.player_layout_always_visible)
                slot.visible -> getString(R.string.player_state_enabled)
                else -> getString(R.string.player_state_disabled)
            }
            addActionRow(
                container = target,
                title = label,
                subtitle = status,
                selected = slot.visible
            ) {
                if (!isProtected) {
                    slots = PlayerButtonConfig.toggleVisibility(slots, slot.actionId, !slot.visible)
                    PlayerButtonConfig.save(requireContext(), activeProfile, slots)
                    renderSlots()
                    onLayoutChanged?.invoke(activeProfile)
                }
            }
            addChipRow(
                target,
                listOf(
                    getString(R.string.player_move_up) to false,
                    getString(R.string.player_move_down) to false
                )
            ) { dirIdx ->
                val delta = if (dirIdx == 0) -1 else +1
                slots = PlayerButtonConfig.move(slots, slot.actionId, delta)
                PlayerButtonConfig.save(requireContext(), activeProfile, slots)
                renderSlots()
                onLayoutChanged?.invoke(activeProfile)
            }
        }
    }

    private fun labelForAction(actionId: String): String = when (actionId) {
        PlayerButtonConfig.ACTION_QUICK_MENU -> getString(R.string.player_quick_menu_title)
        PlayerButtonConfig.ACTION_SUBTITLES -> getString(R.string.subtitles)
        PlayerButtonConfig.ACTION_AUDIO_TRACK -> getString(R.string.audio_track)
        PlayerButtonConfig.ACTION_ASPECT -> getString(R.string.player_aspect_title)
        PlayerButtonConfig.ACTION_SPEED -> getString(R.string.player_action_speed)
        PlayerButtonConfig.ACTION_SCREEN_LOCK -> getString(R.string.player_screen_lock)
        PlayerButtonConfig.ACTION_ROTATE -> getString(R.string.player_rotate_screen)
        PlayerButtonConfig.ACTION_REPEAT -> getString(R.string.repeat)
        PlayerButtonConfig.ACTION_SHUFFLE -> getString(R.string.icon_media_shuffle)
        PlayerButtonConfig.ACTION_INFO -> getString(R.string.video_info_title)
        PlayerButtonConfig.ACTION_CHAPTERS -> getString(R.string.player_action_chapters)
        PlayerButtonConfig.ACTION_DELAY_SYNC -> getString(R.string.player_action_delay_sync)
        PlayerButtonConfig.ACTION_AB_LOOP -> getString(R.string.player_action_ab_loop)
        PlayerButtonConfig.ACTION_FRAME_STEP -> getString(R.string.player_action_frame_step_forward)
        PlayerButtonConfig.ACTION_SCREENSHOT -> getString(R.string.player_action_screenshot)
        PlayerButtonConfig.ACTION_VIDEO_TUNING -> getString(R.string.player_action_video_tuning)
        PlayerButtonConfig.ACTION_AUDIO_TUNING -> getString(R.string.player_action_audio_tuning)
        PlayerButtonConfig.ACTION_SHADERS -> getString(R.string.player_action_shaders)
        PlayerButtonConfig.ACTION_SLEEP_TIMER -> getString(R.string.player_action_sleep_timer)
        PlayerButtonConfig.ACTION_HISTORY -> getString(R.string.player_action_history)
        else -> actionId
    }
}
