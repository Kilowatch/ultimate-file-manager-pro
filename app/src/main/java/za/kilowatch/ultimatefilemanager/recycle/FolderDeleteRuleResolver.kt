package za.kilowatch.ultimatefilemanager.recycle

/**
 * Deletion behavior for a folder.
 */
enum class FolderDeleteBehavior {
    INHERIT,
    RECYCLE_BIN,
    PERMANENT_DELETE;

    companion object {
        fun fromWireName(raw: String?): FolderDeleteBehavior {
            return when (raw?.trim()?.uppercase()) {
                "RECYCLE_BIN" -> RECYCLE_BIN
                "PERMANENT_DELETE" -> PERMANENT_DELETE
                else -> INHERIT
            }
        }
    }
}

/**
 * Origin of a resolved effective deletion rule.
 */
enum class DeleteRuleSource {
    EXPLICIT,
    INHERITED_FOLDER,
    GLOBAL_DEFAULT
}

/**
 * Stored per-folder deletion override.
 */
data class FolderDeleteRule(
    val scopeKey: String,
    val folderPath: String,
    val displayName: String,
    val storageLabel: String,
    val behavior: FolderDeleteBehavior,
    val updatedAt: Long = 0L
)

/**
 * Effective deletion rule resolved for a target folder path.
 */
data class ResolvedDeleteRule(
    val effectiveBehavior: FolderDeleteBehavior,
    val source: DeleteRuleSource,
    val matchedRule: FolderDeleteRule? = null
) {
    val shouldMoveToRecycleBin: Boolean
        get() = effectiveBehavior == FolderDeleteBehavior.RECYCLE_BIN
}

/**
 * Classification of a batch of items to be deleted.
 */
data class DeleteBatchClassification<T>(
    val recycleBinItems: List<T>,
    val permanentDeleteItems: List<T>
) {
    val isAllRecycleBin: Boolean
        get() = recycleBinItems.isNotEmpty() && permanentDeleteItems.isEmpty()

    val isAllPermanentDelete: Boolean
        get() = permanentDeleteItems.isNotEmpty() && recycleBinItems.isEmpty()

    val isMixed: Boolean
        get() = recycleBinItems.isNotEmpty() && permanentDeleteItems.isNotEmpty()
}

/**
 * Pure Kotlin rule resolution, path normalization, migration, and pruning logic.
 * Intentionally free of Android framework imports so it runs in plain JUnit tests.
 */
object FolderDeleteRuleResolver {

    const val SCOPE_LOCAL = "local"

    const val TRASH_FOLDER_NAME = ".UFM_Recyclebin"

    fun networkScopeKey(shareId: String): String = "net:$shareId"

    /**
     * Normalizes a folder or file path:
     * - Converts backslashes to forward slashes
     * - Collapses repeated slashes
     * - Ensures leading "/"
     * - Strips trailing "/" unless the path is root "/"
     */
    fun normalizePath(rawPath: String): String {
        val replaced = rawPath.trim().replace('\\', '/')
        if (replaced.isEmpty() || replaced == "/") return "/"
        val collapsed = buildString(replaced.length + 1) {
            var prevSlash = false
            for (ch in replaced) {
                if (ch == '/') {
                    if (!prevSlash) {
                        append('/')
                        prevSlash = true
                    }
                } else {
                    append(ch)
                    prevSlash = false
                }
            }
        }
        val withLeading = if (collapsed.startsWith("/")) collapsed else "/$collapsed"
        val trimmed = withLeading.trimEnd('/')
        return if (trimmed.isEmpty()) "/" else trimmed
    }

    /**
     * Returns the normalized parent folder path of [rawPath].
     */
    fun parentPathOf(rawPath: String): String {
        val norm = normalizePath(rawPath)
        if (norm == "/") return "/"
        val lastSlash = norm.lastIndexOf('/')
        return if (lastSlash <= 0) "/" else norm.substring(0, lastSlash)
    }

    /**
     * Returns true when [rawPath] refers to a file or folder strictly inside a
     * [trashFolderName] directory (either directly or within a nested subdirectory).
     * Exact segment matching (case-insensitive) avoids false positives on names like
     * `My.UFM_Recyclebin_Backup` and excludes the trash root folder itself.
     */
    fun isInsideTrashFolder(
        rawPath: String,
        trashFolderName: String = TRASH_FOLDER_NAME
    ): Boolean {
        val segments = normalizePath(rawPath).split('/').filter { it.isNotEmpty() }
        if (segments.size < 2) return false
        for (i in 0 until segments.lastIndex) {
            if (segments[i].equals(trashFolderName, ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    /**
     * Returns true when [rawPath] IS a [trashFolderName] directory or is located
     * inside one. Used when evaluating "delete contents only" on a folder.
     */
    fun isTrashFolderOrInside(
        rawPath: String,
        trashFolderName: String = TRASH_FOLDER_NAME
    ): Boolean {
        val segments = normalizePath(rawPath).split('/').filter { it.isNotEmpty() }
        return segments.any { it.equals(trashFolderName, ignoreCase = true) }
    }

    /**
     * Escapes SQLite `LIKE` wildcards (`\`, `%`, `_`) so paths containing those
     * characters match literally when paired with `ESCAPE '\'`.
     */
    fun escapeSqlLikePattern(value: String): String =
        value.replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")

    /**
     * Returns true if [path] is equal to [ancestorPath] or is a descendant inside [ancestorPath],
     * strictly respecting path segment boundaries (so "/Download" never matches "/Downloads").
     */
    fun isSameOrDescendant(path: String, ancestorPath: String): Boolean {
        val normPath = normalizePath(path)
        val normAncestor = normalizePath(ancestorPath)
        if (normAncestor == "/") return normPath.startsWith("/")
        return normPath == normAncestor || normPath.startsWith("$normAncestor/")
    }

    /**
     * Resolves the effective deletion behavior for items deleted inside [folderPath] within [scopeKey].
     * Closest ancestor with an explicit rule wins; otherwise falls back to [globalRecycleBinEnabled].
     */
    fun resolveEffectiveBehavior(
        scopeKey: String,
        folderPath: String,
        rules: List<FolderDeleteRule>,
        globalRecycleBinEnabled: Boolean
    ): ResolvedDeleteRule {
        val normTarget = normalizePath(folderPath)
        var bestRule: FolderDeleteRule? = null
        var bestLen = -1

        for (rule in rules) {
            if (rule.scopeKey != scopeKey) continue
            if (rule.behavior == FolderDeleteBehavior.INHERIT) continue
            val normRulePath = normalizePath(rule.folderPath)
            if (isSameOrDescendant(normTarget, normRulePath)) {
                if (normRulePath.length > bestLen) {
                    bestLen = normRulePath.length
                    bestRule = rule
                }
            }
        }

        if (bestRule != null) {
            val isExact = normalizePath(bestRule.folderPath) == normTarget
            return ResolvedDeleteRule(
                effectiveBehavior = bestRule.behavior,
                source = if (isExact) DeleteRuleSource.EXPLICIT else DeleteRuleSource.INHERITED_FOLDER,
                matchedRule = bestRule
            )
        }

        val fallback = if (globalRecycleBinEnabled) {
            FolderDeleteBehavior.RECYCLE_BIN
        } else {
            FolderDeleteBehavior.PERMANENT_DELETE
        }
        return ResolvedDeleteRule(
            effectiveBehavior = fallback,
            source = DeleteRuleSource.GLOBAL_DEFAULT,
            matchedRule = null
        )
    }

    /**
     * Resolves what [folderPath] would inherit if its own explicit rule were removed.
     */
    fun resolveInheritedBehavior(
        scopeKey: String,
        folderPath: String,
        rules: List<FolderDeleteRule>,
        globalRecycleBinEnabled: Boolean
    ): ResolvedDeleteRule {
        val normTarget = normalizePath(folderPath)
        val filtered = rules.filterNot {
            it.scopeKey == scopeKey && normalizePath(it.folderPath) == normTarget
        }
        return resolveEffectiveBehavior(scopeKey, normTarget, filtered, globalRecycleBinEnabled)
    }

    /**
     * Splits a batch of items into Recycle Bin items vs. Permanent Delete items.
     */
    fun <T> classifyBatch(
        items: List<T>,
        scopeKeyProvider: (T) -> String,
        targetFolderPathProvider: (T) -> String,
        rules: List<FolderDeleteRule>,
        globalRecycleBinEnabled: Boolean
    ): DeleteBatchClassification<T> {
        val trash = mutableListOf<T>()
        val permanent = mutableListOf<T>()
        for (item in items) {
            val resolved = resolveEffectiveBehavior(
                scopeKey = scopeKeyProvider(item),
                folderPath = targetFolderPathProvider(item),
                rules = rules,
                globalRecycleBinEnabled = globalRecycleBinEnabled
            )
            if (resolved.shouldMoveToRecycleBin) {
                trash.add(item)
            } else {
                permanent.add(item)
            }
        }
        return DeleteBatchClassification(trash, permanent)
    }

    /**
     * Removes any rules matching [deletedFolderPath] or any of its descendants in [scopeKey].
     */
    fun removeRulesForDeletedFolder(
        rules: List<FolderDeleteRule>,
        scopeKey: String,
        deletedFolderPath: String
    ): List<FolderDeleteRule> {
        val normDeleted = normalizePath(deletedFolderPath)
        return rules.filterNot { rule ->
            rule.scopeKey == scopeKey && isSameOrDescendant(rule.folderPath, normDeleted)
        }
    }

    /**
     * Migrates any rules matching [oldFolderPath] or any of its descendants in [scopeKey]
     * to reflect a rename or move to [newFolderPath].
     */
    fun migrateRulesForRenameOrMove(
        rules: List<FolderDeleteRule>,
        scopeKey: String,
        oldFolderPath: String,
        newFolderPath: String,
        newDisplayName: String? = null
    ): List<FolderDeleteRule> {
        val normOld = normalizePath(oldFolderPath)
        val normNew = normalizePath(newFolderPath)
        if (normOld == normNew) return rules

        return rules.map { rule ->
            if (rule.scopeKey != scopeKey) {
                rule
            } else {
                val normRule = normalizePath(rule.folderPath)
                when {
                    normRule == normOld -> {
                        val updatedName = newDisplayName?.takeIf { it.isNotBlank() }
                            ?: normNew.substringAfterLast('/').ifEmpty { normNew }
                        rule.copy(folderPath = normNew, displayName = updatedName)
                    }
                    isSameOrDescendant(normRule, normOld) -> {
                        val suffix = if (normOld == "/") normRule else normRule.removePrefix(normOld)
                        val rewritten = normalizePath(
                            if (normNew == "/") suffix else "$normNew$suffix"
                        )
                        rule.copy(folderPath = rewritten)
                    }
                    else -> rule
                }
            }
        }
    }
}
