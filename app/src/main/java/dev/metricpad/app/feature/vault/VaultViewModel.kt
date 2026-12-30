package dev.metricpad.app.feature.vault

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.metricpad.app.core.media.AndroidImportSourceReader
import dev.metricpad.app.core.media.ImportBatchSummary
import dev.metricpad.app.core.media.ImportProgress
import dev.metricpad.app.core.media.OriginalDeletionHelper
import dev.metricpad.app.core.media.ThumbnailCache
import dev.metricpad.app.core.media.VaultExporter
import dev.metricpad.app.core.media.VaultImportEngine
import dev.metricpad.app.core.storage.DuplicatePassphraseException
import dev.metricpad.app.core.storage.MediaKind
import dev.metricpad.app.core.storage.VaultFolder
import dev.metricpad.app.core.storage.VaultItem
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.core.storage.VaultSessionState
import dev.metricpad.app.core.storage.VaultSlotRole
import dev.metricpad.app.feature.disguise.TriggerConfig
import dev.metricpad.app.feature.disguise.data.TriggerPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface VaultFilter {
    data object All : VaultFilter
    data object Photos : VaultFilter
    data object Videos : VaultFilter
    data object Audio : VaultFilter
    data object Documents : VaultFilter
    data object Favorites : VaultFilter
    data class Folder(val folderId: String) : VaultFilter
}

data class VaultUiState(
    val isUnlocked: Boolean = false,
    val role: VaultSlotRole? = null,
    val hasSecondarySlot: Boolean = false,
    val folders: List<VaultFolder> = emptyList(),
    val allItems: List<VaultItem> = emptyList(),
    val visibleItems: List<VaultItem> = emptyList(),
    val activeFilter: VaultFilter = VaultFilter.All,
    val isGridView: Boolean = true,
    val isSearchOpen: Boolean = false,
    val searchQuery: String = "",
    val selectedIds: Set<String> = emptySet(),
    val importProgress: ImportProgress? = null,
    val importSummary: ImportBatchSummary? = null,
    val exportProgress: Pair<Int, Int>? = null
) {
    val isMultiSelect: Boolean get() = selectedIds.isNotEmpty()
    val isPrimary: Boolean get() = role == VaultSlotRole.PRIMARY
}

sealed interface VaultEvent {
    data class Message(val text: String) : VaultEvent
    data class LaunchMediaStoreDelete(
        val intentSender: IntentSender,
        val pendingCount: Int,
        val priorDeletedSaf: Int,
        val priorUndeletable: Int
    ) : VaultEvent
}

private data class LocalVaultControls(
    val activeFilter: VaultFilter = VaultFilter.All,
    val isGridView: Boolean = true,
    val isSearchOpen: Boolean = false,
    val searchQuery: String = "",
    val selectedIds: Set<String> = emptySet(),
    val importProgress: ImportProgress? = null,
    val importSummary: ImportBatchSummary? = null,
    val exportProgress: Pair<Int, Int>? = null
)

class VaultViewModel(
    private val appContext: Context,
    private val sessionManager: VaultSessionManager,
    val thumbnailCache: ThumbnailCache,
    private val importEngine: VaultImportEngine,
    private val sourceReader: AndroidImportSourceReader,
    private val exporter: VaultExporter,
    private val triggerPrefsRepo: TriggerPreferencesRepository
) : ViewModel() {

    private val controls = MutableStateFlow(LocalVaultControls())
    private val _events = MutableSharedFlow<VaultEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<VaultEvent> = _events.asSharedFlow()

    val triggerConfig: StateFlow<TriggerConfig> = triggerPrefsRepo.triggerConfig
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TriggerConfig())

    private var importJob: Job? = null

    val uiState: StateFlow<VaultUiState> = combine(
        sessionManager.sessionState,
        controls
    ) { session, ctrl ->
        when (session) {
            is VaultSessionState.Locked -> VaultUiState(isUnlocked = false)
            is VaultSessionState.Unlocked -> {
                // If active folder was removed, gracefully fall back to All.
                val effectiveFilter = if (
                    ctrl.activeFilter is VaultFilter.Folder &&
                    session.folders.none { it.id == ctrl.activeFilter.folderId }
                ) {
                    VaultFilter.All
                } else {
                    ctrl.activeFilter
                }

                val filtered = filterItems(
                    items = session.items,
                    filter = effectiveFilter,
                    query = ctrl.searchQuery
                )
                val validSelected = ctrl.selectedIds.intersect(session.items.map { it.id }.toSet())

                VaultUiState(
                    isUnlocked = true,
                    role = session.role,
                    hasSecondarySlot = session.hasSecondarySlot,
                    folders = session.folders,
                    allItems = session.items,
                    visibleItems = filtered,
                    activeFilter = effectiveFilter,
                    isGridView = ctrl.isGridView,
                    isSearchOpen = ctrl.isSearchOpen,
                    searchQuery = ctrl.searchQuery,
                    selectedIds = validSelected,
                    importProgress = ctrl.importProgress,
                    importSummary = ctrl.importSummary,
                    exportProgress = ctrl.exportProgress
                )
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), VaultUiState())

    init {
        viewModelScope.launch {
            sessionManager.sessionState.collect { state ->
                if (state is VaultSessionState.Locked) {
                    importJob?.cancel()
                    importJob = null
                    controls.value = LocalVaultControls()
                }
            }
        }
    }

    fun selectFilter(filter: VaultFilter) {
        controls.update { it.copy(activeFilter = filter, selectedIds = emptySet()) }
    }

    fun toggleGridView() {
        controls.update { it.copy(isGridView = !it.isGridView) }
    }

    fun toggleSearch() {
        controls.update { state ->
            if (state.isSearchOpen) {
                state.copy(isSearchOpen = false, searchQuery = "")
            } else {
                state.copy(isSearchOpen = true)
            }
        }
    }

    fun updateSearchQuery(query: String) {
        controls.update { it.copy(searchQuery = query) }
    }

    fun toggleSelection(itemId: String) {
        controls.update { state ->
            val next = if (itemId in state.selectedIds) {
                state.selectedIds - itemId
            } else {
                state.selectedIds + itemId
            }
            state.copy(selectedIds = next)
        }
    }

    fun selectAllVisible() {
        val visibleIds = uiState.value.visibleItems.map { it.id }.toSet()
        controls.update { it.copy(selectedIds = visibleIds) }
    }

    fun clearSelection() {
        controls.update { it.copy(selectedIds = emptySet()) }
    }

    fun createFolder(name: String) {
        viewModelScope.launch {
            try {
                sessionManager.createFolder(name)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                // Ignore if locked or invalid state.
            }
        }
    }

    fun renameFolder(folderId: String, newName: String) {
        viewModelScope.launch {
            try {
                sessionManager.renameFolder(folderId, newName)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                // Ignore if locked or missing.
            }
        }
    }

    fun deleteFolder(folderId: String) {
        viewModelScope.launch {
            try {
                sessionManager.deleteFolder(folderId)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                // Ignore if locked.
            }
        }
    }

    fun setFavorite(itemIds: Set<String>, favorite: Boolean) {
        viewModelScope.launch {
            try {
                sessionManager.setFavorite(itemIds, favorite)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                // Ignore if locked.
            }
            clearSelection()
        }
    }

    fun moveItemsToFolder(itemIds: Set<String>, targetFolderId: String?) {
        viewModelScope.launch {
            try {
                sessionManager.moveItemsToFolder(itemIds, targetFolderId)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                // Ignore if locked.
            }
            clearSelection()
        }
    }

    fun deleteItemsPermanently(itemIds: Set<String>, doneMessage: String) {
        viewModelScope.launch {
            try {
                sessionManager.deleteItemsPermanently(
                    itemIds = itemIds,
                    onThumbnailEvict = thumbnailCache::evict
                )
                clearSelection()
                _events.emit(VaultEvent.Message(doneMessage))
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                // Ignore if locked mid-operation.
            }
        }
    }

    fun startImport(uris: List<Uri>) {
        if (uris.isEmpty() || importJob?.isActive == true) return
        val currentFolderId = (uiState.value.activeFilter as? VaultFilter.Folder)?.folderId
        val sourceIds = uris.map { it.toString() }

        importJob = viewModelScope.launch {
            try {
                val summary = importEngine.importBatch(
                    sourceIds = sourceIds,
                    sourceReader = sourceReader,
                    targetFolderId = currentFolderId,
                    onProgress = { progress ->
                        controls.update { it.copy(importProgress = progress) }
                    }
                )
                controls.update { it.copy(importProgress = null, importSummary = summary) }
            } catch (c: CancellationException) {
                controls.update { state ->
                    state.copy(
                        importProgress = null,
                        importSummary = ImportBatchSummary(
                            succeeded = emptyList(),
                            failed = emptyList(),
                            cancelled = true
                        )
                    )
                }
                throw c
            }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
    }

    fun dismissImportSummary() {
        controls.update { it.copy(importSummary = null) }
    }

    fun requestDeleteVerifiedOriginals(
        verifiedSourceIds: List<String>,
        allRemovedText: String,
        partialFormat: (Int) -> String
    ) {
        if (verifiedSourceIds.isEmpty()) return
        dismissImportSummary()
        viewModelScope.launch {
            val plan = OriginalDeletionHelper.prepareAndDeleteSafOriginals(appContext, verifiedSourceIds)
            val sender = plan.mediaStoreDeleteSender
            if (sender != null) {
                _events.emit(
                    VaultEvent.LaunchMediaStoreDelete(
                        intentSender = sender,
                        pendingCount = plan.mediaStorePendingCount,
                        priorDeletedSaf = plan.deletedViaSafCount,
                        priorUndeletable = plan.undeletableCount
                    )
                )
            } else {
                val message = if (plan.undeletableCount > 0) {
                    partialFormat(plan.undeletableCount)
                } else {
                    allRemovedText
                }
                _events.emit(VaultEvent.Message(message))
            }
        }
    }

    fun onMediaStoreDeleteResult(
        approved: Boolean,
        pendingCount: Int,
        priorUndeletable: Int,
        allRemovedText: String,
        partialFormat: (Int) -> String
    ) {
        viewModelScope.launch {
            val remainingUndeleted = priorUndeletable + if (approved) 0 else pendingCount
            val msg = if (remainingUndeleted > 0) partialFormat(remainingUndeleted) else allRemovedText
            _events.emit(VaultEvent.Message(msg))
        }
    }

    fun exportSingleItem(
        item: VaultItem,
        destinationUri: Uri,
        successMessage: String,
        failureMessage: String
    ) {
        viewModelScope.launch {
            controls.update { it.copy(exportProgress = 0 to 1) }
            val result = exporter.exportSingleItem(item, destinationUri)
            controls.update { it.copy(exportProgress = null) }
            _events.emit(
                VaultEvent.Message(if (result.isSuccess) successMessage else failureMessage)
            )
        }
    }

    fun exportSelectedItems(
        items: List<VaultItem>,
        treeUri: Uri,
        resultFormat: (exported: Int, failed: Int) -> String
    ) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            controls.update { it.copy(exportProgress = 0 to items.size) }
            val result = exporter.exportMultipleItems(items, treeUri) { done, total ->
                controls.update { it.copy(exportProgress = done to total) }
            }
            controls.update { it.copy(exportProgress = null) }
            clearSelection()
            _events.emit(VaultEvent.Message(resultFormat(result.exportedCount, result.failedCount)))
        }
    }

    fun createSecondarySpace(
        passphrase: CharArray,
        successMessage: String,
        onComplete: (Result<Unit>) -> Unit
    ) {
        viewModelScope.launch {
            val result = sessionManager.createSecondaryVault(passphrase)
            if (result.isSuccess) {
                _events.emit(VaultEvent.Message(successMessage))
            }
            onComplete(result)
        }
    }

    fun updateTriggerConfig(config: TriggerConfig, savedMessage: String) {
        viewModelScope.launch {
            triggerPrefsRepo.saveConfig(config)
            _events.emit(VaultEvent.Message(savedMessage))
        }
    }

    fun lockVault() {
        importJob?.cancel()
        sessionManager.lock()
    }

    fun isDuplicatePassphraseError(error: Throwable?): Boolean =
        error is DuplicatePassphraseException

    private fun filterItems(
        items: List<VaultItem>,
        filter: VaultFilter,
        query: String
    ): List<VaultItem> {
        val byCategory = when (filter) {
            VaultFilter.All -> items
            VaultFilter.Photos -> items.filter { it.meta.mediaKind == MediaKind.PHOTO }
            VaultFilter.Videos -> items.filter { it.meta.mediaKind == MediaKind.VIDEO }
            VaultFilter.Audio -> items.filter { it.meta.mediaKind == MediaKind.AUDIO }
            VaultFilter.Documents -> items.filter { it.meta.mediaKind == MediaKind.DOCUMENT }
            VaultFilter.Favorites -> items.filter { it.meta.isFavorite }
            is VaultFilter.Folder -> items.filter { it.meta.folderId == filter.folderId }
        }
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return byCategory
        return byCategory.filter {
            it.meta.originalName.contains(trimmedQuery, ignoreCase = true)
        }
    }

    companion object {
        fun factory(
            appContext: Context,
            sessionManager: VaultSessionManager,
            thumbnailCache: ThumbnailCache,
            importEngine: VaultImportEngine,
            sourceReader: AndroidImportSourceReader,
            exporter: VaultExporter,
            triggerPrefsRepo: TriggerPreferencesRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return VaultViewModel(
                    appContext = appContext,
                    sessionManager = sessionManager,
                    thumbnailCache = thumbnailCache,
                    importEngine = importEngine,
                    sourceReader = sourceReader,
                    exporter = exporter,
                    triggerPrefsRepo = triggerPrefsRepo
                ) as T
            }
        }
    }
}
