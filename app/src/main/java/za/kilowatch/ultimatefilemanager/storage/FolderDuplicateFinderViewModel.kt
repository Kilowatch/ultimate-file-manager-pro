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
import za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.DuplicateDetectionMethod

/**
 * ViewModel for [FolderDuplicateFinderActivity].
 * Manages state flow for folder duplicate analysis surviving configuration changes.
 */
class FolderDuplicateFinderViewModel(app: Application) : AndroidViewModel(app) {

    private val engine = StorageAnalyzerEngine(za.kilowatch.ultimatefilemanager.settings.LocaleHelper.applyTo(app))

    private var currentStorageId: String = ""
    private var currentFolderPath: String = ""
    private var scanJob: Job? = null

    private val _scope = MutableStateFlow(StorageAnalyzerEngine.DuplicateScope.THIS_FOLDER_ONLY)
    val scope: StateFlow<StorageAnalyzerEngine.DuplicateScope> = _scope

    private val _detectionMethod = MutableStateFlow(DuplicateRetentionManager.getDetectionMethod(app))
    val detectionMethod: StateFlow<DuplicateDetectionMethod> = _detectionMethod

    private val _minSizeBytes = MutableStateFlow(DuplicateRetentionManager.getMinSizeBytes(app))
    val minSizeBytes: StateFlow<Long> = _minSizeBytes

    private val _duplicateGroups = MutableStateFlow<List<DuplicateGroup>?>(null)
    val duplicateGroups: StateFlow<List<DuplicateGroup>?> = _duplicateGroups

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val _isScanRunning = MutableStateFlow(false)
    val isScanRunning: StateFlow<Boolean> = _isScanRunning

    private val _scanProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val scanProgress: StateFlow<Pair<Int, Int>?> = _scanProgress

    private val _errorEvent = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errorEvent: SharedFlow<String> = _errorEvent

    fun scanFolder(storageId: String, folderPath: String, reindexFirst: Boolean = true) {
        currentStorageId = storageId
        currentFolderPath = folderPath

        scanJob?.cancel()
        val job = viewModelScope.launch {
            _isLoading.value = true
            _isScanRunning.value = true
            _scanProgress.value = null
            try {
                val method = _detectionMethod.value
                val scopeVal = _scope.value
                val dups = withContext(Dispatchers.IO) {
                    if (reindexFirst) {
                        try {
                            val (_, storageType, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(folderPath)
                            za.kilowatch.ultimatefilemanager.UfmApplication.indexingRepository.reindexFolder(folderPath, storageId, storageType, recursive = true)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            za.kilowatch.ultimatefilemanager.util.GoRoLog.w("FolderDuplicateFinderViewModel", "Pre-scan reindex failed: ${e.message}")
                        }
                    }
                    engine.getDuplicateGroupsReportForFolder(storageId, folderPath, scopeVal, method) { current, total ->
                        _scanProgress.value = current to total
                    }
                }
                _duplicateGroups.value = dups
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _errorEvent.tryEmit(e.message ?: "Scan failed")
                _duplicateGroups.value = emptyList()
            } finally {
                if (scanJob === coroutineContext[Job]) {
                    _isScanRunning.value = false
                    _isLoading.value = false
                    _scanProgress.value = null
                }
            }
        }
        scanJob = job
    }

    fun setScope(newScope: StorageAnalyzerEngine.DuplicateScope) {
        if (_scope.value == newScope) return
        _scope.value = newScope
        if (currentFolderPath.isNotEmpty()) {
            scanFolder(currentStorageId, currentFolderPath, reindexFirst = false)
        }
    }

    fun setDetectionMethod(method: DuplicateDetectionMethod) {
        if (_detectionMethod.value == method) return
        _detectionMethod.value = method
        DuplicateRetentionManager.saveDetectionMethod(getApplication(), method)
        if (currentFolderPath.isNotEmpty()) {
            scanFolder(currentStorageId, currentFolderPath, reindexFirst = false)
        }
    }

    fun setMinSizeBytes(bytes: Long) {
        val clamped = bytes.coerceAtLeast(0L)
        _minSizeBytes.value = clamped
        DuplicateRetentionManager.saveMinSizeBytes(getApplication(), clamped)
    }

    fun cancelScan() {
        scanJob?.cancel()
        _isScanRunning.value = false
        _isLoading.value = false
        _scanProgress.value = null
    }
}
