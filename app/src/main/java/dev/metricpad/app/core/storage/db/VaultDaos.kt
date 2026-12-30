package dev.metricpad.app.core.storage.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface VaultSlotDao {
    @Query("SELECT * FROM vault_slots")
    suspend fun getAllSlots(): List<VaultSlotEntity>

    @Query("SELECT COUNT(*) FROM vault_slots")
    fun observeSlotCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM vault_slots")
    suspend fun getSlotCount(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSlot(slot: VaultSlotEntity)

    @Update
    suspend fun updateSlot(slot: VaultSlotEntity)

    @Query("DELETE FROM vault_slots WHERE slot_id = :slotId")
    suspend fun deleteSlot(slotId: String)
}

@Dao
interface VaultFolderDao {
    @Query("SELECT * FROM vault_folders WHERE slot_id = :slotId")
    suspend fun getFoldersForSlot(slotId: String): List<VaultFolderEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertFolder(folder: VaultFolderEntity)

    @Update
    suspend fun updateFolder(folder: VaultFolderEntity)

    @Query("DELETE FROM vault_folders WHERE id = :folderId AND slot_id = :slotId")
    suspend fun deleteFolder(slotId: String, folderId: String)
}

@Dao
interface VaultItemDao {
    @Query("SELECT * FROM vault_items WHERE slot_id = :slotId")
    suspend fun getItemsForSlot(slotId: String): List<VaultItemEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertItem(item: VaultItemEntity)

    @Update
    suspend fun updateItems(items: List<VaultItemEntity>)

    @Query("DELETE FROM vault_items WHERE slot_id = :slotId AND id IN (:ids)")
    suspend fun deleteItems(slotId: String, ids: List<String>)
}

@Dao
interface VaultNoteDao {
    @Query("SELECT * FROM vault_notes WHERE slot_id = :slotId")
    suspend fun getNotesForSlot(slotId: String): List<VaultNoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(note: VaultNoteEntity)

    @Update
    suspend fun updateNotes(notes: List<VaultNoteEntity>)

    @Query("DELETE FROM vault_notes WHERE slot_id = :slotId AND id IN (:ids)")
    suspend fun deleteNotes(slotId: String, ids: List<String>)
}

/**
 * Storage boundary decoupling VaultSessionManager from Android Room internals so dual-vault
 * session logic can be thoroughly unit-tested on JVM without mocks.
 */
interface VaultStoreGateway {
    fun observeSlotCount(): Flow<Int>
    suspend fun getAllSlots(): List<VaultSlotEntity>
    suspend fun insertSlot(slot: VaultSlotEntity)
    suspend fun updateSlot(slot: VaultSlotEntity)
    suspend fun deleteSlot(slotId: String)

    suspend fun getFoldersForSlot(slotId: String): List<VaultFolderEntity>
    suspend fun insertFolder(folder: VaultFolderEntity)
    suspend fun updateFolder(folder: VaultFolderEntity)
    suspend fun deleteFolder(slotId: String, folderId: String)

    suspend fun getItemsForSlot(slotId: String): List<VaultItemEntity>
    suspend fun insertItem(item: VaultItemEntity)
    suspend fun updateItems(items: List<VaultItemEntity>)
    suspend fun deleteItems(slotId: String, ids: List<String>)

    suspend fun getNotesForSlot(slotId: String): List<VaultNoteEntity>
    suspend fun upsertNote(note: VaultNoteEntity)
    suspend fun updateNotes(notes: List<VaultNoteEntity>)
    suspend fun deleteNotes(slotId: String, ids: List<String>)
}

class RoomVaultStoreGateway(
    private val db: MetricPadDatabase
) : VaultStoreGateway {
    override fun observeSlotCount(): Flow<Int> = db.vaultSlotDao().observeSlotCount()
    override suspend fun getAllSlots(): List<VaultSlotEntity> = db.vaultSlotDao().getAllSlots()
    override suspend fun insertSlot(slot: VaultSlotEntity) = db.vaultSlotDao().insertSlot(slot)
    override suspend fun updateSlot(slot: VaultSlotEntity) = db.vaultSlotDao().updateSlot(slot)
    override suspend fun deleteSlot(slotId: String) = db.vaultSlotDao().deleteSlot(slotId)

    override suspend fun getFoldersForSlot(slotId: String): List<VaultFolderEntity> =
        db.vaultFolderDao().getFoldersForSlot(slotId)
    override suspend fun insertFolder(folder: VaultFolderEntity) = db.vaultFolderDao().insertFolder(folder)
    override suspend fun updateFolder(folder: VaultFolderEntity) = db.vaultFolderDao().updateFolder(folder)
    override suspend fun deleteFolder(slotId: String, folderId: String) =
        db.vaultFolderDao().deleteFolder(slotId, folderId)

    override suspend fun getItemsForSlot(slotId: String): List<VaultItemEntity> =
        db.vaultItemDao().getItemsForSlot(slotId)
    override suspend fun insertItem(item: VaultItemEntity) = db.vaultItemDao().insertItem(item)
    override suspend fun updateItems(items: List<VaultItemEntity>) = db.vaultItemDao().updateItems(items)
    override suspend fun deleteItems(slotId: String, ids: List<String>) =
        db.vaultItemDao().deleteItems(slotId, ids)

    override suspend fun getNotesForSlot(slotId: String): List<VaultNoteEntity> =
        db.vaultNoteDao().getNotesForSlot(slotId)
    override suspend fun upsertNote(note: VaultNoteEntity) = db.vaultNoteDao().upsertNote(note)
    override suspend fun updateNotes(notes: List<VaultNoteEntity>) = db.vaultNoteDao().updateNotes(notes)
    override suspend fun deleteNotes(slotId: String, ids: List<String>) =
        db.vaultNoteDao().deleteNotes(slotId, ids)
}
