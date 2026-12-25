package za.kilowatch.ultimatefilemanager.storage

/**
 * Pure visibility and selection-reconciliation logic for storage location selector dropdowns.
 *
 * Kept free of Android framework and `android.util.Log` dependencies so it can be exercised
 * directly by plain JUnit tests.
 */
object StorageSelectorVisibilityHelper {

    /**
     * Outcome of reconciling a newly enumerated list of storage option IDs against the
     * previously displayed options and currently active selection.
     */
    data class ReconciliationResult(
        val listChanged: Boolean,
        val selectionChanged: Boolean,
        val nextActiveId: String?,
        val shouldShowDropdown: Boolean
    )

    /**
     * Returns `true` only when at least two distinct physical/accessible storage locations exist.
     * Synthetic aggregate entries (such as "All Local Storages") must NOT be counted in
     * [distinctPhysicalCount].
     */
    fun shouldShowDropdown(distinctPhysicalCount: Int): Boolean = distinctPhysicalCount >= 2

    /**
     * Reconciles [newOptionIds] against [previousOptionIds] and [currentActiveId].
     *
     * - Preserves [currentActiveId] when it is non-blank and still present in [newOptionIds].
     * - Otherwise falls back to the first entry in [newOptionIds], or `null` if empty.
     */
    fun reconcileSelection(
        previousOptionIds: List<String>,
        newOptionIds: List<String>,
        currentActiveId: String?,
        distinctPhysicalCount: Int
    ): ReconciliationResult {
        val normalizedCurrent = currentActiveId?.takeIf { it.isNotBlank() }
        val nextActiveId = when {
            normalizedCurrent != null && normalizedCurrent in newOptionIds -> normalizedCurrent
            else -> newOptionIds.firstOrNull()
        }
        return ReconciliationResult(
            listChanged = previousOptionIds != newOptionIds,
            selectionChanged = nextActiveId != normalizedCurrent,
            nextActiveId = nextActiveId,
            shouldShowDropdown = shouldShowDropdown(distinctPhysicalCount)
        )
    }
}
