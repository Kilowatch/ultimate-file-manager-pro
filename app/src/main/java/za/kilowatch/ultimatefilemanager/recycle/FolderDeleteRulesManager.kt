package za.kilowatch.ultimatefilemanager.recycle

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persists and resolves per-folder deletion rules inside `recycle_bin_prefs`
 * (automatically included in SettingsBackupManager export/import).
 */
object FolderDeleteRulesManager {

    private const val PREFS_NAME = "recycle_bin_prefs"
    private const val KEY_RULES_JSON = "folder_delete_rules_json"

    private val lock = Any()
    private var cachedRawJson: String? = null
    private var cachedRules: List<FolderDeleteRule>? = null

    fun getAllRules(context: Context): List<FolderDeleteRule> {
        synchronized(lock) {
            return readRulesLocked(context)
        }
    }

    fun getRuleCount(context: Context): Int = getAllRules(context).size

    fun hasAnyTrashRule(context: Context): Boolean {
        return getAllRules(context).any { it.behavior == FolderDeleteBehavior.RECYCLE_BIN }
    }

    fun getExplicitRule(context: Context, scopeKey: String, folderPath: String): FolderDeleteBehavior {
        val norm = FolderDeleteRuleResolver.normalizePath(folderPath)
        return getAllRules(context)
            .firstOrNull { it.scopeKey == scopeKey && FolderDeleteRuleResolver.normalizePath(it.folderPath) == norm }
            ?.behavior
            ?: FolderDeleteBehavior.INHERIT
    }

    fun setRule(
        context: Context,
        scopeKey: String,
        folderPath: String,
        displayName: String,
        storageLabel: String,
        behavior: FolderDeleteBehavior
    ) {
        val norm = FolderDeleteRuleResolver.normalizePath(folderPath)
        synchronized(lock) {
            val current = readRulesLocked(context).toMutableList()
            current.removeAll {
                it.scopeKey == scopeKey && FolderDeleteRuleResolver.normalizePath(it.folderPath) == norm
            }
            if (behavior != FolderDeleteBehavior.INHERIT) {
                val safeName = displayName.ifBlank { norm.substringAfterLast('/').ifEmpty { norm } }
                current.add(
                    FolderDeleteRule(
                        scopeKey = scopeKey,
                        folderPath = norm,
                        displayName = safeName,
                        storageLabel = storageLabel,
                        behavior = behavior,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
            writeRulesLocked(context, current)
        }
    }

    fun removeRule(context: Context, scopeKey: String, folderPath: String) {
        val norm = FolderDeleteRuleResolver.normalizePath(folderPath)
        synchronized(lock) {
            val updated = readRulesLocked(context).filterNot {
                it.scopeKey == scopeKey && FolderDeleteRuleResolver.normalizePath(it.folderPath) == norm
            }
            writeRulesLocked(context, updated)
        }
    }

    fun clearAllRules(context: Context) {
        synchronized(lock) {
            writeRulesLocked(context, emptyList())
        }
    }

    /**
     * Resolves the effective deletion rule for a local file or folder being deleted.
     * Uses the item's containing (parent) folder path.
     */
    fun resolveForLocalItem(context: Context, item: File): ResolvedDeleteRule {
        val parentPath = item.parentFile?.absolutePath ?: FolderDeleteRuleResolver.parentPathOf(item.absolutePath)
        return resolveForLocalFolder(context, parentPath)
    }

    /**
     * Resolves the effective deletion rule for items deleted *inside* [folderPath].
     */
    fun resolveForLocalFolder(context: Context, folderPath: String): ResolvedDeleteRule {
        return FolderDeleteRuleResolver.resolveEffectiveBehavior(
            scopeKey = FolderDeleteRuleResolver.SCOPE_LOCAL,
            folderPath = folderPath,
            rules = getAllRules(context),
            globalRecycleBinEnabled = RecycleBinSettingsManager.isEnabled(context)
        )
    }

    /**
     * Resolves the effective deletion rule for a network/cloud item being deleted.
     * Uses the item's containing (parent) folder path within the share.
     */
    fun resolveForNetworkItem(context: Context, shareId: String, itemPath: String): ResolvedDeleteRule {
        val parentPath = FolderDeleteRuleResolver.parentPathOf(itemPath)
        return resolveForNetworkFolder(context, shareId, parentPath)
    }

    /**
     * Resolves the effective deletion rule for items deleted *inside* a network/cloud [folderPath].
     */
    fun resolveForNetworkFolder(context: Context, shareId: String, folderPath: String): ResolvedDeleteRule {
        return FolderDeleteRuleResolver.resolveEffectiveBehavior(
            scopeKey = FolderDeleteRuleResolver.networkScopeKey(shareId),
            folderPath = folderPath,
            rules = getAllRules(context),
            globalRecycleBinEnabled = RecycleBinSettingsManager.isEnabled(context)
        )
    }

    fun resolveInheritedForFolder(context: Context, scopeKey: String, folderPath: String): ResolvedDeleteRule {
        return FolderDeleteRuleResolver.resolveInheritedBehavior(
            scopeKey = scopeKey,
            folderPath = folderPath,
            rules = getAllRules(context),
            globalRecycleBinEnabled = RecycleBinSettingsManager.isEnabled(context)
        )
    }

    private fun <T> classifyWithBypass(
        context: Context,
        items: List<T>,
        scopeKey: String,
        targetFolderPathProvider: (T) -> String,
        shouldBypassToPermanent: (T) -> Boolean
    ): DeleteBatchClassification<T> {
        val (bypassItems, normalItems) = items.partition(shouldBypassToPermanent)
        val base = FolderDeleteRuleResolver.classifyBatch(
            items = normalItems,
            scopeKeyProvider = { scopeKey },
            targetFolderPathProvider = targetFolderPathProvider,
            rules = getAllRules(context),
            globalRecycleBinEnabled = RecycleBinSettingsManager.isEnabled(context)
        )
        return if (bypassItems.isEmpty()) base else DeleteBatchClassification(
            recycleBinItems = base.recycleBinItems,
            permanentDeleteItems = base.permanentDeleteItems + bypassItems
        )
    }

    fun <T> classifyLocalItems(
        context: Context,
        items: List<T>,
        pathProvider: (T) -> String
    ): DeleteBatchClassification<T> = classifyWithBypass(
        context = context,
        items = items,
        scopeKey = FolderDeleteRuleResolver.SCOPE_LOCAL,
        targetFolderPathProvider = { FolderDeleteRuleResolver.parentPathOf(pathProvider(it)) },
        shouldBypassToPermanent = {
            val path = pathProvider(it)
            za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(path) ||
                FolderDeleteRuleResolver.isInsideTrashFolder(path)
        }
    )

    fun <T> classifyLocalFoldersContents(
        context: Context,
        folders: List<T>,
        folderPathProvider: (T) -> String
    ): DeleteBatchClassification<T> = classifyWithBypass(
        context = context,
        items = folders,
        scopeKey = FolderDeleteRuleResolver.SCOPE_LOCAL,
        targetFolderPathProvider = folderPathProvider,
        shouldBypassToPermanent = {
            val path = folderPathProvider(it)
            za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(path) ||
                FolderDeleteRuleResolver.isTrashFolderOrInside(path)
        }
    )

    fun <T> classifyNetworkItems(
        context: Context,
        shareId: String,
        items: List<T>,
        pathProvider: (T) -> String
    ): DeleteBatchClassification<T> = classifyWithBypass(
        context = context,
        items = items,
        scopeKey = FolderDeleteRuleResolver.networkScopeKey(shareId),
        targetFolderPathProvider = { FolderDeleteRuleResolver.parentPathOf(pathProvider(it)) },
        shouldBypassToPermanent = { FolderDeleteRuleResolver.isInsideTrashFolder(pathProvider(it)) }
    )

    fun <T> classifyNetworkFoldersContents(
        context: Context,
        shareId: String,
        folders: List<T>,
        folderPathProvider: (T) -> String
    ): DeleteBatchClassification<T> = classifyWithBypass(
        context = context,
        items = folders,
        scopeKey = FolderDeleteRuleResolver.networkScopeKey(shareId),
        targetFolderPathProvider = folderPathProvider,
        shouldBypassToPermanent = { FolderDeleteRuleResolver.isTrashFolderOrInside(folderPathProvider(it)) }
    )

    /**
     * Removes any rules attached to [folderPath] and its descendants when the folder is deleted in-app.
     */
    fun onFolderDeleted(context: Context, scopeKey: String, folderPath: String) {
        synchronized(lock) {
            val current = readRulesLocked(context)
            val updated = FolderDeleteRuleResolver.removeRulesForDeletedFolder(current, scopeKey, folderPath)
            if (updated.size != current.size) {
                writeRulesLocked(context, updated)
            }
        }
    }

    /**
     * Updates any rules attached to [oldFolderPath] and its descendants when the folder is renamed or moved in-app.
     */
    fun onFolderRenamedOrMoved(
        context: Context,
        scopeKey: String,
        oldFolderPath: String,
        newFolderPath: String,
        newDisplayName: String? = null
    ) {
        synchronized(lock) {
            val current = readRulesLocked(context)
            val updated = FolderDeleteRuleResolver.migrateRulesForRenameOrMove(
                rules = current,
                scopeKey = scopeKey,
                oldFolderPath = oldFolderPath,
                newFolderPath = newFolderPath,
                newDisplayName = newDisplayName
            )
            if (updated != current) {
                writeRulesLocked(context, updated)
            }
        }
    }

    private fun readRulesLocked(context: Context): List<FolderDeleteRule> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RULES_JSON, null)
            ?.trim()
            .orEmpty()
        if (raw == cachedRawJson) {
            cachedRules?.let { return it }
        }
        if (raw.isEmpty()) {
            cachedRawJson = raw
            cachedRules = emptyList()
            return emptyList()
        }

        val parsed = try {
            val arr = JSONArray(raw)
            val list = ArrayList<FolderDeleteRule>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val scopeKey = obj.optString("scopeKey", "").trim()
                val folderPath = obj.optString("folderPath", "").trim()
                val behavior = FolderDeleteBehavior.fromWireName(obj.optString("behavior", ""))
                if (scopeKey.isEmpty() || folderPath.isEmpty() || behavior == FolderDeleteBehavior.INHERIT) continue
                val normPath = FolderDeleteRuleResolver.normalizePath(folderPath)
                val displayName = obj.optString("displayName", "").ifBlank {
                    normPath.substringAfterLast('/').ifEmpty { normPath }
                }
                val storageLabel = obj.optString("storageLabel", "")
                val updatedAt = obj.optLong("updatedAt", 0L)
                list.add(
                    FolderDeleteRule(
                        scopeKey = scopeKey,
                        folderPath = normPath,
                        displayName = displayName,
                        storageLabel = storageLabel,
                        behavior = behavior,
                        updatedAt = updatedAt
                    )
                )
            }
            list.sortedByDescending { it.updatedAt }
        } catch (_: Exception) {
            // Fail-safe: fall back to global Recycle Bin setting rather than crashing or forcing permanent delete
            emptyList()
        }
        cachedRawJson = raw
        cachedRules = parsed
        return parsed
    }

    private fun writeRulesLocked(context: Context, rules: List<FolderDeleteRule>) {
        val arr = JSONArray()
        val sanitized = mutableListOf<FolderDeleteRule>()
        for (rule in rules) {
            if (rule.behavior == FolderDeleteBehavior.INHERIT) continue
            val normPath = FolderDeleteRuleResolver.normalizePath(rule.folderPath)
            val normalizedRule = rule.copy(folderPath = normPath)
            sanitized.add(normalizedRule)
            val obj = JSONObject().apply {
                put("scopeKey", normalizedRule.scopeKey)
                put("folderPath", normalizedRule.folderPath)
                put("displayName", normalizedRule.displayName)
                put("storageLabel", normalizedRule.storageLabel)
                put("behavior", normalizedRule.behavior.name)
                put("updatedAt", normalizedRule.updatedAt)
            }
            arr.put(obj)
        }
        val serialized = arr.toString()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RULES_JSON, serialized)
            .apply()
        cachedRawJson = serialized
        cachedRules = sanitized.sortedByDescending { it.updatedAt }
    }
}
