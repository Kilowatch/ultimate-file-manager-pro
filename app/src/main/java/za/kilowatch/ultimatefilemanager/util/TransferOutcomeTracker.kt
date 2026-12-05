package za.kilowatch.ultimatefilemanager.util

import java.util.Collections

/**
 * Pure-Kotlin per-item outcome tracker and error classifier for file operations
 * (Copy, Move, Delete, Rename, Create Folder).
 *
 * Intentionally free of Android framework / android.util.Log dependencies so it can
 * be exercised directly under plain JUnit 4 tests.
 */
enum class ItemStatus {
    SUCCEEDED,
    FAILED,
    SKIPPED,
    CANCELLED
}

enum class TransferErrorCategory {
    READ_ONLY_SETTING,
    READ_ONLY_SERVER,
    PERMISSION_DENIED,
    SIZE_MISMATCH,
    NOT_FOUND,
    STALE_HANDLE,
    NETWORK_IO,
    UNKNOWN
}

data class FailedItem(
    val name: String,
    val category: TransferErrorCategory,
    val rawDetail: String? = null
)

class TransferOutcomeTracker {
    @Volatile
    private var _succeededCount: Int = 0
    @Volatile
    private var _skippedCount: Int = 0
    @Volatile
    private var _cancelledCount: Int = 0
    private val _failedItems: MutableList<FailedItem> = Collections.synchronizedList(mutableListOf())

    val succeededCount: Int get() = _succeededCount
    val skippedCount: Int get() = _skippedCount
    val cancelledCount: Int get() = _cancelledCount
    val failedItems: List<FailedItem> get() = synchronized(_failedItems) { _failedItems.toList() }
    val failedCount: Int get() = _failedItems.size

    val isAllSucceeded: Boolean get() = failedCount == 0 && cancelledCount == 0 && succeededCount > 0
    val isPartialFailure: Boolean get() = failedCount > 0 && succeededCount > 0
    val isAllFailed: Boolean get() = failedCount > 0 && succeededCount == 0
    val isAllSkipped: Boolean get() = failedCount == 0 && succeededCount == 0 && skippedCount > 0

    fun recordSuccess() {
        synchronized(this) { _succeededCount++ }
    }

    fun recordSkipped() {
        synchronized(this) { _skippedCount++ }
    }

    fun recordCancelled() {
        synchronized(this) { _cancelledCount++ }
    }

    fun recordFailure(name: String, throwable: Throwable?) {
        val category = TransferErrorClassifier.classify(throwable)
        val detail = throwable?.message?.takeIf { it.isNotBlank() }
        _failedItems.add(FailedItem(name = name, category = category, rawDetail = detail))
    }

    fun recordFailure(name: String, category: TransferErrorCategory, rawDetail: String? = null) {
        _failedItems.add(FailedItem(name = name, category = category, rawDetail = rawDetail))
    }

    /** Returns up to [maxItems] failed items plus the remaining overflow count. */
    fun failurePreview(maxItems: Int = MAX_PREVIEW_ITEMS): Pair<List<FailedItem>, Int> {
        val snapshot = failedItems
        if (snapshot.size <= maxItems) return snapshot to 0
        return snapshot.take(maxItems) to (snapshot.size - maxItems)
    }

    companion object {
        const val MAX_PREVIEW_ITEMS = 15
    }
}

object TransferErrorClassifier {

    fun classify(throwable: Throwable?): TransferErrorCategory {
        if (throwable == null) return TransferErrorCategory.UNKNOWN
        val combined = buildString {
            var cur: Throwable? = throwable
            var depth = 0
            while (cur != null && depth < 5) {
                append(cur::class.java.simpleName)
                append(' ')
                if (!cur.message.isNullOrBlank()) {
                    append(cur.message)
                    append(' ')
                }
                cur = cur.cause
                depth++
            }
        }.lowercase()

        return classifyMessage(combined)
    }

    fun classifyMessage(raw: String?): TransferErrorCategory {
        if (raw.isNullOrBlank()) return TransferErrorCategory.UNKNOWN
        val msg = raw.lowercase()
        return when {
            msg.contains("configured as read-only") || msg.contains("read_only_setting") ->
                TransferErrorCategory.READ_ONLY_SETTING
            msg.contains("post-write verification") || msg.contains("size mismatch") ||
                msg.contains("verification failed") ->
                TransferErrorCategory.SIZE_MISMATCH
            msg.contains("status_media_write_protected") || msg.contains("nfs3err_rofs") ||
                msg.contains("erofs") || msg.contains("read-only file system") ||
                msg.contains("read only file system") || msg.contains("read-only") ||
                msg.contains("readonly") || msg.contains("write protected") ->
                TransferErrorCategory.READ_ONLY_SERVER
            msg.contains("status_access_denied") || msg.contains("nfs3err_acces") ||
                msg.contains("eacces") || msg.contains("eperm") ||
                msg.contains("access denied") || msg.contains("access is denied") ||
                msg.contains("permission denied") || msg.contains("operation not permitted") ||
                msg.contains("http 403") || msg.contains("status 403") ||
                msg.contains("code 403") || msg.contains("403 forbidden") ||
                msg.contains("forbidden") || msg.contains("not writable") ->
                TransferErrorCategory.PERMISSION_DENIED
            msg.contains("nfs3err_stale") || msg.contains("estale") || msg.contains("stale") ->
                TransferErrorCategory.STALE_HANDLE
            msg.contains("nfs3err_noent") || msg.contains("enoent") ||
                msg.contains("status_object_name_not_found") || msg.contains("no such file") ||
                msg.contains("not found") ->
                TransferErrorCategory.NOT_FOUND
            msg.contains("timeout") || msg.contains("timed out") || msg.contains("connection") ||
                msg.contains("socket") || msg.contains("broken pipe") || msg.contains("eof") ||
                msg.contains("ioexception") ->
                TransferErrorCategory.NETWORK_IO
            else -> TransferErrorCategory.UNKNOWN
        }
    }

    fun isReadOnlyOrAccessDenied(category: TransferErrorCategory): Boolean {
        return category == TransferErrorCategory.READ_ONLY_SETTING ||
            category == TransferErrorCategory.READ_ONLY_SERVER ||
            category == TransferErrorCategory.PERMISSION_DENIED
    }
}
