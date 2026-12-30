package dev.metricpad.app.feature.vault.notes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.metricpad.app.core.storage.NoteMeta
import dev.metricpad.app.core.storage.VaultNote
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.core.storage.VaultSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NotesUiState(
    val isUnlocked: Boolean = false,
    val allNotes: List<VaultNote> = emptyList(),
    val pinnedNotes: List<VaultNote> = emptyList(),
    val otherNotes: List<VaultNote> = emptyList(),
    val isSearchOpen: Boolean = false,
    val searchQuery: String = "",
    val selectedIds: Set<String> = emptySet()
) {
    val isMultiSelect: Boolean get() = selectedIds.isNotEmpty()
}

private data class LocalNotesControls(
    val isSearchOpen: Boolean = false,
    val searchQuery: String = "",
    val selectedIds: Set<String> = emptySet()
)

class NotesViewModel(
    private val sessionManager: VaultSessionManager,
    private val appScope: CoroutineScope
) : ViewModel() {

    private val controls = MutableStateFlow(LocalNotesControls())

    val uiState: StateFlow<NotesUiState> = combine(
        sessionManager.sessionState,
        controls
    ) { session, ctrl ->
        when (session) {
            is VaultSessionState.Locked -> NotesUiState(isUnlocked = false)
            is VaultSessionState.Unlocked -> {
                val query = ctrl.searchQuery.trim()
                val filtered = if (query.isEmpty()) {
                    session.notes
                } else {
                    session.notes.filter { note -> matchesQuery(note, query) }
                }
                val validSelected = ctrl.selectedIds.intersect(session.notes.map { it.id }.toSet())
                NotesUiState(
                    isUnlocked = true,
                    allNotes = session.notes,
                    pinnedNotes = filtered.filter { it.meta.isPinned },
                    otherNotes = filtered.filterNot { it.meta.isPinned },
                    isSearchOpen = ctrl.isSearchOpen,
                    searchQuery = ctrl.searchQuery,
                    selectedIds = validSelected
                )
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NotesUiState())

    init {
        viewModelScope.launch {
            sessionManager.sessionState.collect { state ->
                if (state is VaultSessionState.Locked) {
                    controls.value = LocalNotesControls()
                }
            }
        }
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

    fun toggleSelection(noteId: String) {
        controls.update { state ->
            val next = if (noteId in state.selectedIds) {
                state.selectedIds - noteId
            } else {
                state.selectedIds + noteId
            }
            state.copy(selectedIds = next)
        }
    }

    fun clearSelection() {
        controls.update { it.copy(selectedIds = emptySet()) }
    }

    suspend fun saveNote(noteId: String?, meta: NoteMeta): VaultNote? {
        return try {
            sessionManager.saveNote(noteId, meta)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Encrypts a dirty note synchronously before the active DEK is wiped on lock, then writes
     * the already-encrypted [VaultNoteEntity] asynchronously on [appScope].
     */
    fun flushDirtyNoteBeforeLock(noteId: String, meta: NoteMeta) {
        val encrypted = sessionManager.encryptNoteForPreLockFlush(noteId, meta) ?: return
        appScope.launch {
            try {
                sessionManager.persistEncryptedNoteEntity(encrypted)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (_: Throwable) {
                // Best-effort pre-lock flush; vault is already locked.
            }
        }
    }

    fun setPinned(noteIds: Set<String>, isPinned: Boolean) {
        viewModelScope.launch {
            try {
                sessionManager.setNotesPinned(noteIds, isPinned)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (_: Throwable) {
                // Ignore if locked mid-operation.
            }
            clearSelection()
        }
    }

    fun deleteNotes(noteIds: Set<String>) {
        viewModelScope.launch {
            try {
                sessionManager.deleteNotes(noteIds)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (_: Throwable) {
                // Ignore if locked mid-operation.
            }
            clearSelection()
        }
    }

    fun lockVault() {
        sessionManager.lock()
    }

    private fun matchesQuery(note: VaultNote, query: String): Boolean {
        val meta = note.meta
        if (meta.title.contains(query, ignoreCase = true)) return true
        if (meta.body.contains(query, ignoreCase = true)) return true
        return meta.checklistItems.any { it.text.contains(query, ignoreCase = true) }
    }

    companion object {
        fun factory(
            sessionManager: VaultSessionManager,
            appScope: CoroutineScope
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return NotesViewModel(sessionManager, appScope) as T
            }
        }
    }
}
