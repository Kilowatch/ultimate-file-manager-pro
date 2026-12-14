package za.kilowatch.ultimatefilemanager.viewer.lyrics

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.audio.AudioTagManager
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.io.File

/**
 * Discovers and loads embedded, sidecar `.lrc`, and external `.lrc` lyrics off the main thread.
 */
object LyricsRepository {

    private const val TAG = "LyricsRepository"

    suspend fun loadLyricsForTrack(
        context: Context,
        trackPathOrUri: String
    ): List<LyricTrack> = withContext(Dispatchers.IO) {
        if (trackPathOrUri.isBlank()) return@withContext emptyList()
        val results = mutableListOf<LyricTrack>()
        val isRemoteUrl = trackPathOrUri.startsWith("http://", ignoreCase = true) ||
            trackPathOrUri.startsWith("https://", ignoreCase = true) ||
            trackPathOrUri.startsWith("smb://", ignoreCase = true) ||
            trackPathOrUri.startsWith("ftp://", ignoreCase = true) ||
            trackPathOrUri.startsWith("sftp://", ignoreCase = true) ||
            trackPathOrUri.startsWith("webdav://", ignoreCase = true)

        if (isRemoteUrl) {
            return@withContext emptyList()
        }

        // 1. Sidecar .lrc discovery (local or SAF)
        try {
            discoverSidecarLrcFiles(context, trackPathOrUri, results)
        } catch (e: Exception) {
            GoRoLog.w(TAG, "Sidecar LRC scan failed: ${e.message}")
        }

        // 2. Embedded lyrics: direct ID3v2 (USLT/SYLT/ULT/TXXX) for MP3 (local, SAF, or content:// URI)
        //    plus AudioTagManager fallback for FLAC/M4A/OGG/Opus/WMA.
        var foundEmbedded = false
        try {
            openStreamFromPathOrUri(context, trackPathOrUri)?.use { stream ->
                val extracted = Id3LyricsExtractor.extract(stream)
                extracted.forEachIndexed { idx, item ->
                    val langSuffix = if (item.language.isNotBlank()) " (${item.language})" else ""
                    if (item.syncedLines.isNotEmpty()) {
                        foundEmbedded = true
                        val plain = item.syncedLines.joinToString("\n") { it.text }.trim()
                        results.add(
                            LyricTrack(
                                id = "embedded:id3:${trackPathOrUri.hashCode()}:$idx",
                                label = context.getString(R.string.player_lyrics_embedded) + langSuffix,
                                sourceType = LyricSourceType.EMBEDDED,
                                isSynced = true,
                                lines = item.syncedLines,
                                plainText = plain,
                                lrcOffsetMs = 0L,
                                pathOrUri = null
                            )
                        )
                    } else if (item.unsyncedText.isNotBlank()) {
                        val parsed = LrcParser.parse(item.unsyncedText)
                        if (parsed.isSynced || parsed.plainText.isNotEmpty()) {
                            foundEmbedded = true
                            results.add(
                                LyricTrack(
                                    id = "embedded:id3:${trackPathOrUri.hashCode()}:$idx",
                                    label = context.getString(R.string.player_lyrics_embedded) + langSuffix,
                                    sourceType = LyricSourceType.EMBEDDED,
                                    isSynced = parsed.isSynced,
                                    lines = parsed.lines,
                                    plainText = parsed.plainText,
                                    lrcOffsetMs = parsed.lrcOffsetMs,
                                    pathOrUri = null
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            GoRoLog.w(TAG, "ID3 lyrics extraction failed: ${e.message}")
        }

        if (!foundEmbedded && !trackPathOrUri.startsWith("content://")) {
            try {
                val tags = AudioTagManager.readTags(context, File(trackPathOrUri))
                val rawEmbedded = tags?.lyrics?.trim().orEmpty()
                if (rawEmbedded.isNotEmpty()) {
                    val parsed = LrcParser.parse(rawEmbedded)
                    if (parsed.isSynced || parsed.plainText.isNotEmpty()) {
                        results.add(
                            LyricTrack(
                                id = "embedded:${trackPathOrUri.hashCode()}",
                                label = context.getString(R.string.player_lyrics_embedded),
                                sourceType = LyricSourceType.EMBEDDED,
                                isSynced = parsed.isSynced,
                                lines = parsed.lines,
                                plainText = parsed.plainText,
                                lrcOffsetMs = parsed.lrcOffsetMs,
                                pathOrUri = null
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                GoRoLog.w(TAG, "Embedded lyrics read failed: ${e.message}")
            }
        }

        results
    }

    suspend fun loadExternalLrc(
        context: Context,
        pathOrUri: String,
        displayName: String? = null
    ): LyricTrack? = withContext(Dispatchers.IO) {
        try {
            val resolvedName = displayName?.takeIf { it.isNotBlank() }
                ?: extractFileName(pathOrUri)
            if (resolvedName.endsWith(".cdg", ignoreCase = true) ||
                pathOrUri.endsWith(".cdg", ignoreCase = true)
            ) {
                val bytes = readBytesFromPathOrUri(context, pathOrUri) ?: return@withContext null
                if (bytes.size < CdgDecoder.PACKET_SIZE) return@withContext null
                return@withContext LyricTrack(
                    id = "ext:$pathOrUri",
                    label = resolvedName,
                    sourceType = LyricSourceType.EXTERNAL_CDG,
                    isSynced = true,
                    lines = emptyList(),
                    plainText = "",
                    pathOrUri = pathOrUri,
                    isCdg = true,
                    cdgData = bytes
                )
            }
            val content = readTextFromPathOrUri(context, pathOrUri) ?: return@withContext null
            val parsed = LrcParser.parse(content)
            if (!parsed.isSynced && parsed.plainText.isEmpty()) return@withContext null
            LyricTrack(
                id = "ext:$pathOrUri",
                label = resolvedName,
                sourceType = LyricSourceType.EXTERNAL_LRC,
                isSynced = parsed.isSynced,
                lines = parsed.lines,
                plainText = parsed.plainText,
                lrcOffsetMs = parsed.lrcOffsetMs,
                pathOrUri = pathOrUri
            )
        } catch (e: Exception) {
            GoRoLog.w(TAG, "Failed to load external lyrics ($pathOrUri): ${e.message}")
            null
        }
    }

    fun selectBestDefaultTrack(tracks: List<LyricTrack>): LyricTrack? {
        if (tracks.isEmpty()) return null
        return tracks.firstOrNull { it.sourceType == LyricSourceType.SIDECAR_CDG }
            ?: tracks.firstOrNull { it.sourceType == LyricSourceType.SIDECAR_LRC && it.isSynced }
            ?: tracks.firstOrNull { it.sourceType == LyricSourceType.EMBEDDED && it.isSynced }
            ?: tracks.firstOrNull { it.sourceType == LyricSourceType.EXTERNAL_CDG }
            ?: tracks.firstOrNull { it.sourceType == LyricSourceType.EXTERNAL_LRC && it.isSynced }
            ?: tracks.firstOrNull { it.sourceType == LyricSourceType.SIDECAR_LRC }
            ?: tracks.firstOrNull { it.sourceType == LyricSourceType.EMBEDDED }
            ?: tracks.firstOrNull()
    }

    private fun discoverSidecarLrcFiles(
        context: Context,
        trackPathOrUri: String,
        out: MutableList<LyricTrack>
    ) {
        if (trackPathOrUri.startsWith("content://")) {
            return
        }
        val audioFile = File(trackPathOrUri)
        val parentPath = audioFile.parent ?: return
        val baseName = audioFile.nameWithoutExtension
        if (baseName.isEmpty()) return

        val isSaf = SafTreeManager.isSaf(context, audioFile)
        if (isSaf) {
            val siblings = SafTreeManager.listFiles(context, parentPath)
            for (sibling in siblings) {
                if (sibling.isDirectory) continue
                val name = sibling.name
                if (isMatchingCdgName(name, baseName)) {
                    val bytes = readBytesFromPathOrUri(context, sibling.absolutePath) ?: continue
                    if (bytes.size >= CdgDecoder.PACKET_SIZE) {
                        out.add(
                            LyricTrack(
                                id = "sidecar:${sibling.absolutePath}",
                                label = name,
                                sourceType = LyricSourceType.SIDECAR_CDG,
                                isSynced = true,
                                lines = emptyList(),
                                plainText = "",
                                pathOrUri = sibling.absolutePath,
                                isCdg = true,
                                cdgData = bytes
                            )
                        )
                    }
                } else if (isMatchingLrcName(name, baseName)) {
                    val content = readTextFromPathOrUri(context, sibling.absolutePath) ?: continue
                    val parsed = LrcParser.parse(content)
                    if (parsed.isSynced || parsed.plainText.isNotEmpty()) {
                        out.add(
                            LyricTrack(
                                id = "sidecar:${sibling.absolutePath}",
                                label = name,
                                sourceType = LyricSourceType.SIDECAR_LRC,
                                isSynced = parsed.isSynced,
                                lines = parsed.lines,
                                plainText = parsed.plainText,
                                lrcOffsetMs = parsed.lrcOffsetMs,
                                pathOrUri = sibling.absolutePath
                            )
                        )
                    }
                }
            }
        } else {
            val parentDir = audioFile.parentFile ?: return
            if (!parentDir.exists() || !parentDir.isDirectory) return
            val candidates = parentDir.listFiles { f ->
                f.isFile && (isMatchingLrcName(f.name, baseName) || isMatchingCdgName(f.name, baseName))
            } ?: return
            for (lrcFile in candidates.sortedBy { it.name.length }) {
                if (isMatchingCdgName(lrcFile.name, baseName)) {
                    val bytes = readBytesFromPathOrUri(context, lrcFile.absolutePath) ?: continue
                    if (bytes.size >= CdgDecoder.PACKET_SIZE) {
                        out.add(
                            LyricTrack(
                                id = "sidecar:${lrcFile.absolutePath}",
                                label = lrcFile.name,
                                sourceType = LyricSourceType.SIDECAR_CDG,
                                isSynced = true,
                                lines = emptyList(),
                                plainText = "",
                                pathOrUri = lrcFile.absolutePath,
                                isCdg = true,
                                cdgData = bytes
                            )
                        )
                    }
                    continue
                }
                val content = readTextFromPathOrUri(context, lrcFile.absolutePath) ?: continue
                val parsed = LrcParser.parse(content)
                if (parsed.isSynced || parsed.plainText.isNotEmpty()) {
                    out.add(
                        LyricTrack(
                            id = "sidecar:${lrcFile.absolutePath}",
                            label = lrcFile.name,
                            sourceType = LyricSourceType.SIDECAR_LRC,
                            isSynced = parsed.isSynced,
                            lines = parsed.lines,
                            plainText = parsed.plainText,
                            lrcOffsetMs = parsed.lrcOffsetMs,
                            pathOrUri = lrcFile.absolutePath
                        )
                    )
                }
            }
        }
    }

    internal fun isMatchingLrcName(candidateName: String, audioBaseName: String): Boolean {
        if (!candidateName.endsWith(".lrc", ignoreCase = true)) return false
        val withoutExt = candidateName.dropLast(4)
        return withoutExt.equals(audioBaseName, ignoreCase = true) ||
            withoutExt.startsWith("$audioBaseName.", ignoreCase = true)
    }

    internal fun isMatchingCdgName(candidateName: String, audioBaseName: String): Boolean {
        if (!candidateName.endsWith(".cdg", ignoreCase = true)) return false
        val withoutExt = candidateName.dropLast(4)
        return withoutExt.equals(audioBaseName, ignoreCase = true) ||
            withoutExt.startsWith("$audioBaseName.", ignoreCase = true)
    }

    private fun readBytesFromPathOrUri(context: Context, pathOrUri: String): ByteArray? {
        return openStreamFromPathOrUri(context, pathOrUri)?.use { it.readBytes() }
    }

    private fun openStreamFromPathOrUri(context: Context, pathOrUri: String): java.io.InputStream? {
        return if (pathOrUri.startsWith("content://")) {
            context.contentResolver.openInputStream(Uri.parse(pathOrUri))
        } else {
            val file = File(pathOrUri)
            if (file.exists() && file.canRead()) {
                file.inputStream()
            } else if (SafTreeManager.isSafPath(pathOrUri) || SafTreeManager.hasTreePermissionForPath(context, pathOrUri)) {
                val docUri = SafTreeManager.getDocumentUriForPath(context, pathOrUri) ?: return null
                context.contentResolver.openInputStream(docUri)
            } else {
                null
            }
        }
    }

    private fun readTextFromPathOrUri(context: Context, pathOrUri: String): String? {
        return openStreamFromPathOrUri(context, pathOrUri)?.use { stream ->
            stream.bufferedReader(Charsets.UTF_8).readText()
        }
    }

    private fun extractFileName(pathOrUri: String): String {
        val last = pathOrUri.substringAfterLast('/').substringAfterLast("%2F")
        return last.ifBlank { "lyrics.lrc" }
    }
}
