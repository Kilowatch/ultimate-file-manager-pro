package za.kilowatch.ultimatefilemanager.viewer.lyrics

/**
 * Pure-Kotlin data models for Media Player lyrics (plain-JUnit safe).
 */
data class LyricLine(
    val timestampMs: Long,
    val text: String
)

enum class LyricSourceType {
    SIDECAR_LRC,
    SIDECAR_CDG,
    EMBEDDED,
    EXTERNAL_LRC,
    EXTERNAL_CDG
}

data class LyricTrack(
    val id: String,
    val label: String,
    val sourceType: LyricSourceType,
    val isSynced: Boolean,
    val lines: List<LyricLine>,
    val plainText: String,
    val lrcOffsetMs: Long = 0L,
    val pathOrUri: String? = null,
    val isCdg: Boolean = false,
    val cdgData: ByteArray? = null
)
