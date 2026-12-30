package dev.metricpad.app.core.storage

import dev.metricpad.app.core.storage.db.VaultFolderEntity
import dev.metricpad.app.core.storage.db.VaultItemEntity
import dev.metricpad.app.core.storage.db.VaultNoteEntity
import dev.metricpad.app.core.storage.db.VaultSlotEntity
import dev.metricpad.app.core.storage.db.VaultStoreGateway
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Deterministic in-memory [VaultStoreGateway] for pure-JVM unit tests.
 */
class InMemoryVaultStoreGateway(
    var failNextItemInsert: Boolean = false
) : VaultStoreGateway {
    private val slots = LinkedHashMap<String, VaultSlotEntity>()
    private val folders = LinkedHashMap<String, VaultFolderEntity>()
    private val items = LinkedHashMap<String, VaultItemEntity>()
    private val notes = LinkedHashMap<String, VaultNoteEntity>()
    private val slotCountFlow = MutableStateFlow(0)

    override fun observeSlotCount(): Flow<Int> = slotCountFlow.asStateFlow()

    override suspend fun getAllSlots(): List<VaultSlotEntity> = slots.values.toList()

    override suspend fun insertSlot(slot: VaultSlotEntity) {
        check(slot.slotId !in slots) { "Duplicate slot ${slot.slotId}" }
        slots[slot.slotId] = slot
        slotCountFlow.value = slots.size
    }

    override suspend fun updateSlot(slot: VaultSlotEntity) {
        slots[slot.slotId] = slot
    }

    override suspend fun deleteSlot(slotId: String) {
        slots.remove(slotId)
        folders.values.removeAll { it.slotId == slotId }
        items.values.removeAll { it.slotId == slotId }
        notes.values.removeAll { it.slotId == slotId }
        slotCountFlow.value = slots.size
    }

    override suspend fun getFoldersForSlot(slotId: String): List<VaultFolderEntity> =
        folders.values.filter { it.slotId == slotId }

    override suspend fun insertFolder(folder: VaultFolderEntity) {
        require(folder.slotId in slots) { "Missing FK slot ${folder.slotId}" }
        folders[folder.id] = folder
    }

    override suspend fun updateFolder(folder: VaultFolderEntity) {
        folders[folder.id] = folder
    }

    override suspend fun deleteFolder(slotId: String, folderId: String) {
        val current = folders[folderId]
        if (current != null && current.slotId == slotId) {
            folders.remove(folderId)
        }
    }

    override suspend fun getItemsForSlot(slotId: String): List<VaultItemEntity> =
        items.values.filter { it.slotId == slotId }

    override suspend fun insertItem(item: VaultItemEntity) {
        if (failNextItemInsert) {
            failNextItemInsert = false
            throw RuntimeException("Simulated DB write failure")
        }
        require(item.slotId in slots) { "Missing FK slot ${item.slotId}" }
        items[item.id] = item
    }

    override suspend fun updateItems(items: List<VaultItemEntity>) {
        items.forEach { this.items[it.id] = it }
    }

    override suspend fun deleteItems(slotId: String, ids: List<String>) {
        ids.forEach { id ->
            val existing = items[id]
            if (existing != null && existing.slotId == slotId) {
                items.remove(id)
            }
        }
    }

    override suspend fun getNotesForSlot(slotId: String): List<VaultNoteEntity> =
        notes.values.filter { it.slotId == slotId }

    override suspend fun upsertNote(note: VaultNoteEntity) {
        require(note.slotId in slots) { "Missing FK slot ${note.slotId}" }
        notes[note.id] = note
    }

    override suspend fun updateNotes(notes: List<VaultNoteEntity>) {
        notes.forEach { this.notes[it.id] = it }
    }

    override suspend fun deleteNotes(slotId: String, ids: List<String>) {
        ids.forEach { id ->
            val existing = notes[id]
            if (existing != null && existing.slotId == slotId) {
                notes.remove(id)
            }
        }
    }

    fun rawItemEntities(): List<VaultItemEntity> = items.values.toList()
    fun rawFolderEntities(): List<VaultFolderEntity> = folders.values.toList()
    fun rawSlotEntities(): List<VaultSlotEntity> = slots.values.toList()
    fun rawNoteEntities(): List<VaultNoteEntity> = notes.values.toList()
}
