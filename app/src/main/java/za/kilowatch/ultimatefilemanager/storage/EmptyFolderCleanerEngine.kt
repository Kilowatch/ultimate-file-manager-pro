package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.file.Files

/**
 * Classification of a discovered empty folder candidate.
 */
enum class EmptyFolderKind {
    /** Folder has 0 direct children. */
    EMPTY,
    /** Folder contains only a single regular `.nomedia` file. */
    NOMEDIA_ONLY,
    /** Folder contains only empty / `.nomedia`-only / nested-empty subfolders (plus optional `.nomedia`). */
    NESTED_EMPTY
}

/**
 * A candidate directory eligible for removal by the Empty Folder Cleaner.
 */
data class EmptyFolderCandidate(
    val path: String,
    val name: String,
    val parentPath: String,
    val depth: Int,
    val kind: EmptyFolderKind,
    val hasDirectNomedia: Boolean,
    val isSaf: Boolean = false
)

/**
 * Options controlling Empty Folder Cleaner traversal and protection rules.
 */
data class ScanOptions(
    val includeNomediaOnly: Boolean = true,
    val protectStandardFolders: Boolean = true,
    val isVolumeRoot: Boolean = true,
    val volumeRootPath: String
)

/**
 * Live progress snapshot emitted during a scan.
 */
data class ScanProgress(
    val scannedFolders: Int,
    val foundCount: Int,
    val currentPath: String
)

/**
 * Outcome of a safe bottom-up deletion pass.
 */
data class DeleteResult(
    val deletedFolders: List<String>,
    val deletedNomediaCount: Int,
    val skippedPaths: List<String>,
    val errorMessages: List<String>
)

/**
 * Minimal entry descriptor returned by [DirectoryAccessor.listChildren].
 */
data class DirectoryEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean
)

/**
 * Abstraction over filesystem operations so [EmptyFolderCleanerEngine] can support
 * local POSIX storage, SAF volumes, and pure JUnit fakes without Android framework dependencies.
 */
interface DirectoryAccessor {
    /**
     * List direct children of [dirPath], or return `null` if the directory does not exist,
     * is unreadable, or permission is denied. Returning `null` MUST be treated as non-empty/unknown.
     */
    fun listChildren(dirPath: String): List<DirectoryEntry>?

    fun isSymbolicLink(path: String): Boolean

    fun canonicalPath(path: String): String

    fun deleteFile(path: String): Boolean

    /**
     * Delete a single directory ONLY if empty (non-recursive).
     */
    fun deleteEmptyDirectory(path: String): Boolean

    fun isSaf(path: String): Boolean = false
}

/**
 * Pure Java/POSIX [DirectoryAccessor] backed by [java.io.File] and [java.nio.file.Files].
 * Free of any Android framework or `android.util.Log` dependencies so plain-JUnit tests run directly.
 */
class LocalFileAccessor : DirectoryAccessor {
    override fun listChildren(dirPath: String): List<DirectoryEntry>? {
        val dir = File(dirPath)
        if (!dir.exists() || !dir.isDirectory || !dir.canRead()) return null
        val children = dir.listFiles() ?: return null
        return children.map { child ->
            DirectoryEntry(
                path = child.absolutePath,
                name = child.name,
                isDirectory = child.isDirectory
            )
        }
    }

    override fun isSymbolicLink(path: String): Boolean {
        return try {
            Files.isSymbolicLink(File(path).toPath())
        } catch (_: Throwable) {
            false
        }
    }

    override fun canonicalPath(path: String): String {
        return try {
            File(path).canonicalPath
        } catch (_: Throwable) {
            File(path).absolutePath
        }
    }

    override fun deleteFile(path: String): Boolean {
        val f = File(path)
        if (!f.exists() || f.isDirectory) return false
        return try {
            f.delete()
        } catch (_: Throwable) {
            false
        }
    }

    override fun deleteEmptyDirectory(path: String): Boolean {
        val dir = File(path)
        if (!dir.exists() || !dir.isDirectory) return false
        return try {
            dir.delete()
        } catch (_: Throwable) {
            false
        }
    }
}

/**
 * Android runtime [DirectoryAccessor] supporting both local POSIX paths and SAF-backed volumes
 * via [SafTreeManager].
 */
class AndroidDirectoryAccessor(private val context: Context) : DirectoryAccessor {
    private val local = LocalFileAccessor()

    private fun useSaf(path: String): Boolean {
        return SafTreeManager.isSafPath(path) ||
            SafTreeManager.hasTreePermissionForPath(context, path)
    }

    override fun isSaf(path: String): Boolean = useSaf(path)

    override fun listChildren(dirPath: String): List<DirectoryEntry>? {
        if (!useSaf(dirPath)) return local.listChildren(dirPath)
        if (!SafTreeManager.hasTreePermissionForPath(context, dirPath)) return null
        if (!SafTreeManager.exists(context, dirPath)) return null
        val children = try {
            SafTreeManager.listFiles(context, dirPath)
        } catch (_: Throwable) {
            return null
        }
        return children.map { child ->
            DirectoryEntry(
                path = child.absolutePath,
                name = child.name,
                isDirectory = child.isDirectory
            )
        }
    }

    override fun isSymbolicLink(path: String): Boolean {
        if (useSaf(path)) return false
        return local.isSymbolicLink(path)
    }

    override fun canonicalPath(path: String): String {
        if (useSaf(path)) return path.trimEnd('/')
        return local.canonicalPath(path)
    }

    override fun deleteFile(path: String): Boolean {
        if (!useSaf(path)) return local.deleteFile(path)
        return try {
            SafTreeManager.delete(context, path)
        } catch (_: Throwable) {
            false
        }
    }

    override fun deleteEmptyDirectory(path: String): Boolean {
        if (!useSaf(path)) return local.deleteEmptyDirectory(path)
        return try {
            SafTreeManager.delete(context, path)
        } catch (_: Throwable) {
            false
        }
    }
}

/**
 * Pure post-order DFS empty folder scanner and safe bottom-up atomic deleter.
 *
 * Safety invariants:
 * 1. Never follows symbolic links or revisits canonical paths (loop protection).
 * 2. Treats `listChildren() == null` (unreadable / permission denied) as NON-EMPTY so neither
 *    the directory nor any ancestor is ever flagged for deletion.
 * 3. Always excludes `Android/data`, `Android/obb`, `Android/media`, and UFM internal folders.
 * 4. Optionally protects standard top-level Android user folders (`DCIM`, `Download`, etc.).
 * 5. Never uses recursive deletion; re-verifies every directory immediately before deleting
 *    its `.nomedia` (if permitted) and calls non-recursive `deleteEmptyDirectory()`.
 */
class EmptyFolderCleanerEngine(
    private val accessor: DirectoryAccessor
) {
    /**
     * Recursively scans [rootPath] bottom-up and returns all empty / `.nomedia`-only / nested-empty
     * folder candidates sorted naturally by path (parent before children for readable display).
     */
    suspend fun scan(
        rootPath: String,
        options: ScanOptions,
        onProgress: (ScanProgress) -> Unit = {}
    ): List<EmptyFolderCandidate> {
        val normalizedRoot = normalizePath(rootPath)
        val normalizedVolumeRoot = normalizePath(options.volumeRootPath)
        val candidates = mutableListOf<EmptyFolderCandidate>()
        val visitedCanonical = HashSet<String>()
        var scannedFolders = 0
        var lastProgressEmit = 0

        suspend fun visit(path: String, name: String, parentPath: String, depth: Int): Boolean {
            currentCoroutineContext().ensureActive()

            // Symlink and cycle protection
            if (accessor.isSymbolicLink(path)) {
                return false
            }
            val canonical = accessor.canonicalPath(path)
            if (!visitedCanonical.add(canonical)) {
                return false
            }

            // Hard exclusions (Android/data, Android/obb, Android/media, UFM internal folders)
            if (depth > 0 || !options.isVolumeRoot) {
                if (isHardExcluded(path, name, normalizedVolumeRoot)) {
                    return false
                }
                if (options.protectStandardFolders && isStandardTopLevelFolder(path, name, normalizedVolumeRoot)) {
                    return false
                }
            }

            scannedFolders++
            if (scannedFolders - lastProgressEmit >= PROGRESS_EMIT_INTERVAL || scannedFolders == 1) {
                lastProgressEmit = scannedFolders
                onProgress(ScanProgress(scannedFolders, candidates.size, path))
            }

            val children = accessor.listChildren(path) ?: return false

            var hasBlockingContent = false
            var hasDirectNomedia = false
            var emptySubdirCount = 0

            for (child in children) {
                currentCoroutineContext().ensureActive()
                if (child.isDirectory) {
                    val childIsEmptyTree = visit(
                        path = normalizePath(child.path),
                        name = child.name,
                        parentPath = path,
                        depth = depth + 1
                    )
                    if (childIsEmptyTree) {
                        emptySubdirCount++
                    } else {
                        hasBlockingContent = true
                    }
                } else {
                    if (options.includeNomediaOnly && isNomediaFileName(child.name)) {
                        hasDirectNomedia = true
                    } else {
                        hasBlockingContent = true
                    }
                }
            }

            if (hasBlockingContent) {
                return false
            }

            // Determine classification
            val kind = when {
                emptySubdirCount > 0 -> EmptyFolderKind.NESTED_EMPTY
                hasDirectNomedia -> EmptyFolderKind.NOMEDIA_ONLY
                else -> EmptyFolderKind.EMPTY
            }

            // Never include a volume root; include a user-selected folder root if empty
            val isRoot = (depth == 0)
            if (!(isRoot && options.isVolumeRoot)) {
                candidates.add(
                    EmptyFolderCandidate(
                        path = path,
                        name = name.ifEmpty { extractName(path) },
                        parentPath = parentPath,
                        depth = depth,
                        kind = kind,
                        hasDirectNomedia = hasDirectNomedia,
                        isSaf = accessor.isSaf(path)
                    )
                )
            }

            return true
        }

        val rootName = extractName(normalizedRoot)
        val rootParent = extractParent(normalizedRoot)
        visit(normalizedRoot, rootName, rootParent, depth = 0)
        onProgress(ScanProgress(scannedFolders, candidates.size, normalizedRoot))

        // Sort lexicographically by path so parent/child chains group intuitively in UI
        return candidates.sortedBy { it.path.lowercase() }
    }

    /**
     * Safely deletes [selectedCandidates] bottom-up (deepest first), re-verifying live contents
     * immediately before each removal so concurrent file writes (TOCTOU) never cause data loss.
     */
    suspend fun deleteSelected(
        selectedCandidates: List<EmptyFolderCandidate>,
        includeNomediaOnly: Boolean,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
    ): DeleteResult {
        if (selectedCandidates.isEmpty()) {
            return DeleteResult(emptyList(), 0, emptyList(), emptyList())
        }

        // Deepest paths first so children are removed before their parents
        val ordered = selectedCandidates.sortedWith(
            compareByDescending<EmptyFolderCandidate> { it.depth }
                .thenByDescending { it.path.length }
        )

        val deletedFolders = mutableListOf<String>()
        var deletedNomediaCount = 0
        val skippedPaths = mutableListOf<String>()
        val errorMessages = mutableListOf<String>()
        val total = ordered.size

        for ((index, candidate) in ordered.withIndex()) {
            currentCoroutineContext().ensureActive()
            onProgress(index + 1, total)

            // Never follow symlinks on delete
            if (accessor.isSymbolicLink(candidate.path)) {
                skippedPaths.add(candidate.path)
                continue
            }

            // Live re-verification immediately before deleting
            val liveChildren = accessor.listChildren(candidate.path)
            if (liveChildren == null) {
                skippedPaths.add(candidate.path)
                continue
            }

            val nomediaFiles = mutableListOf<DirectoryEntry>()
            var safeToDelete = true
            for (child in liveChildren) {
                if (!child.isDirectory && includeNomediaOnly && isNomediaFileName(child.name)) {
                    nomediaFiles.add(child)
                } else {
                    // A non-.nomedia file or remaining subdirectory exists — abort this folder!
                    safeToDelete = false
                    break
                }
            }

            if (!safeToDelete) {
                skippedPaths.add(candidate.path)
                continue
            }

            // Remove permitted .nomedia file(s) first
            var nomediaFailed = false
            for (nomedia in nomediaFiles) {
                if (accessor.deleteFile(nomedia.path)) {
                    deletedNomediaCount++
                } else {
                    nomediaFailed = true
                    break
                }
            }

            if (nomediaFailed) {
                skippedPaths.add(candidate.path)
                errorMessages.add("Failed to delete .nomedia in ${candidate.path}")
                continue
            }

            // Non-recursive single-directory delete (POSIX rmdir fails atomically if non-empty)
            if (accessor.deleteEmptyDirectory(candidate.path)) {
                deletedFolders.add(candidate.path)
            } else {
                skippedPaths.add(candidate.path)
                errorMessages.add("Failed to delete ${candidate.path}")
            }
        }

        return DeleteResult(
            deletedFolders = deletedFolders,
            deletedNomediaCount = deletedNomediaCount,
            skippedPaths = skippedPaths,
            errorMessages = errorMessages
        )
    }

    companion object {
        private const val PROGRESS_EMIT_INTERVAL = 25

        /** Hard-excluded UFM internal directory names (matched at any depth). */
        val HARD_EXCLUDED_DIR_NAMES: Set<String> = setOf(
            ".ufm_recycle_bin",
            ".ufm_vault",
            ".ufm_tmp",
            ".trash",
            ".trash-1000",
            "lost+found"
        )

        /** Hard-excluded relative paths under a volume root (case-insensitive). */
        val HARD_EXCLUDED_RELATIVE_PATHS: Set<String> = setOf(
            "android",
            "android/data",
            "android/obb",
            "android/media"
        )

        /** Standard top-level Android user directories protected by default. */
        val STANDARD_TOP_LEVEL_FOLDERS: Set<String> = setOf(
            "dcim",
            "pictures",
            "movies",
            "music",
            "download",
            "downloads",
            "documents",
            "alarms",
            "notifications",
            "ringtones",
            "podcasts",
            "audiobooks",
            "recordings"
        )

        fun isNomediaFileName(name: String): Boolean {
            return name.equals(".nomedia", ignoreCase = true)
        }

        fun normalizePath(path: String): String {
            val trimmed = path.replace('\\', '/').trimEnd('/')
            return if (trimmed.isEmpty()) "/" else trimmed
        }

        fun extractName(normalizedPath: String): String {
            val idx = normalizedPath.lastIndexOf('/')
            return if (idx >= 0 && idx < normalizedPath.length - 1) {
                normalizedPath.substring(idx + 1)
            } else {
                normalizedPath
            }
        }

        fun extractParent(normalizedPath: String): String {
            val idx = normalizedPath.lastIndexOf('/')
            return if (idx > 0) normalizedPath.substring(0, idx) else "/"
        }

        fun isHardExcluded(normalizedPath: String, name: String, normalizedVolumeRoot: String): Boolean {
            if (name.lowercase() in HARD_EXCLUDED_DIR_NAMES) return true
            val rel = relativeToVolume(normalizedPath, normalizedVolumeRoot)?.lowercase() ?: return false
            return rel in HARD_EXCLUDED_RELATIVE_PATHS ||
                rel.startsWith("android/data/") ||
                rel.startsWith("android/obb/") ||
                rel.startsWith("android/media/")
        }

        fun isStandardTopLevelFolder(normalizedPath: String, name: String, normalizedVolumeRoot: String): Boolean {
            val rel = relativeToVolume(normalizedPath, normalizedVolumeRoot)?.lowercase() ?: return false
            // Only protect top-level directories directly under the volume root (no '/' in relative path)
            return !rel.contains('/') && name.lowercase() in STANDARD_TOP_LEVEL_FOLDERS
        }

        private fun relativeToVolume(normalizedPath: String, normalizedVolumeRoot: String): String? {
            if (normalizedVolumeRoot.isEmpty() || normalizedVolumeRoot == "/") return null
            val prefix = "$normalizedVolumeRoot/"
            return if (normalizedPath.startsWith(prefix, ignoreCase = true)) {
                normalizedPath.substring(prefix.length)
            } else {
                null
            }
        }

        /**
         * Smart parent/child checkbox synchronization:
         * - Unchecking a folder automatically unchecks all its ancestors in [candidates]
         *   (since keeping a child means its ancestors will no longer be empty).
         * - Checking a folder automatically checks all its descendants in [candidates]
         *   (since deleting a parent requires deleting its empty subtree).
         */
        fun applySelectionToggle(
            candidates: List<EmptyFolderCandidate>,
            currentSelected: Set<String>,
            toggledPath: String
        ): Set<String> {
            val normalizedTarget = normalizePath(toggledPath)
            val result = currentSelected.toMutableSet()
            val wasSelected = normalizedTarget in result

            if (wasSelected) {
                result.remove(normalizedTarget)
                // Uncheck all ancestors of normalizedTarget
                for (candidate in candidates) {
                    val cPath = normalizePath(candidate.path)
                    if (normalizedTarget.startsWith("$cPath/")) {
                        result.remove(cPath)
                    }
                }
            } else {
                result.add(normalizedTarget)
                // Check all descendants of normalizedTarget
                for (candidate in candidates) {
                    val cPath = normalizePath(candidate.path)
                    if (cPath.startsWith("$normalizedTarget/")) {
                        result.add(cPath)
                    }
                }
            }

            return result
        }
    }
}
