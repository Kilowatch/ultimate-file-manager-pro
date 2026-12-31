package za.kilowatch.ultimatefilemanager.viewer.history

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [PlaybackHistoryEntity::class],
    version = 1,
    exportSchema = false
)
abstract class PlaybackHistoryDatabase : RoomDatabase() {

    abstract fun playbackHistoryDao(): PlaybackHistoryDao

    companion object {
        private const val DB_NAME = "ufm_playback_history.db"

        @Volatile
        private var instance: PlaybackHistoryDatabase? = null

        fun getInstance(context: Context): PlaybackHistoryDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PlaybackHistoryDatabase::class.java,
                    DB_NAME
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
