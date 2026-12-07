package za.kilowatch.ultimatefilemanager.download.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update

@Dao
interface DownloadDao {

    @Query("SELECT * FROM downloads ORDER BY priority DESC, queueOrder ASC, createdAt ASC")
    fun getAllDownloadsSync(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
    fun getDownloadByIdSync(id: String): DownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertDownloadSync(entity: DownloadEntity)

    @Update
    fun updateDownloadSync(entity: DownloadEntity)

    @Query("DELETE FROM downloads WHERE id = :id")
    fun deleteDownloadByIdSync(id: String)

    @Query("SELECT COALESCE(MAX(queueOrder), 0) FROM downloads")
    fun getMaxQueueOrderSync(): Long

    @Query("UPDATE downloads SET priority = :priority, updatedAt = :updatedAt WHERE id = :id")
    fun updatePrioritySync(id: String, priority: Int, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET queueOrder = :queueOrder, updatedAt = :updatedAt WHERE id = :id")
    fun updateQueueOrderSync(id: String, queueOrder: Long, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET state = :state, errorMessage = :errorMessage, updatedAt = :updatedAt WHERE id = :id")
    fun updateStateSync(id: String, state: String, errorMessage: String?, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET speedLimitBytesPerSec = :speedLimitBps, updatedAt = :updatedAt WHERE id = :id")
    fun updateSpeedLimitSync(id: String, speedLimitBps: Long, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET computedChecksum = :checksum, updatedAt = :updatedAt WHERE id = :id")
    fun updateComputedChecksumSync(id: String, checksum: String?, updatedAt: Long = System.currentTimeMillis())

    // ── Segments ────────────────────────────────────────────────────────────

    @Query("SELECT * FROM download_segments WHERE downloadId = :downloadId ORDER BY segmentIndex ASC")
    fun getSegmentsForDownloadSync(downloadId: String): List<DownloadSegmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertSegmentsSync(segments: List<DownloadSegmentEntity>)

    @Query("DELETE FROM download_segments WHERE downloadId = :downloadId")
    fun deleteSegmentsForDownloadSync(downloadId: String)

    @Transaction
    fun replaceSegmentsSync(downloadId: String, segments: List<DownloadSegmentEntity>) {
        deleteSegmentsForDownloadSync(downloadId)
        if (segments.isNotEmpty()) {
            insertSegmentsSync(segments)
        }
    }

    // ── Schedule ────────────────────────────────────────────────────────────

    @Query("SELECT * FROM download_schedules WHERE id = 1 LIMIT 1")
    fun getScheduleSync(): DownloadScheduleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertScheduleSync(schedule: DownloadScheduleEntity)
}
