package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import android.os.StatFs
import android.text.format.Formatter
import za.kilowatch.ultimatefilemanager.indexing.FileIndex
import za.kilowatch.ultimatefilemanager.indexing.FileIndexDao
import za.kilowatch.ultimatefilemanager.indexing.FileTypeUsage
import za.kilowatch.ultimatefilemanager.indexing.UfmIndexingDatabase
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.ensureActive
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.DuplicateDetectionMethod
import kotlin.coroutines.coroutineContext

/**
 * StorageAnalyzerEngine — pure analysis logic, no UI concerns.
 *
 * Aggregates all analyzer reports by running SQL queries against the FileIndex
 * Room database. Never touches the filesystem except for StatFs disk stats.
 *
 * For non-indexed storages, [runForNonIndexed] falls back to a basic filesystem
 * walk that replicates the original category breakdown only.
 */
class StorageAnalyzerEngine(private val context: Context) {

    private val TAG = "StorageAnalyzerEngine"
    private val dao: FileIndexDao = UfmIndexingDatabase.getInstance(context).fileIndexDao()

    // ──────────────────────────────────────────────────────────────────────────
    // Public API
    // ──────────────────────────────────────────────────────────────────────────

    /**
     * Creates an initial empty report for indexed storage.
     */
    fun createEmptyReport(storageId: String, storagePath: File): AnalyzerReport {
        val (totalBytes, usedBytes) = diskStats(storagePath)
        return AnalyzerReport(
            storageId = storageId,
            mountPath = storagePath.absolutePath,
            isIndexed = true,
            totalBytes = totalBytes,
            usedBytes = usedBytes,
            categoryBreakdown = emptyList(),
            topFolders = emptyList(),
            largeFiles = emptyList(),
            duplicateGroups = emptyList(),
            incompleteFiles = emptyList(),
            oldFiles = emptyList(),
            junkReport = JunkReport(0L, 0, emptyList()),
            downloadReport = DownloadReport(emptyList(), emptyList()),
            appUsage = emptyList(),
            recommendations = emptyList()
        )
    }

    suspend fun getCategories(storageId: String, usedBytes: Long): List<CategoryData> {
        val extUsage = dao.getStorageUsageByType(storageId)
        return buildCategories(extUsage, usedBytes)
    }

    suspend fun getTopFolders(storageId: String): List<AnalyzerFolder> {
        return dao.getTopFoldersBySize(storageId, limit = 50)
            .map { AnalyzerFolder(it.folderPath, it.totalSize, it.fileCount) }
    }

    suspend fun getLargeFiles(storageId: String): List<FileIndex> {
        return dao.getLargestFiles(storageId, limit = 200)
    }

    suspend fun getLargestFilesReportForFolder(
        storageId: String,
        folderPath: String,
        minSize: Long = 10L * 1024 * 1024
    ): List<FileIndex> {
        val cleanFolderPath = folderPath.trimEnd('/')
        return dao.getLargestFilesForFolder(storageId, cleanFolderPath, minSize, limit = 500)
    }

    enum class DuplicateScope {
        THIS_FOLDER_ONLY,
        ACROSS_STORAGE
    }

    suspend fun getDuplicateGroupsReport(
        storageId: String,
        method: DuplicateDetectionMethod = DuplicateDetectionMethod.SIZE_AND_NAME,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): List<DuplicateGroup> {
        return when (method) {
            DuplicateDetectionMethod.SIZE_AND_NAME -> {
                val files = dao.getSizeNameDuplicateCandidates(storageId)
                buildSizeAndNameGroups(files, targetFolder = null, scope = null)
            }
            DuplicateDetectionMethod.CONTENT_HASH -> {
                buildDuplicateGroups(storageId, onProgress)
            }
            DuplicateDetectionMethod.PERCEPTUAL_SIMILARITY -> {
                val files = dao.getImageFilesForStorage(storageId)
                buildPerceptualImageGroups(files, targetFolder = null, scope = null, onProgress = onProgress)
            }
        }
    }

    suspend fun getDuplicateGroupsReportForFolder(
        storageId: String,
        folderPath: String,
        scope: DuplicateScope = DuplicateScope.THIS_FOLDER_ONLY,
        method: DuplicateDetectionMethod = DuplicateDetectionMethod.SIZE_AND_NAME,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): List<DuplicateGroup> {
        val cleanFolderPath = folderPath.trimEnd('/').ifEmpty { "/" }
        return when (method) {
            DuplicateDetectionMethod.SIZE_AND_NAME -> {
                val files = dao.getSizeNameDuplicateCandidates(storageId)
                buildSizeAndNameGroups(files, targetFolder = cleanFolderPath, scope = scope)
            }
            DuplicateDetectionMethod.CONTENT_HASH -> {
                buildDuplicateGroupsForFolder(storageId, cleanFolderPath, scope, onProgress)
            }
            DuplicateDetectionMethod.PERCEPTUAL_SIMILARITY -> {
                val files = if (scope == DuplicateScope.THIS_FOLDER_ONLY) {
                    dao.getImageFilesInFolder(storageId, cleanFolderPath)
                } else {
                    dao.getImageFilesForStorage(storageId)
                }
                buildPerceptualImageGroups(files, targetFolder = cleanFolderPath, scope = scope, onProgress = onProgress)
            }
        }
    }

    private fun isPathInFolder(fileFolderPath: String, targetFolder: String): Boolean =
        Companion.isPathInFolder(fileFolderPath, targetFolder)

    suspend fun getOldFiles(storageId: String): List<FileIndex> {
        val oldThreshold = System.currentTimeMillis() - (180L * 24 * 60 * 60 * 1000)
        return dao.getOldFiles(storageId, oldThreshold, limit = 200)
    }

    suspend fun getJunk(storageId: String): JunkReport {
        val junkAgg = dao.getJunkFilesAggregated(storageId)
        val junkFiles = dao.getJunkFiles(storageId, limit = 500)
        return JunkReport(
            totalBytes = junkAgg?.totalSize ?: 0L,
            fileCount = junkAgg?.fileCount?.toInt() ?: 0,
            files = junkFiles
        )
    }

    suspend fun getAppUsage(storageId: String): List<AppStorageUsage> {
        return buildAppUsage(storageId)
    }

    fun getIncompleteDownloads(candidates: List<FileIndex>): List<FileIndex> {
        return candidates.filter { fileIndex ->
            try {
                val f = File(fileIndex.path)
                f.exists() && f.isFile && za.kilowatch.ultimatefilemanager.util.SparseFileUtils.isSparseFile(f)
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun getRecommendations(
        dupGroups: List<DuplicateGroup>,
        largeFiles: List<FileIndex>,
        oldFiles: List<FileIndex>,
        junk: JunkReport
    ): List<CleanupRecommendation> {
        return buildRecommendations(dupGroups, largeFiles, oldFiles, junk)
    }

    /**
     * Full analysis for an indexed storage.
     * Deprecated: use granular methods for incremental loading.
     */
    suspend fun runForIndexed(storageId: String, storagePath: File): AnalyzerReport {
        val report = createEmptyReport(storageId, storagePath)
        val cats   = getCategories(storageId, report.usedBytes)
        val folders = getTopFolders(storageId)
        val large  = getLargeFiles(storageId)
        val dups   = getDuplicateGroupsReport(storageId)
        val incomplete = getIncompleteDownloads(large)
        val old    = getOldFiles(storageId)
        val junk   = getJunk(storageId)
        val apps   = getAppUsage(storageId)
        val recs   = getRecommendations(dups, large, old, junk)

        return report.copy(
            categoryBreakdown = cats,
            topFolders = folders,
            largeFiles = large,
            duplicateGroups = dups,
            incompleteFiles = incomplete,
            oldFiles = old,
            junkReport = junk,
            appUsage = apps,
            recommendations = recs
        )
    }

    /**
     * Basic category breakdown for non-indexed storages using a filesystem walk.
     * Only populates [AnalyzerReport.categoryBreakdown] and disk stats.
     */
    suspend fun runForNonIndexed(storagePath: File): AnalyzerReport {
        val (totalBytes, usedBytes) = diskStats(storagePath)
        val categories = walkForCategories(storagePath)
        return AnalyzerReport(
            storageId = "",
            mountPath = storagePath.absolutePath,
            isIndexed = false,
            totalBytes = totalBytes,
            usedBytes = usedBytes,
            categoryBreakdown = categories,
            topFolders = emptyList(),
            largeFiles = emptyList(),
            duplicateGroups = emptyList(),
            incompleteFiles = emptyList(),
            oldFiles = emptyList(),
            junkReport = JunkReport(0L, 0, emptyList()),
            downloadReport = DownloadReport(emptyList(), emptyList()),
            appUsage = emptyList(),
            recommendations = emptyList()
        )
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Private helpers
    // ──────────────────────────────────────────────────────────────────────────

    private fun diskStats(storagePath: File): Pair<Long, Long> {
        return try {
            val stat = StatFs(storagePath.absolutePath)
            val total = stat.totalBytes
            val free  = stat.freeBytes
            total to (total - free)
        } catch (e: Exception) {
            GoRoLog.w(TAG, "diskStats failed: ${e.message}")
            0L to 0L
        }
    }

    /**
     * Build the 6 user-facing categories from extension aggregations.
     * All categories are returned (even if 0 bytes) so the UI can display them.
     */
    private fun buildCategories(extUsage: List<za.kilowatch.ultimatefilemanager.indexing.FileTypeUsage>, usedBytes: Long): List<CategoryData> {
        var imageBytes = 0L; var imageCount = 0L
        var videoBytes = 0L; var videoCount = 0L
        var audioBytes = 0L; var audioCount = 0L
        var docBytes   = 0L; var docCount   = 0L
        var apkBytes   = 0L; var apkCount   = 0L
        var otherBytes = 0L; var otherCount = 0L

        for (row in extUsage) {
            val ext = row.extension.lowercase().trimStart('.')
            when {
                ext in SortFilterSheet.IMAGE_EXTENSIONS    -> { imageBytes += row.totalSize; imageCount += row.fileCount }
                ext in SortFilterSheet.VIDEO_EXTENSIONS    -> { videoBytes += row.totalSize; videoCount += row.fileCount }
                ext in SortFilterSheet.AUDIO_EXTENSIONS    -> { audioBytes += row.totalSize; audioCount += row.fileCount }
                ext in SortFilterSheet.DOCUMENT_EXTENSIONS -> { docBytes   += row.totalSize; docCount   += row.fileCount }
                ext in SortFilterSheet.APK_EXTENSIONS      -> { apkBytes   += row.totalSize; apkCount   += row.fileCount }
                else                                        -> { otherBytes += row.totalSize; otherCount += row.fileCount }
            }
        }

        val total = usedBytes.coerceAtLeast(1L)
        return listOf(
            CategoryData(R.string.analyzer_category_images,    imageBytes, imageCount, SortFilterSheet.FilterType.IMAGES,    (imageBytes * 100 / total).toInt()),
            CategoryData(R.string.analyzer_category_videos,    videoBytes, videoCount, SortFilterSheet.FilterType.VIDEOS,    (videoBytes * 100 / total).toInt()),
            CategoryData(R.string.analyzer_category_audio,     audioBytes, audioCount, SortFilterSheet.FilterType.AUDIO,     (audioBytes * 100 / total).toInt()),
            CategoryData(R.string.analyzer_category_documents, docBytes,   docCount,   SortFilterSheet.FilterType.DOCUMENTS, (docBytes   * 100 / total).toInt()),
            CategoryData(R.string.analyzer_category_apks,      apkBytes,   apkCount,   SortFilterSheet.FilterType.APKS,      (apkBytes   * 100 / total).toInt()),
            CategoryData(R.string.analyzer_category_other,     otherBytes, otherCount, SortFilterSheet.FilterType.OTHER,      (otherBytes * 100 / total).toInt())
        ).sortedByDescending { it.bytes }
    }

    /** Walks the filesystem for a basic 6-category breakdown (non-indexed fallback). */
    private fun walkForCategories(root: File): List<CategoryData> {
        var imageBytes = 0L; var imageCount = 0L
        var videoBytes = 0L; var videoCount = 0L
        var audioBytes = 0L; var audioCount = 0L
        var docBytes   = 0L; var docCount   = 0L
        var apkBytes   = 0L; var apkCount   = 0L
        var otherBytes = 0L; var otherCount = 0L

        try {
            root.walkTopDown()
                .onEnter { !it.name.equals(za.kilowatch.ultimatefilemanager.recycle.RecycleBinManager.TRASH_FOLDER_NAME, ignoreCase = true) }
                .filter { it.isFile }
                .forEach { file ->
                val ext  = file.extension.lowercase()
                val size = file.length()
                when {
                    ext in SortFilterSheet.IMAGE_EXTENSIONS    -> { imageBytes += size; imageCount++ }
                    ext in SortFilterSheet.VIDEO_EXTENSIONS    -> { videoBytes += size; videoCount++ }
                    ext in SortFilterSheet.AUDIO_EXTENSIONS    -> { audioBytes += size; audioCount++ }
                    ext in SortFilterSheet.DOCUMENT_EXTENSIONS -> { docBytes   += size; docCount++ }
                    ext in SortFilterSheet.APK_EXTENSIONS      -> { apkBytes   += size; apkCount++ }
                    else                                        -> { otherBytes += size; otherCount++ }
                }
            }
        } catch (_: Exception) { }

        return listOf(
            CategoryData(R.string.analyzer_category_images,    imageBytes, imageCount, SortFilterSheet.FilterType.IMAGES,    0),
            CategoryData(R.string.analyzer_category_videos,    videoBytes, videoCount, SortFilterSheet.FilterType.VIDEOS,    0),
            CategoryData(R.string.analyzer_category_audio,     audioBytes, audioCount, SortFilterSheet.FilterType.AUDIO,     0),
            CategoryData(R.string.analyzer_category_documents, docBytes,   docCount,   SortFilterSheet.FilterType.DOCUMENTS, 0),
            CategoryData(R.string.analyzer_category_apks,      apkBytes,   apkCount,   SortFilterSheet.FilterType.APKS,      0),
            CategoryData(R.string.analyzer_category_other,     otherBytes, otherCount, SortFilterSheet.FilterType.OTHER,      0)
        ).sortedByDescending { it.bytes }
    }

    /**
     * Two-phase duplicate detection pipeline.
     *
     * Phase 1 — SQL: group records by the quick-hash (64 KB MD5) already stored in the DB.
     *            This quickly narrows the candidate pool without touching the filesystem.
     *
     * Phase 2 — Full-file MD5: for every candidate pair from Phase 1, compute a full-content
     *            hash on-the-fly and re-group by it. This eliminates false positives caused by
     *            quick-hash collisions on large files, and — crucially — detects duplicates
     *            regardless of filename because only the bytes are compared.
     *
     *            Files larger than [FULL_HASH_MAX_BYTES] skip Phase 2 (to bound I/O) and are
     *            returned as [DuplicateGroup] with [DuplicateGroup.isVerified] = false.
     */
    private suspend fun buildSizeAndNameGroups(
        files: List<FileIndex>,
        targetFolder: String?,
        scope: DuplicateScope?
    ): List<DuplicateGroup> {
        val ctx = coroutineContext
        return buildSizeAndNameGroupsPure(files, targetFolder, scope) { ctx.ensureActive() }
    }

    private suspend fun buildPerceptualImageGroups(
        files: List<FileIndex>,
        targetFolder: String?,
        scope: DuplicateScope?,
        onProgress: ((current: Int, total: Int) -> Unit)?
    ): List<DuplicateGroup> {
        val candidateImages = files.filter { file ->
            !isExcludedDuplicateFile(file) &&
                PerceptualImageHasher.isSupportedImage(file) &&
                (targetFolder == null || scope != DuplicateScope.THIS_FOLDER_ONLY || isPathInFolder(file.folderPath, targetFolder))
        }
        if (candidateImages.size < 2) return emptyList()

        val hashed = ArrayList<Pair<FileIndex, Long>>(candidateImages.size)
        val total = candidateImages.size
        candidateImages.forEachIndexed { index, file ->
            coroutineContext.ensureActive()
            val dHash = PerceptualImageHasher.computeDHash(context, file.path)
            if (dHash != null) {
                hashed.add(file to dHash)
            }
            if (index == 0 || (index + 1) % 5 == 0 || index + 1 == total) {
                onProgress?.invoke(index + 1, total)
            }
        }
        if (hashed.size < 2) return emptyList()

        val visited = BooleanArray(hashed.size)
        val result = mutableListOf<DuplicateGroup>()
        val maxDist = PerceptualImageHasher.DEFAULT_MAX_HAMMING_DISTANCE

        for (i in hashed.indices) {
            coroutineContext.ensureActive()
            if (visited[i]) continue
            visited[i] = true

            val queue = ArrayDeque<Int>()
            val componentIndices = mutableListOf<Int>()
            queue.add(i)
            componentIndices.add(i)

            while (queue.isNotEmpty()) {
                val curr = queue.removeFirst()
                val currHash = hashed[curr].second
                for (j in hashed.indices) {
                    if (!visited[j]) {
                        val dist = PerceptualImageHasher.hammingDistance(currHash, hashed[j].second)
                        if (dist <= maxDist) {
                            visited[j] = true
                            queue.add(j)
                            componentIndices.add(j)
                        }
                    }
                }
            }

            if (componentIndices.size < 2) continue
            val groupFiles = componentIndices.map { hashed[it].first }
            if (targetFolder != null && scope == DuplicateScope.ACROSS_STORAGE &&
                groupFiles.none { isPathInFolder(it.folderPath, targetFolder) }
            ) {
                continue
            }

            val anchorHash = hashed[componentIndices.first()].second
            var totalDist = 0
            for (k in 1 until componentIndices.size) {
                totalDist += PerceptualImageHasher.hammingDistance(
                    anchorHash,
                    hashed[componentIndices[k]].second
                )
            }
            val avgDist = totalDist / (componentIndices.size - 1)
            val simPercent = PerceptualImageHasher.similarityPercent(avgDist)
            val wastedBytes = groupFiles.sumOf { it.size } - groupFiles.minOf { it.size }

            result.add(
                DuplicateGroup(
                    hash = "ph_${anchorHash.toULong().toString(16)}",
                    files = groupFiles.sortedBy { it.path },
                    wastedBytes = wastedBytes,
                    isVerified = true,
                    detectionMethod = DuplicateDetectionMethod.PERCEPTUAL_SIMILARITY,
                    similarityPercent = simPercent
                )
            )
        }
        return result.sortedByDescending { it.wastedBytes }
    }

    private suspend fun buildDuplicateGroups(
        storageId: String,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): List<DuplicateGroup> {
        // ── Phase 1: DB query for quick-hash candidate groups ────────────────────
        val summaries = dao.getDuplicateGroups(storageId, limit = 500)
        if (summaries.isEmpty()) return emptyList()

        // Batch-fetch all candidate files in one SQL call (avoids N+1 pattern)
        val hashes = summaries.map { it.hash }
        val allCandidates = dao.getFilesForHashes(hashes, storageId)
            .filterNot(::isExcludedDuplicateFile)
        val byQuickHash = allCandidates.groupBy { it.hash }

        val result = mutableListOf<DuplicateGroup>()
        val total = summaries.size

        summaries.forEachIndexed { index, summary ->
            coroutineContext.ensureActive()
            val candidates = byQuickHash[summary.hash]
            if (candidates != null && candidates.size >= 2) {
                // ── Phase 2: full-hash verification ─────────────────────────────────
                val (smallEnough, tooLarge) = candidates.partition { it.size <= FULL_HASH_MAX_BYTES }
                val unverified = tooLarge.toMutableList()

                if (smallEnough.isNotEmpty()) {
                    val byFullHash = mutableMapOf<String, MutableList<FileIndex>>()
                    for (file in smallEnough) {
                        coroutineContext.ensureActive()
                        var vanished = false
                        val fullHash = try {
                            computeFullHash(File(file.path))
                        } catch (e: Exception) {
                            za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                            if (za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.isMissingFileError(e)) {
                                vanished = true
                            }
                            GoRoLog.w(TAG, "Full-hash failed for ${file.path}: ${e.message}")
                            null
                        }
                        if (vanished) continue
                        if (fullHash.isNullOrEmpty()) {
                            unverified.add(file)
                        } else {
                            byFullHash.getOrPut(fullHash) { mutableListOf() }.add(file)
                        }
                    }
                    for ((fullHash, group) in byFullHash) {
                        if (group.size >= 2) {
                            val wastedBytes = group.sumOf { it.size } - group.minOf { it.size }
                            result.add(DuplicateGroup(
                                hash            = fullHash,
                                files           = group,
                                wastedBytes     = wastedBytes,
                                isVerified      = true,
                                detectionMethod = DuplicateDetectionMethod.CONTENT_HASH
                            ))
                        }
                    }
                }

                if (unverified.size >= 2) {
                    val wastedBytes = unverified.sumOf { it.size } - unverified.minOf { it.size }
                    result.add(DuplicateGroup(
                        hash            = summary.hash,
                        files           = unverified,
                        wastedBytes     = wastedBytes,
                        isVerified      = false,
                        detectionMethod = DuplicateDetectionMethod.CONTENT_HASH
                    ))
                }
            }
            if (index == 0 || (index + 1) % 10 == 0 || index + 1 == total) {
                onProgress?.invoke(index + 1, total)
            }
        }

        return result.sortedByDescending { it.wastedBytes }
    }

    private suspend fun buildDuplicateGroupsForFolder(
        storageId: String,
        cleanFolder: String,
        scope: DuplicateScope = DuplicateScope.THIS_FOLDER_ONLY,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): List<DuplicateGroup> {
        val summaries = dao.getDuplicateGroupsForFolder(storageId, cleanFolder, limit = 500)
        if (summaries.isEmpty()) return emptyList()

        val hashes = summaries.map { it.hash }
        val allCandidates = dao.getFilesForHashes(hashes, storageId)
            .filterNot(::isExcludedDuplicateFile)
        val byQuickHash = allCandidates.groupBy { it.hash }

        val result = mutableListOf<DuplicateGroup>()
        val total = summaries.size

        summaries.forEachIndexed { index, summary ->
            coroutineContext.ensureActive()
            val candidates = byQuickHash[summary.hash]
            val hasFileInFolder = candidates != null && candidates.any { isPathInFolder(it.folderPath, cleanFolder) }
            if (candidates != null && hasFileInFolder && candidates.size >= 2) {
                val (smallEnough, tooLarge) = candidates.partition { it.size <= FULL_HASH_MAX_BYTES }
                val unverified = tooLarge.toMutableList()

                if (smallEnough.isNotEmpty()) {
                    val byFullHash = mutableMapOf<String, MutableList<FileIndex>>()
                    for (file in smallEnough) {
                        coroutineContext.ensureActive()
                        var vanished = false
                        val fullHash = try {
                            computeFullHash(File(file.path))
                        } catch (e: Exception) {
                            za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                            if (za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.isMissingFileError(e)) {
                                vanished = true
                            }
                            GoRoLog.w(TAG, "Full-hash failed for ${file.path}: ${e.message}")
                            null
                        }
                        if (vanished) continue
                        if (fullHash.isNullOrEmpty()) {
                            unverified.add(file)
                        } else {
                            byFullHash.getOrPut(fullHash) { mutableListOf() }.add(file)
                        }
                    }
                    for ((fullHash, group) in byFullHash) {
                        if (scope == DuplicateScope.THIS_FOLDER_ONLY) {
                            val folderFiles = group.filter { isPathInFolder(it.folderPath, cleanFolder) }
                            if (folderFiles.size >= 2) {
                                val wastedBytes = folderFiles.sumOf { it.size } - folderFiles.minOf { it.size }
                                result.add(DuplicateGroup(
                                    hash            = fullHash,
                                    files           = folderFiles,
                                    wastedBytes     = wastedBytes,
                                    isVerified      = true,
                                    detectionMethod = DuplicateDetectionMethod.CONTENT_HASH
                                ))
                            }
                        } else {
                            val inFolderCount = group.count { isPathInFolder(it.folderPath, cleanFolder) }
                            if (group.size >= 2 && inFolderCount > 0) {
                                val wastedBytes = group.sumOf { it.size } - group.minOf { it.size }
                                result.add(DuplicateGroup(
                                    hash            = fullHash,
                                    files           = group,
                                    wastedBytes     = wastedBytes,
                                    isVerified      = true,
                                    detectionMethod = DuplicateDetectionMethod.CONTENT_HASH
                                ))
                            }
                        }
                    }
                }

                if (unverified.size >= 2) {
                    if (scope == DuplicateScope.THIS_FOLDER_ONLY) {
                        val folderFiles = unverified.filter { isPathInFolder(it.folderPath, cleanFolder) }
                        if (folderFiles.size >= 2) {
                            val wastedBytes = folderFiles.sumOf { it.size } - folderFiles.minOf { it.size }
                            result.add(DuplicateGroup(
                                hash            = summary.hash,
                                files           = folderFiles,
                                wastedBytes     = wastedBytes,
                                isVerified      = false,
                                detectionMethod = DuplicateDetectionMethod.CONTENT_HASH
                            ))
                        }
                    } else {
                        val inFolderCount = unverified.count { isPathInFolder(it.folderPath, cleanFolder) }
                        if (inFolderCount > 0) {
                            val wastedBytes = unverified.sumOf { it.size } - unverified.minOf { it.size }
                            result.add(DuplicateGroup(
                                hash            = summary.hash,
                                files           = unverified,
                                wastedBytes     = wastedBytes,
                                isVerified      = false,
                                detectionMethod = DuplicateDetectionMethod.CONTENT_HASH
                            ))
                        }
                    }
                }
            }
            if (index == 0 || (index + 1) % 10 == 0 || index + 1 == total) {
                onProgress?.invoke(index + 1, total)
            }
        }

        return result.sortedByDescending { it.wastedBytes }
    }




    /**
     * Compute a full MD5 hash of [file]'s entire content.
     * This is intentionally kept simple and synchronous — callers run it on Dispatchers.IO.
     */
    private fun computeFullHash(file: File): String {
        val md = MessageDigest.getInstance("MD5")
        val buffer = ByteArray(65_536)  // 64 KB read buffer
        val isSaf = file is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(file.absolutePath) ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(context, file.absolutePath)
        val inStream = if (isSaf) {
            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openInputStream(context, file.absolutePath)
                ?: return ""
        } else {
            file.inputStream()
        }
        inStream.use { input ->
            var len: Int
            while (input.read(buffer).also { len = it } != -1) {
                md.update(buffer, 0, len)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Build the well-known app-storage list. */
    private suspend fun buildAppUsage(storageId: String): List<AppStorageUsage> {
        val results = mutableListOf<AppStorageUsage>()
        for ((nameRes, prefix) in APP_PACKAGE_MAP) {
            val agg = dao.getAppStorageByPrefix(storageId, prefix) ?: continue
            if (agg.totalSize > 0L) {
                results.add(AppStorageUsage(
                    nameRes    = nameRes,
                    packageId  = prefix,
                    totalBytes = agg.totalSize,
                    fileCount  = agg.fileCount.toInt()
                ))
            }
        }
        return results.sortedByDescending { it.totalBytes }
    }

    /** Convert analysis results into actionable cleanup recommendations. */
    private fun buildRecommendations(
        dupGroups   : List<DuplicateGroup>,
        largeFiles  : List<FileIndex>,
        oldFiles    : List<FileIndex>,
        junk        : JunkReport
    ): List<CleanupRecommendation> {
        val recs = mutableListOf<CleanupRecommendation>()

        // Junk / cache — always safe
        if (junk.totalBytes > 0L) {
            recs.add(CleanupRecommendation(
                title              = context.getString(R.string.clear_cache_temp_files),
                description        = context.getString(R.string.found_junkfilecount_cachetemp_files_in_wellknown_junk_folders, junk.fileCount),
                estimatedBytes     = junk.totalBytes,
                riskLevel          = RiskLevel.SAFE,
                files              = junk.files,
                targetTab          = 4 // TAB_JUNK
            ))
        }

        // Duplicates — moderate risk (keep one copy)
        val totalWasted = dupGroups.sumOf { it.wastedBytes }
        if (totalWasted > 1024 * 1024L) { // > 1 MB
            val allDupFiles = dupGroups.flatMap { g -> g.files.drop(1) } // keep first, propose deleting rest
            recs.add(CleanupRecommendation(
                title              = context.getString(R.string.remove_duplicate_files),
                description        = context.getString(R.string.found_dupgroupssize_duplicate_groups_wasting_space, dupGroups.size),
                estimatedBytes     = totalWasted,
                riskLevel          = RiskLevel.MODERATE,
                files              = allDupFiles,
                targetTab          = 2 // TAB_DUPLICATES
            ))
        }

        // Large files — manual review
        val bigFiles = largeFiles.filter { it.size > 512 * 1024 * 1024L } // > 512 MB
        if (bigFiles.isNotEmpty()) {
            recs.add(CleanupRecommendation(
                title              = context.getString(R.string.review_large_files),
                description        = context.getString(R.string.found_bigfilessize_files_larger_than_512_mb, bigFiles.size),
                estimatedBytes     = bigFiles.sumOf { it.size },
                riskLevel          = RiskLevel.MANUAL_REVIEW,
                files              = bigFiles,
                targetTab          = 1 // TAB_LARGE
            ))
        }

        // Incomplete / sparse downloads
        val sparseCandidates = largeFiles.filter { fileIndex ->
            try {
                val f = File(fileIndex.path)
                f.exists() && f.isFile && za.kilowatch.ultimatefilemanager.util.SparseFileUtils.isSparseFile(f)
            } catch (_: Throwable) {
                false
            }
        }
        if (sparseCandidates.isNotEmpty()) {
            val totalAllocated = sparseCandidates.sumOf {
                try {
                    za.kilowatch.ultimatefilemanager.util.SparseFileUtils.getFileAllocation(File(it.path)).allocatedBytes
                } catch (_: Throwable) {
                    it.size
                }
            }
            recs.add(CleanupRecommendation(
                title              = context.getString(R.string.analyzer_incomplete_downloads_title),
                description        = context.getString(R.string.analyzer_incomplete_downloads_desc, sparseCandidates.size),
                estimatedBytes     = totalAllocated,
                riskLevel          = RiskLevel.MODERATE,
                files              = sparseCandidates,
                targetTab          = 3 // TAB_INCOMPLETE
            ))
        }

        // Old files — moderate/manual
        if (oldFiles.isNotEmpty()) {
            recs.add(CleanupRecommendation(
                title              = context.getString(R.string.old_unused_files),
                description        = context.getString(R.string.analyzer_old_files_desc, oldFiles.size),
                estimatedBytes     = oldFiles.sumOf { it.size },
                riskLevel          = RiskLevel.MODERATE,
                files              = oldFiles,
                targetTab          = 4 // TAB_JUNK
            ))
        }

        return recs.sortedByDescending { it.estimatedBytes }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Constants
    // ──────────────────────────────────────────────────────────────────────────

    companion object {
        /**
         * Maximum file size for the Phase-2 full-hash verification pass.
         * Files larger than this are kept in the results with [DuplicateGroup.isVerified] = false
         * to bound the I/O cost of the analysis scan.
         * Default: 500 MB.
         */
        const val FULL_HASH_MAX_BYTES: Long = 500L * 1024L * 1024L

        /**
         * Returns true if [filename] is an Android `.nomedia` marker file (case-insensitive).
         * Pure Kotlin helper (safe for plain JVM unit tests).
         */
        fun isNomediaFileName(filename: String): Boolean =
            filename.equals(".nomedia", ignoreCase = true)

        /**
         * Returns true if [file] should be unconditionally excluded from duplicate detection.
         * Checks [FileIndex.filename] first and falls back to the normalized path basename when blank.
         */
        fun isExcludedDuplicateFile(file: FileIndex): Boolean {
            val effectiveName = file.filename.ifBlank {
                file.path.trimEnd('/', '\\')
                    .substringAfterLast('/')
                    .substringAfterLast('\\')
            }
            return isNomediaFileName(effectiveName)
        }

        internal fun isPathInFolder(fileFolderPath: String, targetFolder: String): Boolean {
            val a = fileFolderPath.trimEnd('/').ifEmpty { "/" }
            val b = targetFolder.trimEnd('/').ifEmpty { "/" }
            if (b == "/") return true
            return a.equals(b, ignoreCase = true) || a.startsWith("$b/", ignoreCase = true)
        }

        /**
         * Pure-Kotlin Size + Name duplicate grouping implementation (shared by production
         * [buildSizeAndNameGroups] via [onStep] and plain JVM unit tests).
         */
        internal fun buildSizeAndNameGroupsPure(
            files: List<FileIndex>,
            targetFolder: String? = null,
            scope: DuplicateScope? = null,
            onStep: () -> Unit = {}
        ): List<DuplicateGroup> {
            val grouped = files
                .filterNot(::isExcludedDuplicateFile)
                .groupBy { Pair(it.size, it.filename) }
            val result = mutableListOf<DuplicateGroup>()
            for ((key, rawGroup) in grouped) {
                onStep()
                val group = if (targetFolder != null && scope == DuplicateScope.THIS_FOLDER_ONLY) {
                    rawGroup.filter { isPathInFolder(it.folderPath, targetFolder) }
                } else {
                    rawGroup
                }
                if (group.size < 2) continue
                if (targetFolder != null && scope == DuplicateScope.ACROSS_STORAGE &&
                    group.none { isPathInFolder(it.folderPath, targetFolder) }
                ) {
                    continue
                }
                val wastedBytes = group.sumOf { it.size } - group.minOf { it.size }
                result.add(
                    DuplicateGroup(
                        hash = "sn_${key.first}_${key.second}",
                        files = group.sortedBy { it.path },
                        wastedBytes = wastedBytes,
                        isVerified = true,
                        detectionMethod = DuplicateDetectionMethod.SIZE_AND_NAME
                    )
                )
            }
            return result.sortedByDescending { it.wastedBytes }
        }

        /**
         * Well-known app package → friendly name mapping.
         * Key = display name, Value = path prefix on the filesystem.
         */
        val APP_PACKAGE_MAP: Map<Int, String> = linkedMapOf(
            R.string.whatsapp       to "/storage/emulated/0/Android/media/com.whatsapp",
            R.string.whatsapp_business to "/storage/emulated/0/Android/media/com.whatsapp.w4b",
            R.string.telegram       to "/storage/emulated/0/Android/media/org.telegram.messenger",
            R.string.instagram      to "/storage/emulated/0/Android/data/com.instagram.android",
            R.string.snapchat       to "/storage/emulated/0/Android/data/com.snapchat.android",
            R.string.tiktok         to "/storage/emulated/0/Android/data/com.zhiliaoapp.musically",
            R.string.facebook       to "/storage/emulated/0/Android/media/com.facebook.orca",
            R.string.twitter_x      to "/storage/emulated/0/Android/data/com.twitter.android",
            R.string.discord        to "/storage/emulated/0/Android/data/com.discord",
            R.string.spotify        to "/storage/emulated/0/Android/data/com.spotify.music",
            R.string.netflix        to "/storage/emulated/0/Android/data/com.netflix.mediaclient",
            R.string.youtube        to "/storage/emulated/0/Android/data/com.google.android.youtube",
            R.string.signal         to "/storage/emulated/0/Android/media/org.thoughtcrime.securesms",
            R.string.viber          to "/storage/emulated/0/Android/media/com.viber.voip",
            R.string.line           to "/storage/emulated/0/Android/media/jp.naver.line.android"
        )
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// Data classes
// ──────────────────────────────────────────────────────────────────────────────

/** Full analysis report for one storage device. */
data class AnalyzerReport(
    val storageId        : String,
    val mountPath        : String,
    val isIndexed        : Boolean,
    val totalBytes       : Long,
    val usedBytes        : Long,
    val categoryBreakdown: List<CategoryData>,
    val topFolders       : List<AnalyzerFolder>,
    val largeFiles       : List<FileIndex>,
    val duplicateGroups  : List<DuplicateGroup>,
    val incompleteFiles  : List<FileIndex> = emptyList(),
    val oldFiles         : List<FileIndex>,
    val junkReport       : JunkReport,
    val downloadReport   : DownloadReport,
    val appUsage         : List<AppStorageUsage>,
    val recommendations  : List<CleanupRecommendation>
)

/** One category row in the Overview breakdown. */
data class CategoryData(
    val nameRes    : Int,
    val bytes      : Long,
    val fileCount  : Long,
    val filterType : SortFilterSheet.FilterType,
    val percent    : Int        // relative to usedBytes (0–100)
)

/** One folder row in the Top Folders list. */
data class AnalyzerFolder(
    val folderPath : String,
    val totalSize  : Long,
    val fileCount  : Long
)

/**
 * A group of duplicate files sharing the same content hash.
 *
 * @param hash        Full-file MD5 when [isVerified] is true; quick-hash (64 KB MD5) when false.
 * @param files       All files in the group — every entry has identical content.
 * @param wastedBytes Total size minus the smallest copy (bytes recoverable by deleting duplicates).
 * @param isVerified  true  → confirmed by a full-file MD5 (100% identical content, name-independent).
 *                   false → only the first-64-KB quick-hash matched; file was too large to
 *                           full-hash within the analysis time budget. Treat with caution.
 */
data class DuplicateGroup(
    val hash              : String,
    val files             : List<FileIndex>,
    val wastedBytes       : Long,       // total - one copy
    val isVerified        : Boolean = true,
    val detectionMethod   : DuplicateRetentionManager.DuplicateDetectionMethod = DuplicateRetentionManager.DuplicateDetectionMethod.CONTENT_HASH,
    val similarityPercent : Int? = null
)

/** Aggregated junk / cache report. */
data class JunkReport(
    val totalBytes : Long,
    val fileCount  : Int,
    val files      : List<FileIndex>
)

/** Download folder analysis. */
data class DownloadReport(
    val byExtension : List<FileTypeUsage>,
    val largeFiles  : List<FileIndex>
)

/** App-specific storage usage by well-known path prefix. */
data class AppStorageUsage(
    val nameRes   : Int,
    val packageId : String,
    val totalBytes: Long,
    val fileCount : Int
)

/** Cleanup suggestion card model. */
data class CleanupRecommendation(
    val title          : String,
    val description    : String,
    val estimatedBytes : Long,
    val riskLevel      : RiskLevel,
    val files          : List<FileIndex>,
    val targetTab      : Int = -1
)

enum class RiskLevel { SAFE, MODERATE, MANUAL_REVIEW }
