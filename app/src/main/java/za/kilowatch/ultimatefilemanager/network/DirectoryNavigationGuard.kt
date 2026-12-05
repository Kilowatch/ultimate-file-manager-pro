package za.kilowatch.ultimatefilemanager.network

/**
 * Pure-Kotlin state machine guarding network directory navigation so that:
 * 1. [committedPath] (and therefore header/breadcrumbs) only changes AFTER a directory listing succeeds.
 * 2. Navigating to the same path or tapping a folder twice while a load is in flight is suppressed,
 *    preventing duplicate breadcrumb segments (e.g. "Movies > A > A").
 * 3. Failed or cancelled listings roll back [inFlightPath] while keeping [committedPath] intact.
 *
 * Intentionally free of Android framework / android.util.Log dependencies for plain JUnit 4 tests.
 */
class DirectoryNavigationGuard(initialPath: String = "") {

    @Volatile
    private var _committedPath: String = initialPath

    @Volatile
    private var _inFlightPath: String? = null

    @Volatile
    private var _requestId: Long = 0L

    val committedPath: String get() = _committedPath
    val inFlightPath: String? get() = _inFlightPath
    val isLoading: Boolean get() = _inFlightPath != null

    /**
     * Attempts to begin navigating to [targetPath].
     *
     * @param forceReload When true (e.g. initial load, manual refresh, or post-operation refresh),
     *   allows reloading [committedPath]. Duplicate calls for an already in-flight identical path
     *   are still ignored unless [forceReload] is true.
     * @return Positive request token if navigation should proceed, or `null` if suppressed as duplicate.
     */
    @Synchronized
    fun beginNavigation(targetPath: String, forceReload: Boolean = false): Long? {
        if (!forceReload) {
            if (_inFlightPath != null && _inFlightPath == targetPath) {
                return null
            }
            if (_inFlightPath == null && _committedPath == targetPath) {
                return null
            }
        }
        _inFlightPath = targetPath
        _requestId++
        return _requestId
    }

    /**
     * Commits [targetPath] as [committedPath] only if [token] matches the latest in-flight request.
     * @return true if committed, false if superseded by a newer request.
     */
    @Synchronized
    fun commitSuccess(token: Long, targetPath: String): Boolean {
        if (token != _requestId || _inFlightPath != targetPath) {
            return false
        }
        _committedPath = targetPath
        _inFlightPath = null
        return true
    }

    /**
     * Rolls back an in-flight navigation without modifying [committedPath].
     * @return true if this token was the active in-flight request.
     */
    @Synchronized
    fun rollbackFailure(token: Long): Boolean {
        if (token != _requestId) {
            return false
        }
        _inFlightPath = null
        return true
    }

    /**
     * Hard-sets [committedPath] (e.g. restoring saved instance state or switching shares) and clears in-flight state.
     */
    @Synchronized
    fun reset(path: String) {
        _committedPath = path
        _inFlightPath = null
        _requestId++
    }
}
