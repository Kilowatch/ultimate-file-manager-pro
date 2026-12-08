package za.kilowatch.ultimatefilemanager.viewer.history

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "playback_history")
data class PlaybackHistoryEntity(
    @PrimaryKey val mediaKey: String,
    val title: String,
    val path: String,
    val shareId: String? = null,
    val remotePath: String? = null,
    val lastPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val completed: Boolean = false,
    val lastPlayedAt: Long = System.currentTimeMillis()
)
