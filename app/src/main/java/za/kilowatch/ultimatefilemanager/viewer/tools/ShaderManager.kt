package za.kilowatch.ultimatefilemanager.viewer.tools

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager
import za.kilowatch.ultimatefilemanager.viewer.engine.Anime4kPreset
import java.io.File
import java.util.UUID

data class ShaderEntry(
    val id: String,
    val name: String,
    val fileName: String,
    val enabled: Boolean,
    val order: Int
)

/**
 * Pure-Kotlin shader validation & manifest helpers (plain-JUnit safe, zero android.util.Log).
 */
object ShaderManifestCodec {
    const val MAX_SHADER_BYTES = 512 * 1024 // 512 KB
    const val MAX_SHADER_FILES = 64
    const val MAX_TOTAL_SHADER_BYTES = 16 * 1024 * 1024 // 16 MB
    private val SAFE_NAME_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*\\.(glsl|hook)$", RegexOption.IGNORE_CASE)

    fun sanitizeFileName(rawName: String): String {
        val base = rawName.substringAfterLast('/').substringAfterLast('\\').trim()
        var cleaned = base.replace(Regex("[^A-Za-z0-9._-]"), "_")
        while (cleaned.contains("..")) {
            cleaned = cleaned.replace("..", "_")
        }
        cleaned = cleaned.trimStart('.')
        if (cleaned.isBlank()) {
            return "shader_${System.currentTimeMillis()}.glsl"
        }
        return if (cleaned.endsWith(".glsl", ignoreCase = true) || cleaned.endsWith(".hook", ignoreCase = true)) {
            cleaned
        } else {
            "$cleaned.glsl"
        }
    }

    fun isSafeRelativeFileName(fileName: String): Boolean {
        if (fileName.isBlank() || fileName.contains("..")) return false
        return SAFE_NAME_REGEX.matches(fileName)
    }

    fun validateShaderBytes(bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_SHADER_BYTES) return false
        // Reject NUL bytes (binary files masquerading as .glsl)
        for (b in bytes) {
            if (b.toInt() == 0) return false
        }
        val text = String(bytes, Charsets.UTF_8)
        return text.isNotBlank()
    }

    fun encodeManifest(entries: List<ShaderEntry>): String {
        val arr = JSONArray()
        entries.sortedBy { it.order }.forEachIndexed { idx, e ->
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("name", e.name)
                    put("fileName", e.fileName)
                    put("enabled", e.enabled)
                    put("order", idx)
                }
            )
        }
        return arr.toString()
    }

    fun decodeManifest(json: String?): List<ShaderEntry> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val list = ArrayList<ShaderEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val fileName = o.optString("fileName", "")
                if (!isSafeRelativeFileName(fileName)) continue
                list.add(
                    ShaderEntry(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        name = o.optString("name", fileName),
                        fileName = fileName,
                        enabled = o.optBoolean("enabled", false),
                        order = o.optInt("order", i)
                    )
                )
            }
            list.sortedBy { it.order }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun buildMpvShaderList(entries: List<ShaderEntry>, shaderDirAbsolutePath: String): List<String> {
        val dir = shaderDirAbsolutePath.trimEnd('/', '\\')
        return entries
            .filter { it.enabled && isSafeRelativeFileName(it.fileName) }
            .sortedBy { it.order }
            .map { "$dir/${it.fileName}" }
    }

    fun anime4kFilesForPreset(preset: Anime4kPreset): List<String> = when (preset) {
        Anime4kPreset.FAST -> listOf(
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Restore_CNN_M.glsl",
            "Anime4K_Upscale_CNN_x2_M.glsl"
        )
        Anime4kPreset.BALANCED -> listOf(
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Restore_CNN_M.glsl",
            "Anime4K_Upscale_CNN_x2_M.glsl",
            "Anime4K_AutoDownscalePre_x2.glsl"
        )
        Anime4kPreset.HIGH -> listOf(
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Restore_CNN_L.glsl",
            "Anime4K_Upscale_CNN_x2_L.glsl",
            "Anime4K_AutoDownscalePre_x4.glsl"
        )
    }

    fun isValidMpvConfText(text: String): Boolean {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > 64 * 1024) return false
        return bytes.none { it.toInt() == 0 }
    }
}

class ShaderManager(private val context: Context) {

    companion object {
        const val SHADERS_DIR_NAME = "mpv_shaders"
    }

    fun getShadersDir(): File {
        val dir = File(context.filesDir, SHADERS_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun listShaders(): List<ShaderEntry> {
        val dir = getShadersDir()
        val entries = ShaderManifestCodec.decodeManifest(
            PlayerPreferencesManager.getShadersManifestJson(context)
        )
        return entries.filter { File(dir, it.fileName).exists() }
    }

    fun getEnabledShaderPaths(): List<String> =
        ShaderManifestCodec.buildMpvShaderList(listShaders(), getShadersDir().absolutePath)

    fun importShader(uri: Uri, displayName: String): Result<ShaderEntry> {
        return try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > ShaderManifestCodec.MAX_SHADER_BYTES) {
                        return Result.failure(IllegalArgumentException("Shader exceeds 512 KB limit"))
                    }
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            } ?: return Result.failure(IllegalArgumentException("Unable to read shader file"))
            if (!ShaderManifestCodec.validateShaderBytes(bytes)) {
                return Result.failure(IllegalArgumentException("Invalid or oversized .glsl shader (max 512 KB UTF-8)"))
            }
            val safeName = ShaderManifestCodec.sanitizeFileName(displayName)
            if (!ShaderManifestCodec.isSafeRelativeFileName(safeName)) {
                return Result.failure(IllegalArgumentException("Invalid shader filename"))
            }
            val current = listShaders().toMutableList()
            if (current.size >= ShaderManifestCodec.MAX_SHADER_FILES) {
                return Result.failure(IllegalStateException("Shader limit reached (${ShaderManifestCodec.MAX_SHADER_FILES})"))
            }
            val dir = getShadersDir()
            val canonicalDir = dir.canonicalFile
            var targetFile = File(dir, safeName)
            if (targetFile.exists()) {
                val stem = safeName.substringBeforeLast('.')
                val ext = safeName.substringAfterLast('.')
                targetFile = File(dir, "${stem}_${System.currentTimeMillis()}.$ext")
            }
            val canonicalTarget = targetFile.canonicalFile
            if (!canonicalTarget.path.startsWith(canonicalDir.path + File.separator)) {
                return Result.failure(SecurityException("Shader path escapes shader directory"))
            }
            canonicalTarget.writeBytes(bytes)
            val entry = ShaderEntry(
                id = UUID.randomUUID().toString(),
                name = displayName.substringBeforeLast('.').ifBlank { canonicalTarget.name },
                fileName = canonicalTarget.name,
                enabled = true,
                order = current.size
            )
            current.add(entry)
            saveManifest(current)
            Result.success(entry)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun setShaderEnabled(id: String, enabled: Boolean): List<ShaderEntry> {
        val updated = listShaders().map { if (it.id == id) it.copy(enabled = enabled) else it }
        saveManifest(updated)
        return updated
    }

    fun moveShader(id: String, delta: Int): List<ShaderEntry> {
        val list = listShaders().toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return list
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return list
        val item = list.removeAt(idx)
        list.add(target, item)
        val reindexed = list.mapIndexed { i, e -> e.copy(order = i) }
        saveManifest(reindexed)
        return reindexed
    }

    fun deleteShader(id: String): List<ShaderEntry> {
        val current = listShaders()
        val target = current.firstOrNull { it.id == id }
        if (target != null) {
            File(getShadersDir(), target.fileName).delete()
        }
        val remaining = current.filterNot { it.id == id }.mapIndexed { i, e -> e.copy(order = i) }
        saveManifest(remaining)
        return remaining
    }

    fun disableAll(): List<ShaderEntry> {
        val updated = listShaders().map { it.copy(enabled = false) }
        saveManifest(updated)
        return updated
    }

    /**
     * Extracts bundled MIT-licensed Anime4K v4 shader passes from `assets/shaders/anime4k/`
     * into `filesDir/mpv_shaders/` and enables the selected preset chain in order.
     */
    fun applyAnime4kPreset(preset: Anime4kPreset): List<String> {
        val dir = getShadersDir()
        val presetFiles = ShaderManifestCodec.anime4kFilesForPreset(preset)
        for (fileName in presetFiles) {
            if (!ShaderManifestCodec.isSafeRelativeFileName(fileName)) continue
            val target = File(dir, fileName)
            if (!target.isFile || target.length() == 0L) {
                runCatching {
                    context.assets.open("shaders/anime4k/$fileName").use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
        }
        val existingCustom = listShaders().filterNot { it.fileName.startsWith("Anime4K_") }
        val presetEntries = presetFiles.mapIndexedNotNull { idx, fileName ->
            val f = File(dir, fileName)
            if (!f.isFile || f.length() == 0L) return@mapIndexedNotNull null
            ShaderEntry(
                id = "anime4k_${fileName.removeSuffix(".glsl").lowercase(java.util.Locale.ROOT)}",
                name = fileName.removeSuffix(".glsl").replace('_', ' '),
                fileName = fileName,
                enabled = true,
                order = idx
            )
        }
        val offset = presetEntries.size
        val merged = presetEntries + existingCustom.mapIndexed { idx, e -> e.copy(order = offset + idx) }
        saveManifest(merged)
        return getEnabledShaderPaths()
    }

    private fun saveManifest(entries: List<ShaderEntry>) {
        PlayerPreferencesManager.setShadersManifestJson(
            context,
            ShaderManifestCodec.encodeManifest(entries)
        )
    }
}
