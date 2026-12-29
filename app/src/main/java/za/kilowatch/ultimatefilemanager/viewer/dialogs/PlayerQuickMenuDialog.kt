package za.kilowatch.ultimatefilemanager.viewer.dialogs

import android.widget.LinearLayout
import android.widget.Toast
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.viewer.engine.AspectMode
import za.kilowatch.ultimatefilemanager.viewer.engine.DecoderMode
import za.kilowatch.ultimatefilemanager.viewer.engine.MpvRendererMode
import za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType

/**
 * Central mpvRx-style power-user hub for Mobile and Android TV.
 */
class PlayerQuickMenuDialog : BasePlayerPanelDialog() {

    interface Listener {
        fun onSwitchEngine(target: VideoEngineType)
        fun onSelectDecoderMode(mode: DecoderMode)
        fun onSelectRendererMode(mode: MpvRendererMode)
        fun onSelectAspectMode(mode: AspectMode)
        fun onOpenSpeedPicker()
        fun onToggleAbLoop()
        fun onStepFrameForward()
        fun onStepFrameBackward()
        fun onCaptureScreenshot()
        fun onOpenDelaySync()
        fun onOpenChapters()
        fun onOpenVideoTuning()
        fun onOpenAudioTuning()
        fun onOpenShaders()
        fun onOpenSleepTimer()
        fun onOpenPlaybackHistory()
        fun onOpenLayoutCustomizer()
        fun onOpenMediaInfo()
        fun onAddExternalSubtitle()
        fun onAddExternalAudio()
        fun onOpenLyrics()
    }

    var listener: Listener? = null
    var activeEngine: VideoEngineType = VideoEngineType.MPV_PRO
    var isMpvAvailable: Boolean = true
    var activeDecoder: DecoderMode = DecoderMode.AUTO
    var activeRenderer: MpvRendererMode = MpvRendererMode.AUTO
    var activeAspect: AspectMode = AspectMode.FIT
    var currentSpeed: Float = 1.0f
    var abLoopSummary: String? = null
    var chapterCount: Int = 0
    var sleepTimerSummary: String? = null
    var isAudioMode: Boolean = false
    var lyricsSummary: String? = null

    override fun panelTitle(): String = getString(R.string.player_quick_menu_title)

    override fun panelSubtitle(): String = if (activeEngine == VideoEngineType.MPV_PRO) {
        getString(R.string.player_engine_mpv_pro)
    } else {
        getString(R.string.player_engine_standard)
    }

    override fun buildContent(container: LinearLayout, footer: LinearLayout) {
        // 1. Engine Switcher (always visible; MPV Pro chip dimmed with toast when unavailable)
        addSectionHeader(container, getString(R.string.player_section_engine))
        val engines = listOf(
            getString(R.string.player_engine_mpv_pro) to (isMpvAvailable && activeEngine == VideoEngineType.MPV_PRO),
            getString(R.string.player_engine_standard) to (!isMpvAvailable || activeEngine == VideoEngineType.STANDARD)
        )
        val engineChips = addChipRow(container, engines) { idx ->
            if (idx == 0 && !isMpvAvailable) {
                Toast.makeText(
                    requireContext(),
                    getString(R.string.player_engine_mpv_unsupported),
                    Toast.LENGTH_LONG
                ).show()
                return@addChipRow
            }
            val target = if (idx == 0) VideoEngineType.MPV_PRO else VideoEngineType.STANDARD
            if (target != activeEngine) {
                listener?.onSwitchEngine(target)
                dismiss()
            }
        }
        if (!isMpvAvailable) {
            engineChips.firstOrNull()?.let { mpvChip ->
                mpvChip.alpha = if (mpvChip.hasFocus()) 1.0f else 0.45f
                val baseListener = mpvChip.onFocusChangeListener
                mpvChip.setOnFocusChangeListener { v, hasFocus ->
                    v.alpha = if (hasFocus) 1.0f else 0.45f
                    baseListener?.onFocusChange(v, hasFocus)
                }
            }
        }

        // 2. Decoder Mode (MPV Pro only)
        if (isMpvAvailable && activeEngine == VideoEngineType.MPV_PRO) {
            addSectionHeader(container, getString(R.string.player_decoder_mode_title))
            val decoders = listOf(
                DecoderMode.AUTO to getString(R.string.player_decoder_auto),
                DecoderMode.HW to getString(R.string.player_decoder_hw),
                DecoderMode.HW_PLUS to getString(R.string.player_decoder_hw_plus),
                DecoderMode.SW to getString(R.string.player_decoder_sw)
            )
            addChipRow(container, decoders.map { it.second to (it.first == activeDecoder) }) { idx ->
                listener?.onSelectDecoderMode(decoders[idx].first)
                dismiss()
            }

            addSectionHeader(container, getString(R.string.player_renderer_mode_title))
            val renderers = listOf(
                MpvRendererMode.AUTO to getString(R.string.player_renderer_auto),
                MpvRendererMode.GPU_NEXT_VULKAN to getString(R.string.player_renderer_gpu_next_vulkan),
                MpvRendererMode.GPU_NEXT_OPENGL to getString(R.string.player_renderer_gpu_next_opengl),
                MpvRendererMode.GPU_OPENGL to getString(R.string.player_renderer_gpu_opengl)
            )
            addChipRow(container, renderers.map { it.second to (it.first == activeRenderer) }) { idx ->
                listener?.onSelectRendererMode(renderers[idx].first)
                dismiss()
            }
        }

        // 3. Aspect Ratio / Crop
        addSectionHeader(container, getString(R.string.player_aspect_title))
        val aspects = listOf(
            AspectMode.FIT to getString(R.string.player_aspect_fit),
            AspectMode.FILL to getString(R.string.player_aspect_fill),
            AspectMode.STRETCH to getString(R.string.player_aspect_stretch),
            AspectMode.ORIGINAL to getString(R.string.player_aspect_original),
            AspectMode.RATIO_16_9 to "16:9",
            AspectMode.RATIO_4_3 to "4:3",
            AspectMode.RATIO_21_9 to "21:9"
        )
        addChipRow(container, aspects.map { it.second to (it.first == activeAspect) }) { idx ->
            listener?.onSelectAspectMode(aspects[idx].first)
            dismiss()
        }

        // 4. Playback Tools
        addSectionHeader(container, getString(R.string.player_section_playback_tools))
        addActionRow(
            container,
            getString(R.string.player_action_speed),
            String.format(java.util.Locale.US, "%.2fx", currentSpeed)
        ) {
            dismiss()
            listener?.onOpenSpeedPicker()
        }
        addActionRow(
            container,
            getString(R.string.player_action_ab_loop),
            abLoopSummary ?: getString(R.string.player_ab_loop_off),
            selected = abLoopSummary != null
        ) {
            dismiss()
            listener?.onToggleAbLoop()
        }
        addActionRow(container, getString(R.string.player_action_frame_step_forward)) {
            dismiss()
            listener?.onStepFrameForward()
        }
        addActionRow(container, getString(R.string.player_action_frame_step_backward)) {
            dismiss()
            listener?.onStepFrameBackward()
        }
        addActionRow(container, getString(R.string.player_action_screenshot)) {
            dismiss()
            listener?.onCaptureScreenshot()
        }

        // 5. Subtitles, Sync & Chapters
        addSectionHeader(container, getString(R.string.player_section_sync_chapters))
        addActionRow(
            container,
            getString(R.string.player_action_lyrics),
            lyricsSummary,
            enabled = isAudioMode
        ) {
            dismiss()
            listener?.onOpenLyrics()
        }
        addActionRow(container, getString(R.string.player_action_delay_sync)) {
            dismiss()
            listener?.onOpenDelaySync()
        }
        addActionRow(container, getString(R.string.player_action_load_ext_sub)) {
            dismiss()
            listener?.onAddExternalSubtitle()
        }
        addActionRow(container, getString(R.string.player_add_external_audio)) {
            dismiss()
            listener?.onAddExternalAudio()
        }
        addActionRow(
            container,
            getString(R.string.player_action_chapters),
            if (chapterCount > 0) "$chapterCount" else getString(R.string.player_chapters_none),
            enabled = chapterCount > 0
        ) {
            dismiss()
            listener?.onOpenChapters()
        }

        // 6. Video & Audio Tuning
        addSectionHeader(container, getString(R.string.player_section_tuning))
        val isMpv = activeEngine == VideoEngineType.MPV_PRO
        addActionRow(
            container,
            getString(R.string.player_action_video_tuning),
            if (isMpv) null else getString(R.string.player_mpv_only_badge),
            enabled = isMpv
        ) {
            dismiss()
            listener?.onOpenVideoTuning()
        }
        addActionRow(container, getString(R.string.player_action_audio_tuning)) {
            dismiss()
            listener?.onOpenAudioTuning()
        }
        addActionRow(
            container,
            getString(R.string.player_action_shaders),
            if (isMpv) null else getString(R.string.player_mpv_only_badge),
            enabled = isMpv
        ) {
            dismiss()
            listener?.onOpenShaders()
        }

        // 7. Convenience & Customization
        addSectionHeader(container, getString(R.string.player_section_convenience))
        addActionRow(
            container,
            getString(R.string.player_action_sleep_timer),
            sleepTimerSummary ?: getString(R.string.player_sleep_timer_off),
            selected = sleepTimerSummary != null
        ) {
            dismiss()
            listener?.onOpenSleepTimer()
        }
        addActionRow(container, getString(R.string.player_action_history)) {
            dismiss()
            listener?.onOpenPlaybackHistory()
        }
        addActionRow(container, getString(R.string.player_action_customize_controls)) {
            dismiss()
            listener?.onOpenLayoutCustomizer()
        }
        addActionRow(container, getString(R.string.video_info_title)) {
            dismiss()
            listener?.onOpenMediaInfo()
        }
    }
}
