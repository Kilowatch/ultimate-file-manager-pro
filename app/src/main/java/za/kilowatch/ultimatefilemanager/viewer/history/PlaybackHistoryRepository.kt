package za.kilowatch.ultimatefilemanager.viewer.history

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager
import za.kilowatch.ultimatefilemanager.viewer.engine.ResumeBehavior

/**
 * Pure-Kotlin resume & history rules (plain-JUnit safe, zero android.util.Log).
 */
object PlaybackResumePolicy {
    const val MAX_HISTORY_ENTRIES = 100
    const val MIN_RESUME_POSITION_MS = 5_000L
    const val COMPLETION_THRESHOLD_RATIO = 0.95

    /**
     * Returns true if [path] belongs to Vault-decrypted storage or app-private cache/vault dirs
     * and must NEVER be persisted in unencrypted playback history or captured to public MediaStore.
     */
    fun isPrivateOrVaultPath(path: String, filesDirPath: String, cacheDirPath: String): Boolean {
        val norm = path.replace('\\', '/').trim()
        val filesNorm = filesDirPath.replace('\\', '/').trimEnd('/')
        val cacheNorm = cacheDirPath.replace('\\', '/').trimEnd('/')
        if (norm.startsWith("$filesNorm/vault_mirror/") || norm == "$filesNorm/vault_mirror") return true
        if (norm.startsWith("$filesNorm/vault/") || norm == "$filesNorm/vault") return true
        if (norm.startsWith("$cacheNorm/") || norm == cacheNorm) return true
        return false
    }

    fun buildMediaKey(path: String, shareId: String?, remotePath: String?): String {
        return if (!shareId.isNullOrBlank()) {
            "net::$shareId::${remotePath ?: path}"
        } else {
            "local::$path"
        }
    }

    fun isCompleted(positionMs: Long, durationMs: Long): Boolean {
        if (durationMs <= 0L) return false
        return positionMs.toDouble() / durationMs.toDouble() >= COMPLETION_THRESHOLD_RATIO
    }

    /**
     * Computes the resume position in ms, or 0L if playback should start from the beginning.
     */
    fun computeResumePositionMs(
        savedPositionMs: Long,
        durationMs: Long,
        completed: Boolean,
        behavior: ResumeBehavior
    ): Long {
        if (behavior == ResumeBehavior.NEVER) return 0L
        if (completed) return 0L
        if (savedPositionMs < MIN_RESUME_POSITION_MS) return 0L
        if (durationMs > 0L && isCompleted(savedPositionMs, durationMs)) return 0L
        return savedPositionMs
    }
}

class PlaybackHistoryRepository(context: Context) {

    private val appContext: Context = context.applicationContext

    private val dao: PlaybackHistoryDao
        get() = PlaybackHistoryDatabase.getInstance(appContext).playbackHistoryDao()

    suspend fun getRecentHistory(): List<PlaybackHistoryEntity> = withContext(Dispatchers.IO) {
        dao.getRecent(PlaybackResumePolicy.MAX_HISTORY_ENTRIES)
    }

    suspend fun getEntry(path: String, shareId: String?, remotePath: String?): PlaybackHistoryEntity? =
        withContext(Dispatchers.IO) {
            val key = PlaybackResumePolicy.buildMediaKey(path, shareId, remotePath)
            dao.getByKey(key)
        }

    suspend fun recordProgress(
        title: String,
        path: String,
        shareId: String?,
        remotePath: String?,
        positionMs: Long,
        durationMs: Long
    ) = withContext(Dispatchers.IO) {
        if (!PlayerPreferencesManager.isPlaybackHistoryEnabled(appContext)) return@withContext
        if (durationMs <= 0L && positionMs <= 0L) return@withContext
        if (shareId.isNullOrBlank() && PlaybackResumePolicy.isPrivateOrVaultPath(
                path,
                appContext.filesDir.canonicalPath,
                appContext.cacheDir.canonicalPath
            )
        ) {
            return@withContext
        }
        val completed = PlaybackResumePolicy.isCompleted(positionMs, durationMs)
        val entry = PlaybackHistoryEntity(
            mediaKey = PlaybackResumePolicy.buildMediaKey(path, shareId, remotePath),
            title = title,
            path = path,
            shareId = shareId,
            remotePath = remotePath,
            lastPositionMs = if (completed) 0L else positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            completed = completed,
            lastPlayedAt = System.currentTimeMillis()
        )
        dao.upsertAndPrune(entry, PlaybackResumePolicy.MAX_HISTORY_ENTRIES)
    }

    suspend fun removeEntry(mediaKey: String) = withContext(Dispatchers.IO) {
        dao.deleteByKey(mediaKey)
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        dao.clearAll()
    }
}
