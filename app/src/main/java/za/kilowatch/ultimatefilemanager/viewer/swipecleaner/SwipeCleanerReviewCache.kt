package za.kilowatch.ultimatefilemanager.viewer.swipecleaner

import za.kilowatch.ultimatefilemanager.network.NetworkShare
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory session cache for passing queued Swipe Cleaner items and optional NetworkShare
 * context to [SwipeCleanerReviewActivity] and returning results without Binder size limits.
 */
object SwipeCleanerReviewCache {

    data class ReviewSession(
        val items: List<SwipeCleanerItem>,
        val networkShare: NetworkShare? = null
    )

    data class ReviewResult(
        val remainingQueuedIds: Set<String>,
        val deletedIds: Set<String>
    )

    private val sessions = ConcurrentHashMap<String, ReviewSession>()
    private val results = ConcurrentHashMap<String, ReviewResult>()

    fun putSession(items: List<SwipeCleanerItem>, networkShare: NetworkShare? = null): String {
        val token = UUID.randomUUID().toString()
        sessions[token] = ReviewSession(items.toList(), networkShare)
        return token
    }

    fun getSession(token: String): ReviewSession? = sessions[token]

    fun putResult(token: String, remainingQueuedIds: Set<String>, deletedIds: Set<String>) {
        results[token] = ReviewResult(remainingQueuedIds.toSet(), deletedIds.toSet())
    }

    fun consumeResult(token: String): ReviewResult? {
        sessions.remove(token)
        return results.remove(token)
    }

    fun clearSession(token: String) {
        sessions.remove(token)
        results.remove(token)
    }
}
