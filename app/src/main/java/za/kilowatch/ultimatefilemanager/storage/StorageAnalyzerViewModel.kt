package za.kilowatch.ultimatefilemanager.storage

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.UfmApplication
import za.kilowatch.ultimatefilemanager.indexing.FileIndexingService
import za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.DuplicateDetectionMethod
import java.io.File

/**
 * ViewModel for [StorageAnalyzerActivity].
 *
 * Manages a single [AnalyzerReport] state-flow, duplicate detection method/filter state,
 * and manual re-indexing. Survives configuration changes so analysis results are not lost.
 */
class StorageAnalyzerViewModel(app: Application) : AndroidViewModel(app) {

    data class AnalyzerErrorEvent(val message: String, val isReindex: Boolean)

    private val engine = StorageAnalyzerEngine(za.kilowatch.ultimatefilemanager.settings.LocaleHelper.applyTo(app))

    private val _report = MutableStateFlow<AnalyzerReport?>(null)
    val report: StateFlow<AnalyzerReport?> = _report

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val _errorEvent = MutableSharedFlow<AnalyzerErrorEvent>(extraBufferCapacity = 4)
    val errorEvent: SharedFlow<AnalyzerErrorEvent> = _errorEvent

    private val _isDuplicateScanRunning = MutableStateFlow(false)
    val isDuplicateScanRunning: StateFlow<Boolean> = _isDuplicateScanRunning

    private val _scanProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val scanProgress: StateFlow<Pair<Int, Int>?> = _scanProgress

    private val _detectionMethod = MutableStateFlow(DuplicateRetentionManager.getDetectionMethod(app))
    val detectionMethod: StateFlow<DuplicateDetectionMethod> = _detectionMethod

    private val _minSizeBytes = MutableStateFlow(DuplicateRetentionManager.getMinSizeBytes(app))
    val minSizeBytes: StateFlow<Long> = _minSizeBytes

    private val _isReindexing = MutableStateFlow(false)
    val isReindexing: StateFlow<Boolean> = _isReindexing

    private var currentStorageId: String = ""
    private var currentStoragePath: File? = null
    private var currentIsIndexed: Boolean = false
    private var duplicateScanJob: Job? = null
    private var analyzeJob: Job? = null
    private var reindexJob: Job? = null

    /**
     * Kick off analysis for [storageId] / [storagePath].
     * If [isIndexed] is false, falls back to the filesystem-walk overview.
     */
    fun analyze(storageId: String, storagePath: File, isIndexed: Boolean) {
        currentStorageId = storageId
        currentStoragePath = storagePath
        currentIsIndexed = isIndexed

        analyzeJob?.cancel()
        duplicateScanJob?.cancel()

        val job = viewModelScope.launch {
            _isLoading.value = true
            try {
                if (isIndexed) {
                    var currentReport = withContext(Dispatchers.IO) {
                        engine.createEmptyReport(storageId, storagePath)
                    }
                    _report.value = currentReport

                    val cats = withContext(Dispatchers.IO) {
                        engine.getCategories(storageId, currentReport.usedBytes)
                    }
                    currentReport = currentReport.copy(categoryBreakdown = cats)
                    _report.value = currentReport

                    val folders = withContext(Dispatchers.IO) { engine.getTopFolders(storageId) }
                    val apps = withContext(Dispatchers.IO) { engine.getAppUsage(storageId) }
                    currentReport = currentReport.copy(topFolders = folders, appUsage = apps)
                    _report.value = currentReport

                    val large = withContext(Dispatchers.IO) { engine.getLargeFiles(storageId) }
                    val junk = withContext(Dispatchers.IO) { engine.getJunk(storageId) }
                    val old = withContext(Dispatchers.IO) { engine.getOldFiles(storageId) }
                    val incomplete = withContext(Dispatchers.IO) { engine.getIncompleteDownloads(large) }
                    currentReport = currentReport.copy(
                        largeFiles = large,
                        junkReport = junk,
                        oldFiles = old,
                        incompleteFiles = incomplete
                    )
                    _report.value = currentReport

                    rescanDuplicatesOnly()
                } else {
                    val result = withContext(Dispatchers.IO) {
                        engine.runForNonIndexed(storagePath)
                    }
                    _report.value = result
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _errorEvent.tryEmit(AnalyzerErrorEvent(e.message ?: "Analysis failed", isReindex = false))
            } finally {
                if (analyzeJob === coroutineContext[Job]) {
                    _isLoading.value = false
                }
            }
        }
        analyzeJob = job
    }

    fun setDetectionMethod(method: DuplicateDetectionMethod) {
        if (_detectionMethod.value == method) return
        _detectionMethod.value = method
        DuplicateRetentionManager.saveDetectionMethod(getApplication(), method)
        if (currentIsIndexed && currentStorageId.isNotEmpty()) {
            rescanDuplicatesOnly()
        }
    }

    fun setMinSizeBytes(bytes: Long) {
        val clamped = bytes.coerceAtLeast(0L)
        _minSizeBytes.value = clamped
        DuplicateRetentionManager.saveMinSizeBytes(getApplication(), clamped)
    }

    fun rescanDuplicatesOnly() {
        val storageId = currentStorageId
        if (storageId.isEmpty() || !currentIsIndexed) return
        duplicateScanJob?.cancel()
        val job = viewModelScope.launch {
            _isDuplicateScanRunning.value = true
            _scanProgress.value = null
            try {
                val method = _detectionMethod.value
                val dups = withContext(Dispatchers.IO) {
                    engine.getDuplicateGroupsReport(storageId, method) { current, total ->
                        _scanProgress.value = current to total
                    }
                }
                val current = _report.value
                if (current != null) {
                    val recs = engine.getRecommendations(dups, current.largeFiles, current.oldFiles, current.junkReport)
                    _report.value = current.copy(duplicateGroups = dups, recommendations = recs)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _errorEvent.tryEmit(AnalyzerErrorEvent(e.message ?: "Duplicate scan failed", isReindex = false))
            } finally {
                if (duplicateScanJob === coroutineContext[Job]) {
                    _isDuplicateScanRunning.value = false
                    _scanProgress.value = null
                }
            }
        }
        duplicateScanJob = job
    }

    fun cancelDuplicateScan() {
        duplicateScanJob?.cancel()
        _isDuplicateScanRunning.value = false
        _scanProgress.value = null
    }

    fun pruneDeletedDuplicateFiles(deletedPaths: Set<String>) {
        if (deletedPaths.isEmpty()) return
        val current = _report.value ?: return
        val updatedGroups = current.duplicateGroups.mapNotNull { g ->
            val remaining = g.files.filter { it.path !in deletedPaths }
            if (remaining.size < 2) {
                null
            } else {
                val wasted = remaining.sumOf { it.size } - remaining.minOf { it.size }
                g.copy(files = remaining, wastedBytes = wasted)
            }
        }
        val recs = engine.getRecommendations(updatedGroups, current.largeFiles, current.oldFiles, current.junkReport)
        _report.value = current.copy(duplicateGroups = updatedGroups, recommendations = recs)
    }

    fun reindexAndAnalyze(
        storageId: String,
        storagePath: File,
        storageType: String,
        onComplete: (success: Boolean) -> Unit
    ) {
        if (_isReindexing.value) return
        analyzeJob?.cancel()
        duplicateScanJob?.cancel()
        reindexJob?.cancel()
        val job = viewModelScope.launch {
            _isReindexing.value = true
            var success = false
            try {
                withContext(Dispatchers.IO) {
                    val repo = UfmApplication.indexingRepository
                    repo.clearIndexForStorage(storageId)
                    FileIndexingService.getInstance(getApplication())
                        .firstTimeFullIndex(storageId, storagePath.absolutePath, storageType)
                    repo.markStorageAsFullyIndexed(storageId)
                }
                success = true
                analyze(storageId, storagePath, isIndexed = true)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _errorEvent.tryEmit(AnalyzerErrorEvent(e.message ?: "Re-indexing failed", isReindex = true))
            } finally {
                if (reindexJob === coroutineContext[Job]) {
                    _isReindexing.value = false
                }
                onComplete(success)
            }
        }
        reindexJob = job
    }

    /** Clear the current report (e.g. when the user switches drives). */
    fun clearReport() {
        analyzeJob?.cancel()
        duplicateScanJob?.cancel()
        _report.value = null
        _isDuplicateScanRunning.value = false
        _scanProgress.value = null
    }
}
