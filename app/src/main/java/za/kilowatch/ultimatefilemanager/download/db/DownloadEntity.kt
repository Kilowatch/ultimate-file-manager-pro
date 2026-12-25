package za.kilowatch.ultimatefilemanager.download.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Persisted download transfer record (HTTP/HTTPS, Torrent, or Magnet).
 * Sensitive headers/auth are stored only in [encryptedHeadersJson] via VaultCrypto.
 */
@Entity(
    tableName = "downloads",
    indices = [
        Index(value = ["state"]),
        Index(value = ["priority", "queueOrder"])
    ]
)
data class DownloadEntity(
    @PrimaryKey
    val id: String,
    val title: String,
    val type: String, // DIRECT_HTTP, TORRENT, MAGNET
    val url: String,
    val targetFolderPath: String,
    val fileName: String,
    val category: String = "OTHER",
    val state: String = "QUEUED",
    val priority: Int = 1, // 0 = LOW, 1 = NORMAL, 2 = HIGH
    val queueOrder: Long = 0L,
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val supportsRange: Boolean = false,
    val etag: String? = null,
    val lastModified: String? = null,
    val segmentCount: Int = 8,
    val speedLimitBytesPerSec: Long = 0L,
    val encryptedHeadersJson: String? = null,
    val expectedChecksum: String? = null,
    val expectedChecksumAlgo: String? = null,
    val computedChecksum: String? = null,
    val retryCount: Int = 0,
    val errorMessage: String? = null,
    val errorHistoryJson: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val torrentFilePriorities: String? = null
)

/**
 * Persisted byte-range segment state for multi-segment HTTP/HTTPS downloads.
 * Deleted automatically via CASCADE when the parent [DownloadEntity] is removed.
 */
@Entity(
    tableName = "download_segments",
    foreignKeys = [
        ForeignKey(
            entity = DownloadEntity::class,
            parentColumns = ["id"],
            childColumns = ["downloadId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["downloadId"])]
)
data class DownloadSegmentEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val downloadId: String,
    val segmentIndex: Int,
    val startByte: Long,
    val endByte: Long,
    val downloadedBytes: Long = 0L,
    val status: String = "PENDING" // PENDING, ACTIVE, PAUSED, COMPLETED, ERROR
)

/**
 * Persisted Download Manager schedule configuration (singleton row id = 1).
 */
@Entity(tableName = "download_schedules")
data class DownloadScheduleEntity(
    @PrimaryKey
    val id: Int = 1,
    val enabled: Boolean = false,
    val startHour: Int = 2,
    val startMinute: Int = 0,
    val stopEnabled: Boolean = false,
    val stopHour: Int = 6,
    val stopMinute: Int = 0,
    val recurrence: String = "DAILY", // ONCE, DAILY, WEEKLY
    val daysMask: Int = 0x7F // Bitmask Mon(1)..Sun(64)
)
