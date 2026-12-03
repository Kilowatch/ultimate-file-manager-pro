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
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.settings.EmptyFolderCleanerPreferenceManager

/**
 * ViewModel for [EmptyFolderCleanerActivity].
 * Survives configuration changes, manages cancellable scan/delete jobs, smart parent/child
 * checkbox selection sync, persisted toggle preferences, and post-delete search index sync.
 */
class EmptyFolderCleanerViewModel(app: Application) : AndroidViewModel(app) {

    sealed class UiState {
        object Idle : UiState()
        data class Scanning(val progress: ScanProgress) : UiState()
        data class Results(
            val candidates: List<EmptyFolderCandidate>,
            val selectedPaths: Set<String>
        ) : UiState()
        data class Deleting(val completed: Int, val total: Int) : UiState()
        data class Error(val message: String) : UiState()
    }

    private val engine = EmptyFolderCleanerEngine(AndroidDirectoryAccessor(app))
    private val indexingRepo by lazy { IndexingRepository.getInstance(app) }

    private val _uiState = MutableStateFlow<UiState>(UiState.Idle)
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val _includeNomediaOnly = MutableStateFlow(
        EmptyFolderCleanerPreferenceManager.isIncludeNomediaOnly(app)
    )
    val includeNomediaOnly: StateFlow<Boolean> = _includeNomediaOnly.asStateFlow()

    private val _protectStandardFolders = MutableStateFlow(
        EmptyFolderCleanerPreferenceManager.isProtectStandardFolders(app)
    )
    val protectStandardFolders: StateFlow<Boolean> = _protectStandardFolders.asStateFlow()

    private val _deleteEvents = MutableSharedFlow<DeleteResult>(extraBufferCapacity = 1)
    val deleteEvents: SharedFlow<DeleteResult> = _deleteEvents.asSharedFlow()

    private val _hasDeletedAny = MutableStateFlow(false)
    val hasDeletedAny: StateFlow<Boolean> = _hasDeletedAny.asStateFlow()

    private var scanJob: Job? = null
    private var deleteJob: Job? = null

    private var lastRootPath: String = ""
    val currentRootPath: String get() = lastRootPath
    private var lastVolumeRootPath: String = ""
    private var lastIsVolumeRoot: Boolean = true

    fun startScan(rootPath: String, volumeRootPath: String, isVolumeRoot: Boolean) {
        if (rootPath.isBlank()) return
        lastRootPath = rootPath
        lastVolumeRootPath = volumeRootPath
        lastIsVolumeRoot = isVolumeRoot

        scanJob?.cancel()
        deleteJob?.cancel()

        val options = ScanOptions(
            includeNomediaOnly = _includeNomediaOnly.value,
            protectStandardFolders = _protectStandardFolders.value,
            isVolumeRoot = isVolumeRoot,
            volumeRootPath = volumeRootPath
        )

        scanJob = viewModelScope.launch {
            _uiState.value = UiState.Scanning(ScanProgress(0, 0, rootPath))
            try {
                val candidates = withContext(Dispatchers.IO) {
                    engine.scan(rootPath, options) { progress ->
                        _uiState.value = UiState.Scanning(progress)
                    }
                }
                val initialSelected = candidates.map { EmptyFolderCleanerEngine.normalizePath(it.path) }.toSet()
                _uiState.value = UiState.Results(candidates, initialSelected)
            } catch (_: CancellationException) {
                if (_uiState.value is UiState.Scanning) {
                    _uiState.value = UiState.Idle
                }
            } catch (e: Exception) {
                _uiState.value = UiState.Error(e.message ?: "Scan failed")
            }
        }
    }

    fun rescan() {
        if (lastRootPath.isNotEmpty()) {
            startScan(lastRootPath, lastVolumeRootPath, lastIsVolumeRoot)
        }
    }

    fun cancelScan() {
        scanJob?.cancel()
        scanJob = null
        if (_uiState.value is UiState.Scanning) {
            _uiState.value = UiState.Idle
        }
    }

    fun setIncludeNomediaOnly(enabled: Boolean) {
        if (_includeNomediaOnly.value == enabled) return
        _includeNomediaOnly.value = enabled
        EmptyFolderCleanerPreferenceManager.setIncludeNomediaOnly(getApplication(), enabled)
        if (lastRootPath.isNotEmpty() && _uiState.value !is UiState.Deleting) {
            rescan()
        }
    }

    fun setProtectStandardFolders(enabled: Boolean) {
        if (_protectStandardFolders.value == enabled) return
        _protectStandardFolders.value = enabled
        EmptyFolderCleanerPreferenceManager.setProtectStandardFolders(getApplication(), enabled)
        if (lastRootPath.isNotEmpty() && _uiState.value !is UiState.Deleting) {
            rescan()
        }
    }

    fun toggleCandidate(path: String) {
        val current = _uiState.value as? UiState.Results ?: return
        val updated = EmptyFolderCleanerEngine.applySelectionToggle(
            candidates = current.candidates,
            currentSelected = current.selectedPaths,
            toggledPath = path
        )
        _uiState.value = current.copy(selectedPaths = updated)
    }

    fun selectAll() {
        val current = _uiState.value as? UiState.Results ?: return
        val all = current.candidates.map { EmptyFolderCleanerEngine.normalizePath(it.path) }.toSet()
        _uiState.value = current.copy(selectedPaths = all)
    }

    fun deselectAll() {
        val current = _uiState.value as? UiState.Results ?: return
        _uiState.value = current.copy(selectedPaths = emptySet())
    }

    fun getSelectedCandidates(): List<EmptyFolderCandidate> {
        val current = _uiState.value as? UiState.Results ?: return emptyList()
        return current.candidates.filter {
            EmptyFolderCleanerEngine.normalizePath(it.path) in current.selectedPaths
        }
    }

    fun deleteSelected() {
        val current = _uiState.value as? UiState.Results ?: return
        val toDelete = getSelectedCandidates()
        if (toDelete.isEmpty()) return

        deleteJob?.cancel()
        deleteJob = viewModelScope.launch {
            _uiState.value = UiState.Deleting(0, toDelete.size)
            try {
                val result = withContext(Dispatchers.IO) {
                    engine.deleteSelected(
                        selectedCandidates = toDelete,
                        includeNomediaOnly = _includeNomediaOnly.value
                    ) { completed, total ->
                        _uiState.value = UiState.Deleting(completed, total)
                    }
                }

                if (result.deletedFolders.isNotEmpty()) {
                    _hasDeletedAny.value = true
                    indexingRepo.notifyPathsDeleted(result.deletedFolders)
                    val appCtx = getApplication<Application>()
                    result.deletedFolders.forEach { deletedPath ->
                        za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager.onFolderDeleted(
                            appCtx,
                            za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRuleResolver.SCOPE_LOCAL,
                            deletedPath
                        )
                    }
                }

                _deleteEvents.tryEmit(result)

                // Refresh remaining list cleanly
                val deletedSet = result.deletedFolders.map { EmptyFolderCleanerEngine.normalizePath(it) }.toSet()
                val remaining = current.candidates.filter {
                    EmptyFolderCleanerEngine.normalizePath(it.path) !in deletedSet
                }
                val remainingSelected = current.selectedPaths.filter { it !in deletedSet }.toSet()
                _uiState.value = UiState.Results(remaining, remainingSelected)
            } catch (_: CancellationException) {
                rescan()
            } catch (e: Exception) {
                _uiState.value = UiState.Error(e.message ?: "Delete failed")
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        scanJob?.cancel()
        deleteJob?.cancel()
    }
}
