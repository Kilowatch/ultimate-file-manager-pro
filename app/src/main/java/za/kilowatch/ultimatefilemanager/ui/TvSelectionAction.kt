package za.kilowatch.ultimatefilemanager.ui

import za.kilowatch.ultimatefilemanager.storage.FileToolsBottomSheet

/**
 * Logical grouping categories for secondary TV selection actions in the slide-over More drawer.
 * Kept free of Android framework/Log references so partitioning logic is plain-JUnit testable.
 */
enum class TvActionCategory {
    SELECTION_AND_FILE,
    PRIVACY_AND_VAULT,
    ARCHIVE_AND_MEDIA,
    TOOLS_AND_UTILITIES
}

data class TvSelectionAction(
    val id: String,
    val label: String,
    val defaultIconRes: Int,
    val customIconId: String,
    val category: TvActionCategory,
    val isDanger: Boolean = false,
    val action: () -> Unit
)

data class TvDrawerSection(
    val category: TvActionCategory,
    val actions: List<TvSelectionAction>
)

data class TvPartitionedActions(
    val primaryBarActions: Map<String, TvSelectionAction>,
    val drawerSections: List<TvDrawerSection>
) {
    val hasDrawerActions: Boolean
        get() = drawerSections.any { it.actions.isNotEmpty() }
}

/**
 * Partitions the browser's Mobile-parity [FileToolsBottomSheet.ActionItem] list into:
 * 1. Primary labeled pills on the 72dp TV contextual top bar (`copy`, `move`, single-item `rename`, `delete`).
 * 2. Categorized sections for the right-side frosted-glass slide-over "More" drawer.
 *
 * Enforces confirmed TV product rules:
 * - No Batch Rename on TV: `rename` is strictly excluded when [selectedCount] != 1.
 * - Twin Window condensation: `select_all`, `rename` (single item), and `compare_twin` move into
 *   the "More" drawer so the half-width bar stays clean (`Close · Count · Copy · Move · Delete · More`).
 * - Empty categories are omitted; if no secondary actions remain, [TvPartitionedActions.hasDrawerActions] is false.
 */
object TvSelectionActionPartitioner {

    const val ID_COPY = "copy"
    const val ID_MOVE = "move"
    const val ID_RENAME = "rename"
    const val ID_DELETE = "delete"
    const val ID_SELECT_ALL = "select_all"

    private val PRIVACY_AND_VAULT_IDS = setOf(
        "copy_encrypt",
        "move_encrypt",
        "encrypt",
        "decrypt",
        "hide",
        "unhide",
        "protect",
        "unprotect"
    )

    private val ARCHIVE_AND_MEDIA_IDS = setOf(
        "compress",
        "add_to_existing_archive",
        "paste_into_archive",
        "extract_here",
        "extract",
        "image_compress",
        "create_gif",
        "extract_subtitles",
        "extract_audio",
        "convert_to_mp4",
        "retrigger_thumbnails",
        "exif_tools",
        "music_tagger"
    )

    private val TOOLS_AND_UTILITIES_IDS = setOf(
        "checksum",
        "compare_files",
        "verify_checksum_manifest",
        "duplicate_finder",
        "large_files_finder",
        "empty_folder_cleaner",
        "delete_rules",
        "folder_delete_rules",
        "properties",
        "upload_other_storage",
        "sync",
        "download",
        "download_to_local"
    )

    fun categoryForActionId(id: String): TvActionCategory = when (id) {
        in PRIVACY_AND_VAULT_IDS -> TvActionCategory.PRIVACY_AND_VAULT
        in ARCHIVE_AND_MEDIA_IDS -> TvActionCategory.ARCHIVE_AND_MEDIA
        in TOOLS_AND_UTILITIES_IDS -> TvActionCategory.TOOLS_AND_UTILITIES
        else -> TvActionCategory.SELECTION_AND_FILE
    }

    fun partition(
        items: List<FileToolsBottomSheet.ActionItem>,
        selectedCount: Int,
        isTwinWindow: Boolean,
        selectAllAction: TvSelectionAction? = null
    ): TvPartitionedActions {
        if (selectedCount <= 0) {
            return TvPartitionedActions(
                primaryBarActions = emptyMap(),
                drawerSections = emptyList()
            )
        }

        val primaryMap = LinkedHashMap<String, TvSelectionAction>()
        val drawerBuckets = LinkedHashMap<TvActionCategory, MutableList<TvSelectionAction>>().apply {
            TvActionCategory.entries.forEach { put(it, mutableListOf()) }
        }

        // In Twin Window, Select All moves into the top of the Selection & File drawer section.
        if (isTwinWindow && selectAllAction != null) {
            drawerBuckets[TvActionCategory.SELECTION_AND_FILE]?.add(selectAllAction)
        }

        for (item in items) {
            // Confirmed TV rule (Q1): Batch Rename is excluded on TV; rename is strictly single-item only.
            if (item.id == ID_RENAME && selectedCount != 1) {
                continue
            }

            val tvAction = TvSelectionAction(
                id = item.id,
                label = item.label,
                defaultIconRes = item.defaultIconRes,
                customIconId = item.customIconId,
                category = categoryForActionId(item.id),
                isDanger = item.id == ID_DELETE,
                action = item.action
            )

            val goesToPrimaryBar = when (item.id) {
                ID_COPY, ID_MOVE, ID_DELETE -> true
                ID_RENAME -> !isTwinWindow && selectedCount == 1
                else -> false
            }

            if (goesToPrimaryBar) {
                primaryMap[item.id] = tvAction
            } else {
                drawerBuckets[tvAction.category]?.add(tvAction)
            }
        }

        val sections = TvActionCategory.entries.mapNotNull { category ->
            val actions = drawerBuckets[category].orEmpty()
            if (actions.isEmpty()) null else TvDrawerSection(category, actions)
        }

        return TvPartitionedActions(
            primaryBarActions = primaryMap,
            drawerSections = sections
        )
    }
}
