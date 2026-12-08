package za.kilowatch.ultimatefilemanager.viewer.history

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface PlaybackHistoryDao {

    @Query("SELECT * FROM playback_history ORDER BY lastPlayedAt DESC LIMIT :limit")
    fun getRecent(limit: Int): List<PlaybackHistoryEntity>

    @Query("SELECT * FROM playback_history WHERE mediaKey = :mediaKey LIMIT 1")
    fun getByKey(mediaKey: String): PlaybackHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entry: PlaybackHistoryEntity)

    @Query("DELETE FROM playback_history WHERE mediaKey = :mediaKey")
    fun deleteByKey(mediaKey: String)

    @Query("DELETE FROM playback_history")
    fun clearAll()

    @Query(
        """
        DELETE FROM playback_history WHERE mediaKey NOT IN (
            SELECT mediaKey FROM playback_history ORDER BY lastPlayedAt DESC LIMIT :maxEntries
        )
        """
    )
    fun pruneToLimit(maxEntries: Int)

    @Transaction
    fun upsertAndPrune(entry: PlaybackHistoryEntity, maxEntries: Int) {
        upsert(entry)
        pruneToLimit(maxEntries)
    }
}
