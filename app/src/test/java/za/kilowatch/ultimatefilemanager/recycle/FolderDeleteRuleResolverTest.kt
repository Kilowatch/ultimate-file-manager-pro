package za.kilowatch.ultimatefilemanager.recycle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderDeleteRuleResolverTest {

    private fun rule(
        path: String,
        behavior: FolderDeleteBehavior,
        scope: String = FolderDeleteRuleResolver.SCOPE_LOCAL
    ) = FolderDeleteRule(
        scopeKey = scope,
        folderPath = path,
        displayName = path.substringAfterLast('/').ifEmpty { "/" },
        storageLabel = if (scope == FolderDeleteRuleResolver.SCOPE_LOCAL) "Internal Storage" else "NAS",
        behavior = behavior
    )

    @Test
    fun closestAncestorWinsAcrossNestedOverrides() {
        val rules = listOf(
            rule("/storage/emulated/0/Downloads", FolderDeleteBehavior.PERMANENT_DELETE),
            rule("/storage/emulated/0/Downloads/Keep", FolderDeleteBehavior.RECYCLE_BIN)
        )

        val deep = FolderDeleteRuleResolver.resolveEffectiveBehavior(
            scopeKey = FolderDeleteRuleResolver.SCOPE_LOCAL,
            folderPath = "/storage/emulated/0/Downloads/Keep/Invoices",
            rules = rules,
            globalRecycleBinEnabled = false
        )
        assertEquals(FolderDeleteBehavior.RECYCLE_BIN, deep.effectiveBehavior)
        assertEquals(DeleteRuleSource.INHERITED_FOLDER, deep.source)
        assertEquals("/storage/emulated/0/Downloads/Keep", deep.matchedRule?.folderPath)

        val sibling = FolderDeleteRuleResolver.resolveEffectiveBehavior(
            scopeKey = FolderDeleteRuleResolver.SCOPE_LOCAL,
            folderPath = "/storage/emulated/0/Downloads/Temp",
            rules = rules,
            globalRecycleBinEnabled = true
        )
        assertEquals(FolderDeleteBehavior.PERMANENT_DELETE, sibling.effectiveBehavior)
        assertEquals(DeleteRuleSource.INHERITED_FOLDER, sibling.source)
    }

    @Test
    fun prefixBoundaryPreventsDownloadMatchingDownloads() {
        val rules = listOf(
            rule("/storage/emulated/0/Download", FolderDeleteBehavior.PERMANENT_DELETE)
        )

        val siblingFolder = FolderDeleteRuleResolver.resolveEffectiveBehavior(
            scopeKey = FolderDeleteRuleResolver.SCOPE_LOCAL,
            folderPath = "/storage/emulated/0/Downloads",
            rules = rules,
            globalRecycleBinEnabled = true
        )
        assertEquals(FolderDeleteBehavior.RECYCLE_BIN, siblingFolder.effectiveBehavior)
        assertEquals(DeleteRuleSource.GLOBAL_DEFAULT, siblingFolder.source)
    }

    @Test
    fun explicitTrashRuleWorksEvenWhenGlobalRecycleBinIsOff() {
        val rules = listOf(
            rule("/storage/emulated/0/Documents", FolderDeleteBehavior.RECYCLE_BIN)
        )

        val resolved = FolderDeleteRuleResolver.resolveEffectiveBehavior(
            scopeKey = FolderDeleteRuleResolver.SCOPE_LOCAL,
            folderPath = "/storage/emulated/0/Documents",
            rules = rules,
            globalRecycleBinEnabled = false
        )
        assertTrue(resolved.shouldMoveToRecycleBin)
        assertEquals(DeleteRuleSource.EXPLICIT, resolved.source)
    }

    @Test
    fun rootRuleAppliesToAllSubfoldersWithinScopeOnly() {
        val shareA = FolderDeleteRuleResolver.networkScopeKey("share-a")
        val shareB = FolderDeleteRuleResolver.networkScopeKey("share-b")
        val rules = listOf(
            rule("/", FolderDeleteBehavior.PERMANENT_DELETE, scope = shareA)
        )

        val inShareA = FolderDeleteRuleResolver.resolveEffectiveBehavior(
            scopeKey = shareA,
            folderPath = "/Movies/2026",
            rules = rules,
            globalRecycleBinEnabled = true
        )
        assertFalse(inShareA.shouldMoveToRecycleBin)

        val inShareB = FolderDeleteRuleResolver.resolveEffectiveBehavior(
            scopeKey = shareB,
            folderPath = "/Movies/2026",
            rules = rules,
            globalRecycleBinEnabled = true
        )
        assertTrue(inShareB.shouldMoveToRecycleBin)
        assertEquals(DeleteRuleSource.GLOBAL_DEFAULT, inShareB.source)
    }

    @Test
    fun classifyBatchIdentifiesMixedTrashAndPermanentItems() {
        val rules = listOf(
            rule("/storage/emulated/0/Temp", FolderDeleteBehavior.PERMANENT_DELETE),
            rule("/storage/emulated/0/Docs", FolderDeleteBehavior.RECYCLE_BIN)
        )
        val files = listOf(
            "/storage/emulated/0/Temp/a.tmp",
            "/storage/emulated/0/Docs/b.pdf",
            "/storage/emulated/0/Temp/sub/c.tmp"
        )

        val classified = FolderDeleteRuleResolver.classifyBatch(
            items = files,
            scopeKeyProvider = { FolderDeleteRuleResolver.SCOPE_LOCAL },
            targetFolderPathProvider = { FolderDeleteRuleResolver.parentPathOf(it) },
            rules = rules,
            globalRecycleBinEnabled = false
        )

        assertTrue(classified.isMixed)
        assertEquals(1, classified.recycleBinItems.size)
        assertEquals(2, classified.permanentDeleteItems.size)
    }

    @Test
    fun removeRulesForDeletedFolderPrunesFolderAndDescendantsOnly() {
        val rules = listOf(
            rule("/storage/emulated/0/Temp", FolderDeleteBehavior.PERMANENT_DELETE),
            rule("/storage/emulated/0/Temp/Keep", FolderDeleteBehavior.RECYCLE_BIN),
            rule("/storage/emulated/0/Temp2", FolderDeleteBehavior.PERMANENT_DELETE)
        )

        val remaining = FolderDeleteRuleResolver.removeRulesForDeletedFolder(
            rules = rules,
            scopeKey = FolderDeleteRuleResolver.SCOPE_LOCAL,
            deletedFolderPath = "/storage/emulated/0/Temp"
        )

        assertEquals(1, remaining.size)
        assertEquals("/storage/emulated/0/Temp2", remaining.first().folderPath)
    }

    @Test
    fun migrateRulesForRenameOrMoveUpdatesFolderAndDescendants() {
        val rules = listOf(
            rule("/storage/emulated/0/Work", FolderDeleteBehavior.RECYCLE_BIN),
            rule("/storage/emulated/0/Work/Scratch", FolderDeleteBehavior.PERMANENT_DELETE),
            rule("/storage/emulated/0/Workspace", FolderDeleteBehavior.RECYCLE_BIN)
        )

        val migrated = FolderDeleteRuleResolver.migrateRulesForRenameOrMove(
            rules = rules,
            scopeKey = FolderDeleteRuleResolver.SCOPE_LOCAL,
            oldFolderPath = "/storage/emulated/0/Work",
            newFolderPath = "/storage/emulated/0/Archive/WorkRenamed",
            newDisplayName = "WorkRenamed"
        )

        assertEquals("/storage/emulated/0/Archive/WorkRenamed", migrated[0].folderPath)
        assertEquals("WorkRenamed", migrated[0].displayName)
        assertEquals("/storage/emulated/0/Archive/WorkRenamed/Scratch", migrated[1].folderPath)
        assertEquals("/storage/emulated/0/Workspace", migrated[2].folderPath)
    }

    @Test
    fun resolveInheritedBehaviorIgnoresTargetOwnExplicitRule() {
        val rules = listOf(
            rule("/storage/emulated/0/Downloads", FolderDeleteBehavior.PERMANENT_DELETE),
            rule("/storage/emulated/0/Downloads/Keep", FolderDeleteBehavior.RECYCLE_BIN)
        )

        val inherited = FolderDeleteRuleResolver.resolveInheritedBehavior(
            scopeKey = FolderDeleteRuleResolver.SCOPE_LOCAL,
            folderPath = "/storage/emulated/0/Downloads/Keep",
            rules = rules,
            globalRecycleBinEnabled = true
        )
        assertEquals(FolderDeleteBehavior.PERMANENT_DELETE, inherited.effectiveBehavior)
        assertEquals(DeleteRuleSource.INHERITED_FOLDER, inherited.source)
    }

    @Test
    fun isInsideTrashFolderMatchesDirectAndNestedChildrenOnly() {
        assertTrue(FolderDeleteRuleResolver.isInsideTrashFolder("/storage/emulated/0/.UFM_Recyclebin/photo_123.jpg"))
        assertTrue(FolderDeleteRuleResolver.isInsideTrashFolder("/storage/emulated/0/.UFM_Recyclebin/sub/deep/file.txt"))
        assertTrue(FolderDeleteRuleResolver.isInsideTrashFolder("/storage/emulated/0/.ufm_recyclebin/OLD.TXT"))
        assertTrue(FolderDeleteRuleResolver.isInsideTrashFolder(".UFM_Recyclebin/remote_file.pdf"))

        // Root trash folder itself is excluded (out of scope)
        assertFalse(FolderDeleteRuleResolver.isInsideTrashFolder("/storage/emulated/0/.UFM_Recyclebin"))
        assertFalse(FolderDeleteRuleResolver.isInsideTrashFolder("/storage/emulated/0/.UFM_Recyclebin/"))
        assertFalse(FolderDeleteRuleResolver.isInsideTrashFolder(".UFM_Recyclebin"))

        // Substring lookalikes must not match
        assertFalse(FolderDeleteRuleResolver.isInsideTrashFolder("/storage/emulated/0/My.UFM_Recyclebin_Backup/file.txt"))
        assertFalse(FolderDeleteRuleResolver.isInsideTrashFolder("/storage/emulated/0/.UFM_Recyclebin_old/file.txt"))
        assertFalse(FolderDeleteRuleResolver.isInsideTrashFolder("/storage/emulated/0/Downloads/file.txt"))
        assertFalse(FolderDeleteRuleResolver.isInsideTrashFolder("/"))
    }

    @Test
    fun isTrashFolderOrInsideMatchesRootAndDescendantsOnly() {
        assertTrue(FolderDeleteRuleResolver.isTrashFolderOrInside("/storage/emulated/0/.UFM_Recyclebin"))
        assertTrue(FolderDeleteRuleResolver.isTrashFolderOrInside("/storage/emulated/0/.UFM_Recyclebin/sub"))
        assertTrue(FolderDeleteRuleResolver.isTrashFolderOrInside(".UFM_Recyclebin"))
        assertTrue(FolderDeleteRuleResolver.isTrashFolderOrInside("/storage/emulated/0/.ufm_recyclebin/nested/dir"))

        assertFalse(FolderDeleteRuleResolver.isTrashFolderOrInside("/storage/emulated/0/My.UFM_Recyclebin_Backup"))
        assertFalse(FolderDeleteRuleResolver.isTrashFolderOrInside("/storage/emulated/0/My.UFM_Recyclebin_Backup/sub"))
        assertFalse(FolderDeleteRuleResolver.isTrashFolderOrInside("/storage/emulated/0/Downloads"))
    }

    @Test
    fun isInsideTrashFolderHandlesBackslashesRepeatedSlashesTrailingAndCustomName() {
        assertTrue(FolderDeleteRuleResolver.isInsideTrashFolder("\\.UFM_Recyclebin\\file.txt"))
        assertTrue(FolderDeleteRuleResolver.isInsideTrashFolder("//storage//emulated//0//.UFM_Recyclebin//file.txt"))
        assertTrue(FolderDeleteRuleResolver.isInsideTrashFolder("/storage/emulated/0/.UFM_Recyclebin/sub/"))
        assertTrue(FolderDeleteRuleResolver.isInsideTrashFolder("/storage/.CustomTrash/item", trashFolderName = ".CustomTrash"))
        assertFalse(FolderDeleteRuleResolver.isInsideTrashFolder("/storage/.UFM_Recyclebin/item", trashFolderName = ".CustomTrash"))
    }

    @Test
    fun escapeSqlLikePatternEscapesBackslashPercentAndUnderscore() {
        assertEquals(
            "a\\\\b\\%c\\_d",
            FolderDeleteRuleResolver.escapeSqlLikePattern("a\\b%c_d")
        )
        assertEquals(
            "/storage/emulated/0/.UFM\\_Recyclebin/100\\%\\_backup",
            FolderDeleteRuleResolver.escapeSqlLikePattern("/storage/emulated/0/.UFM_Recyclebin/100%_backup")
        )
    }
}
