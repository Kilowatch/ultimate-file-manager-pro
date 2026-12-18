package za.kilowatch.ultimatefilemanager.viewer.dialogs

import android.widget.LinearLayout
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.viewer.engine.Anime4kPreset
import za.kilowatch.ultimatefilemanager.viewer.tools.ShaderManager
import za.kilowatch.ultimatefilemanager.viewer.tools.ShaderManifestCodec

/**
 * Custom GLSL Shader Manager dialog (MPV Pro Engine):
 * import user `.glsl` shaders, toggle on/off, reorder, delete, or Disable All.
 */
class ShaderManagerDialog : BasePlayerPanelDialog() {

    var onImportShaderRequested: (() -> Unit)? = null
    var onShadersUpdated: ((List<String>) -> Unit)? = null

    private var bodyContainer: LinearLayout? = null

    override fun panelTitle(): String = getString(R.string.player_action_shaders)
    override fun panelSubtitle(): String = getString(R.string.player_shaders_subtitle)

    override fun buildContent(container: LinearLayout, footer: LinearLayout) {
        bodyContainer = container
        renderShaderList()

        addActionRow(footer, getString(R.string.player_shaders_import), selected = false) {
            onImportShaderRequested?.invoke()
        }
        addActionRow(footer, getString(R.string.player_shaders_disable_all), selected = false) {
            val mgr = ShaderManager(requireContext())
            mgr.disableAll()
            renderShaderList()
            onShadersUpdated?.invoke(emptyList())
        }
    }

    fun refreshList() {
        renderShaderList()
    }

    private fun renderShaderList() {
        val container = bodyContainer ?: return
        container.removeAllViews()
        val mgr = ShaderManager(requireContext())
        val shaders = mgr.listShaders()
        val enabledFiles = shaders.filter { it.enabled }.map { it.fileName }.toSet()

        addSectionHeader(container, getString(R.string.player_anime4k_presets_title))
        val presets = listOf(
            Anime4kPreset.FAST to getString(R.string.player_anime4k_fast),
            Anime4kPreset.BALANCED to getString(R.string.player_anime4k_balanced),
            Anime4kPreset.HIGH to getString(R.string.player_anime4k_high)
        )
        addChipRow(
            container,
            presets.map { (preset, label) ->
                val files = ShaderManifestCodec.anime4kFilesForPreset(preset).toSet()
                label to (enabledFiles.isNotEmpty() && files.all { it in enabledFiles } && enabledFiles.count { it.startsWith("Anime4K_") } == files.size)
            }
        ) { idx ->
            val paths = mgr.applyAnime4kPreset(presets[idx].first)
            renderShaderList()
            onShadersUpdated?.invoke(paths)
        }

        if (shaders.isEmpty()) {
            addSectionHeader(container, getString(R.string.player_shaders_empty))
            return
        }
        shaders.forEach { entry ->
            addActionRow(
                container = container,
                title = entry.name,
                subtitle = if (entry.enabled) getString(R.string.player_state_enabled) else getString(R.string.player_state_disabled),
                selected = entry.enabled
            ) {
                mgr.setShaderEnabled(entry.id, !entry.enabled)
                renderShaderList()
                onShadersUpdated?.invoke(mgr.getEnabledShaderPaths())
            }
            addChipRow(
                container,
                listOf(
                    getString(R.string.player_move_up) to false,
                    getString(R.string.player_move_down) to false,
                    getString(R.string.delete) to false
                )
            ) { actionIdx ->
                when (actionIdx) {
                    0 -> mgr.moveShader(entry.id, -1)
                    1 -> mgr.moveShader(entry.id, +1)
                    2 -> mgr.deleteShader(entry.id)
                }
                renderShaderList()
                onShadersUpdated?.invoke(mgr.getEnabledShaderPaths())
            }
        }
    }
}
