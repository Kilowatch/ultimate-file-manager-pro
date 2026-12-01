package za.kilowatch.ultimatefilemanager.storage

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EmptyFolderCleanerEngineTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun scan_detectsDirectlyEmptyAndNomediaOnlyAndNestedEmpty() = runBlocking {
        val vol = tempFolder.newFolder("vol")
        val directEmpty = File(vol, "DirectEmpty").apply { mkdirs() }
        val nomediaDir = File(vol, "NomediaOnly").apply { mkdirs() }
        File(nomediaDir, ".nomedia").createNewFile()

        val nestedA = File(vol, "NestedA").apply { mkdirs() }
        val nestedB = File(nestedA, "NestedB").apply { mkdirs() }
        val nestedC = File(nestedB, "NestedC").apply { mkdirs() }
        File(nestedC, ".nomedia").createNewFile()

        val nonEmpty = File(vol, "HasFile").apply { mkdirs() }
        File(nonEmpty, "notes.txt").writeText("hello")

        val engine = EmptyFolderCleanerEngine(LocalFileAccessor())
        val results = engine.scan(
            rootPath = vol.absolutePath,
            options = ScanOptions(
                includeNomediaOnly = true,
                protectStandardFolders = true,
                isVolumeRoot = true,
                volumeRootPath = vol.absolutePath
            )
        )

        val byPath = results.associateBy { EmptyFolderCleanerEngine.normalizePath(it.path) }
        assertEquals(5, results.size)
        assertEquals(EmptyFolderKind.EMPTY, byPath[EmptyFolderCleanerEngine.normalizePath(directEmpty.absolutePath)]?.kind)
        assertEquals(EmptyFolderKind.NOMEDIA_ONLY, byPath[EmptyFolderCleanerEngine.normalizePath(nomediaDir.absolutePath)]?.kind)
        assertEquals(EmptyFolderKind.NESTED_EMPTY, byPath[EmptyFolderCleanerEngine.normalizePath(nestedA.absolutePath)]?.kind)
        assertEquals(EmptyFolderKind.NESTED_EMPTY, byPath[EmptyFolderCleanerEngine.normalizePath(nestedB.absolutePath)]?.kind)
        assertEquals(EmptyFolderKind.NOMEDIA_ONLY, byPath[EmptyFolderCleanerEngine.normalizePath(nestedC.absolutePath)]?.kind)
        assertFalse(byPath.containsKey(EmptyFolderCleanerEngine.normalizePath(nonEmpty.absolutePath)))
        assertFalse(byPath.containsKey(EmptyFolderCleanerEngine.normalizePath(vol.absolutePath)))
    }

    @Test
    fun scan_whenIncludeNomediaDisabled_preservesNomediaOnlyFolders() = runBlocking {
        val vol = tempFolder.newFolder("vol_no_nomedia")
        val directEmpty = File(vol, "DirectEmpty").apply { mkdirs() }
        val nomediaDir = File(vol, "NomediaOnly").apply { mkdirs() }
        File(nomediaDir, ".nomedia").createNewFile()

        val engine = EmptyFolderCleanerEngine(LocalFileAccessor())
        val results = engine.scan(
            rootPath = vol.absolutePath,
            options = ScanOptions(
                includeNomediaOnly = false,
                protectStandardFolders = true,
                isVolumeRoot = true,
                volumeRootPath = vol.absolutePath
            )
        )

        assertEquals(1, results.size)
        assertEquals(
            EmptyFolderCleanerEngine.normalizePath(directEmpty.absolutePath),
            EmptyFolderCleanerEngine.normalizePath(results.first().path)
        )
    }

    @Test
    fun scan_preservesFolderWithNomediaAndAnotherHiddenFile() = runBlocking {
        val vol = tempFolder.newFolder("vol_hidden")
        val gitDir = File(vol, "Repo").apply { mkdirs() }
        File(gitDir, ".nomedia").createNewFile()
        File(gitDir, ".gitignore").writeText("*.log")

        val engine = EmptyFolderCleanerEngine(LocalFileAccessor())
        val results = engine.scan(
            rootPath = vol.absolutePath,
            options = ScanOptions(
                includeNomediaOnly = true,
                protectStandardFolders = true,
                isVolumeRoot = true,
                volumeRootPath = vol.absolutePath
            )
        )

        assertTrue(results.isEmpty())
    }

    @Test
    fun scan_treatsDirectoryNamedNomediaAsNormalDirectory() = runBlocking {
        val vol = tempFolder.newFolder("vol_nomedia_dir")
        val holder = File(vol, "Holder").apply { mkdirs() }
        val nomediaSubdir = File(holder, ".nomedia").apply { mkdirs() }
        File(nomediaSubdir, "keep.bin").writeText("data")

        val engine = EmptyFolderCleanerEngine(LocalFileAccessor())
        val results = engine.scan(
            rootPath = vol.absolutePath,
            options = ScanOptions(
                includeNomediaOnly = true,
                protectStandardFolders = true,
                isVolumeRoot = true,
                volumeRootPath = vol.absolutePath
            )
        )

        assertTrue(results.isEmpty())
    }

    @Test
    fun scan_protectsAndroidAndUfmInternalAndStandardFolders() = runBlocking {
        val vol = tempFolder.newFolder("vol_protected")
        File(vol, "Android/data/com.example/cache").mkdirs()
        File(vol, "Android/obb/com.example").mkdirs()
        File(vol, "Android/media/com.whatsapp").mkdirs()
        File(vol, ".ufm_recycle_bin").mkdirs()
        File(vol, ".ufm_vault").mkdirs()
        val dcim = File(vol, "DCIM").apply { mkdirs() }
        val download = File(vol, "Download").apply { mkdirs() }
        val custom = File(vol, "LeftoverApp").apply { mkdirs() }

        val engine = EmptyFolderCleanerEngine(LocalFileAccessor())

        // With standard folder protection ON
        val protectedResults = engine.scan(
            rootPath = vol.absolutePath,
            options = ScanOptions(
                includeNomediaOnly = true,
                protectStandardFolders = true,
                isVolumeRoot = true,
                volumeRootPath = vol.absolutePath
            )
        )
        assertEquals(1, protectedResults.size)
        assertEquals(
            EmptyFolderCleanerEngine.normalizePath(custom.absolutePath),
            EmptyFolderCleanerEngine.normalizePath(protectedResults.first().path)
        )

        // With standard folder protection OFF -> DCIM and Download included, Android & UFM still excluded
        val unprotectedResults = engine.scan(
            rootPath = vol.absolutePath,
            options = ScanOptions(
                includeNomediaOnly = true,
                protectStandardFolders = false,
                isVolumeRoot = true,
                volumeRootPath = vol.absolutePath
            )
        )
        val paths = unprotectedResults.map { EmptyFolderCleanerEngine.normalizePath(it.path) }.toSet()
        assertEquals(3, paths.size)
        assertTrue(EmptyFolderCleanerEngine.normalizePath(dcim.absolutePath) in paths)
        assertTrue(EmptyFolderCleanerEngine.normalizePath(download.absolutePath) in paths)
        assertTrue(EmptyFolderCleanerEngine.normalizePath(custom.absolutePath) in paths)
    }

    @Test
    fun scan_folderModeIncludesSelectedRootWhenEmpty() = runBlocking {
        val vol = tempFolder.newFolder("vol_folder_mode")
        val target = File(vol, "OldProject").apply { mkdirs() }
        val sub = File(target, "SubEmpty").apply { mkdirs() }

        val engine = EmptyFolderCleanerEngine(LocalFileAccessor())
        val results = engine.scan(
            rootPath = target.absolutePath,
            options = ScanOptions(
                includeNomediaOnly = true,
                protectStandardFolders = true,
                isVolumeRoot = false,
                volumeRootPath = vol.absolutePath
            )
        )

        val paths = results.map { EmptyFolderCleanerEngine.normalizePath(it.path) }.toSet()
        assertEquals(2, paths.size)
        assertTrue(EmptyFolderCleanerEngine.normalizePath(target.absolutePath) in paths)
        assertTrue(EmptyFolderCleanerEngine.normalizePath(sub.absolutePath) in paths)
    }

    @Test
    fun scan_unreadableSubdirMarksParentNonEmpty() = runBlocking {
        val fake = FakeDirectoryAccessor(
            dirs = mutableMapOf(
                "/vol" to mutableListOf(DirectoryEntry("/vol/Parent", "Parent", true)),
                "/vol/Parent" to mutableListOf(DirectoryEntry("/vol/Parent/Restricted", "Restricted", true))
                // "/vol/Parent/Restricted" intentionally missing -> listChildren returns null
            )
        )

        val engine = EmptyFolderCleanerEngine(fake)
        val results = engine.scan(
            rootPath = "/vol",
            options = ScanOptions(
                includeNomediaOnly = true,
                protectStandardFolders = true,
                isVolumeRoot = true,
                volumeRootPath = "/vol"
            )
        )

        assertTrue("Unreadable child must prevent both child and parent from being flagged", results.isEmpty())
    }

    @Test
    fun scan_skipsSymlinkLoopsSafely() = runBlocking {
        val fake = FakeDirectoryAccessor(
            dirs = mutableMapOf(
                "/vol" to mutableListOf(
                    DirectoryEntry("/vol/LoopLink", "LoopLink", true),
                    DirectoryEntry("/vol/RealEmpty", "RealEmpty", true)
                ),
                "/vol/RealEmpty" to mutableListOf()
            ),
            symlinks = setOf("/vol/LoopLink")
        )

        val engine = EmptyFolderCleanerEngine(fake)
        val results = engine.scan(
            rootPath = "/vol",
            options = ScanOptions(
                includeNomediaOnly = true,
                protectStandardFolders = true,
                isVolumeRoot = true,
                volumeRootPath = "/vol"
            )
        )

        assertEquals(1, results.size)
        assertEquals("/vol/RealEmpty", results.first().path)
    }

    @Test
    fun deleteSelected_removesNestedAndNomediaBottomUpAndSkipsToctouNewFile() = runBlocking {
        val vol = tempFolder.newFolder("vol_delete")
        val nestedA = File(vol, "A").apply { mkdirs() }
        val nestedB = File(nestedA, "B").apply { mkdirs() }
        File(nestedB, ".nomedia").createNewFile()

        val raceDir = File(vol, "RaceDir").apply { mkdirs() }

        val engine = EmptyFolderCleanerEngine(LocalFileAccessor())
        val candidates = engine.scan(
            rootPath = vol.absolutePath,
            options = ScanOptions(
                includeNomediaOnly = true,
                protectStandardFolders = true,
                isVolumeRoot = true,
                volumeRootPath = vol.absolutePath
            )
        )
        assertEquals(3, candidates.size)

        // Simulate TOCTOU: another app creates a file in RaceDir AFTER scan but BEFORE delete
        val newFile = File(raceDir, "just_arrived.jpg").apply { writeText("important") }

        val result = engine.deleteSelected(candidates, includeNomediaOnly = true)

        assertEquals(2, result.deletedFolders.size)
        assertEquals(1, result.deletedNomediaCount)
        assertEquals(1, result.skippedPaths.size)
        assertFalse(nestedA.exists())
        assertFalse(nestedB.exists())
        assertTrue("RaceDir must NOT be deleted when a file appears mid-clean", raceDir.exists())
        assertTrue("Newly created file must be preserved", newFile.exists())
    }

    @Test
    fun applySelectionToggle_syncsParentAndChildrenSmartly() {
        val candidates = listOf(
            EmptyFolderCandidate("/vol/A", "A", "/vol", 1, EmptyFolderKind.NESTED_EMPTY, false),
            EmptyFolderCandidate("/vol/A/B", "B", "/vol/A", 2, EmptyFolderKind.NESTED_EMPTY, false),
            EmptyFolderCandidate("/vol/A/B/C", "C", "/vol/A/B", 3, EmptyFolderKind.EMPTY, false)
        )
        val allSelected = candidates.map { it.path }.toSet()

        // Unchecking C must also uncheck B and A
        val afterUncheckC = EmptyFolderCleanerEngine.applySelectionToggle(candidates, allSelected, "/vol/A/B/C")
        assertTrue(afterUncheckC.isEmpty())

        // Checking A must also check B and C
        val afterCheckA = EmptyFolderCleanerEngine.applySelectionToggle(candidates, emptySet(), "/vol/A")
        assertEquals(allSelected, afterCheckA)

        // Unchecking B while all selected -> unchecks B and A, leaves C checked
        val afterUncheckB = EmptyFolderCleanerEngine.applySelectionToggle(candidates, allSelected, "/vol/A/B")
        assertEquals(setOf("/vol/A/B/C"), afterUncheckB)
    }

    private class FakeDirectoryAccessor(
        private val dirs: MutableMap<String, MutableList<DirectoryEntry>>,
        private val symlinks: Set<String> = emptySet()
    ) : DirectoryAccessor {
        override fun listChildren(dirPath: String): List<DirectoryEntry>? = dirs[dirPath]?.toList()
        override fun isSymbolicLink(path: String): Boolean = path in symlinks
        override fun canonicalPath(path: String): String = path
        override fun deleteFile(path: String): Boolean = true
        override fun deleteEmptyDirectory(path: String): Boolean {
            val children = dirs[path] ?: return false
            if (children.isNotEmpty()) return false
            dirs.remove(path)
            return true
        }
    }
}
