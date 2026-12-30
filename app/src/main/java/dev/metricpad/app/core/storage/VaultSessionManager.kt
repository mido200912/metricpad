package dev.metricpad.app.core.storage

import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.crypto.KeyDerivation
import dev.metricpad.app.core.crypto.VaultKeyManager
import dev.metricpad.app.core.storage.db.VaultFolderEntity
import dev.metricpad.app.core.storage.db.VaultItemEntity
import dev.metricpad.app.core.storage.db.VaultNoteEntity
import dev.metricpad.app.core.storage.db.VaultSlotEntity
import dev.metricpad.app.core.storage.db.VaultStoreGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

sealed interface VaultSessionState {
    data object Locked : VaultSessionState

    data class Unlocked(
        val slotId: String,
        val role: VaultSlotRole,
        val folders: List<VaultFolder>,
        val items: List<VaultItem>,
        val hasSecondarySlot: Boolean,
        val notes: List<VaultNote> = emptyList()
    ) : VaultSessionState
}

class DuplicatePassphraseException : Exception("Passphrase matches an existing space")
class InvalidPassphraseException : Exception("Current passphrase is incorrect")
class VaultNotUnlockedException : IllegalStateException("Vault is locked")

/**
 * Single owner of the unlocked vault DEK and decrypted in-memory catalog.
 * Keeps raw key bytes out of UI state classes and wipes them synchronously on [lock].
 */
class VaultSessionManager(
    private val store: VaultStoreGateway,
    private val fileStore: VaultFileStore,
    private val kdfIterations: Int = KeyDerivation.DEFAULT_ITERATIONS,
    private val cryptoDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val keyLock = Any()
    private var activeSlotId: String? = null
    private var activeRole: VaultSlotRole? = null
    private var activeDek: ByteArray? = null

    private val beforeLockListeners = CopyOnWriteArrayList<() -> Unit>()
    private val lockListeners = CopyOnWriteArrayList<() -> Unit>()

    private val _sessionState = MutableStateFlow<VaultSessionState>(VaultSessionState.Locked)
    val sessionState: StateFlow<VaultSessionState> = _sessionState.asStateFlow()

    fun isSetupComplete(): Flow<Boolean> = store.observeSlotCount().map { it > 0 }

    suspend fun hasAnySlot(): Boolean = withContext(ioDispatcher) {
        store.getAllSlots().isNotEmpty()
    }

    fun addBeforeLockListener(listener: () -> Unit) {
        beforeLockListeners.add(listener)
    }

    fun removeBeforeLockListener(listener: () -> Unit) {
        beforeLockListeners.remove(listener)
    }

    fun addOnLockListener(listener: () -> Unit) {
        lockListeners.add(listener)
    }

    fun removeOnLockListener(listener: () -> Unit) {
        lockListeners.remove(listener)
    }

    /**
     * Evaluates [passphrase] against every stored slot without early short-circuiting so
     * two-slot unlock timing does not depend on slot order. Always wipes [passphrase] in finally.
     */
    suspend fun unlock(passphrase: CharArray): Boolean = withContext(cryptoDispatcher) {
        val candidate = passphrase.copyOf()
        CryptoBytes.wipe(passphrase)
        try {
            if (candidate.isEmpty()) return@withContext false
            val slots = withContext(ioDispatcher) { store.getAllSlots() }
            if (slots.isEmpty()) return@withContext false

            var matchedSlot: VaultSlotEntity? = null
            var matchedDescriptor: SlotDescriptor? = null
            var matchedDek: ByteArray? = null

            // Check every slot deliberately to avoid basic order-based timing leaks.
            for (slot in slots) {
                val unwrapped = runCatching {
                    val header = EncryptedMetaCodec.decodeVaultHeader(slot.slotId, slot.headerBlob)
                    VaultKeyManager.unwrapDek(candidate, header)
                }.getOrNull()

                if (unwrapped != null) {
                    val descriptor = runCatching {
                        EncryptedMetaCodec.decryptSlotDescriptor(unwrapped, slot.slotId, slot.verifyBlob)
                    }.getOrNull()

                    if (descriptor != null && matchedSlot == null) {
                        matchedSlot = slot
                        matchedDescriptor = descriptor
                        matchedDek = unwrapped
                    } else {
                        CryptoBytes.wipe(unwrapped)
                    }
                }
            }

            if (matchedSlot == null || matchedDescriptor == null || matchedDek == null) {
                return@withContext false
            }

            try {
                val catalog = loadCatalog(matchedSlot.slotId, matchedDek)
                val showHasSecondary = matchedDescriptor.role == VaultSlotRole.PRIMARY && slots.size >= 2

                synchronized(keyLock) {
                    CryptoBytes.wipe(activeDek)
                    activeSlotId = matchedSlot.slotId
                    activeRole = matchedDescriptor.role
                    activeDek = matchedDek
                }

                _sessionState.value = VaultSessionState.Unlocked(
                    slotId = matchedSlot.slotId,
                    role = matchedDescriptor.role,
                    folders = catalog.folders,
                    items = catalog.items,
                    hasSecondarySlot = showHasSecondary,
                    notes = catalog.notes
                )
                true
            } catch (t: Throwable) {
                CryptoBytes.wipe(matchedDek)
                throw t
            }
        } finally {
            CryptoBytes.wipe(candidate)
        }
    }

    /**
     * Runs pre-lock flush hooks (e.g., encrypting a dirty note before key wipe), immediately
     * wipes the in-memory DEK, resets session state to [VaultSessionState.Locked], and notifies
     * registered cleanup listeners (thumbnail cache, temp PDF sessions, players).
     */
    fun lock() {
        beforeLockListeners.forEach { listener -> runCatching { listener() } }
        synchronized(keyLock) {
            CryptoBytes.wipe(activeDek)
            activeDek = null
            activeSlotId = null
            activeRole = null
        }
        _sessionState.value = VaultSessionState.Locked
        lockListeners.forEach { listener -> runCatching { listener() } }
    }

    /**
     * Safely exposes a temporary copy of the active DEK to [block] and always wipes the copy
     * before returning. Returns null if the vault is currently locked.
     */
    fun <T> withActiveDek(block: (slotId: String, dek: ByteArray) -> T): T? {
        val snapshot: Pair<String, ByteArray> = synchronized(keyLock) {
            val slot = activeSlotId ?: return null
            val dek = activeDek ?: return null
            slot to dek.copyOf()
        }
        return try {
            block(snapshot.first, snapshot.second)
        } finally {
            CryptoBytes.wipe(snapshot.second)
        }
    }

    /**
     * Initializes the primary vault slot. Leaves the vault locked so the user unlocks via trigger.
     */
    suspend fun createPrimaryVault(passphrase: CharArray): Result<Unit> = withContext(cryptoDispatcher) {
        val secret = passphrase.copyOf()
        CryptoBytes.wipe(passphrase)
        try {
            if (secret.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Passphrase must not be empty"))
            }
            val existing = withContext(ioDispatcher) { store.getAllSlots() }
            if (existing.isNotEmpty()) {
                return@withContext Result.failure(IllegalStateException("Primary space already configured"))
            }
            persistNewSlot(role = VaultSlotRole.PRIMARY, passphrase = secret)
            Result.success(Unit)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            CryptoBytes.wipe(secret)
        }
    }

    /**
     * Creates an independent secondary (decoy) vault slot.
     * Allowed only when unlocked as [VaultSlotRole.PRIMARY], and strictly rejects any passphrase
     * that matches an existing slot.
     */
    suspend fun createSecondaryVault(passphrase: CharArray): Result<Unit> = withContext(cryptoDispatcher) {
        val secret = passphrase.copyOf()
        CryptoBytes.wipe(passphrase)
        try {
            if (secret.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Passphrase must not be empty"))
            }
            val role = synchronized(keyLock) { activeRole }
            if (role != VaultSlotRole.PRIMARY) {
                return@withContext Result.failure(IllegalStateException("Requires unlocked primary space"))
            }

            val existing = withContext(ioDispatcher) { store.getAllSlots() }
            for (slot in existing) {
                val match = runCatching {
                    val header = EncryptedMetaCodec.decodeVaultHeader(slot.slotId, slot.headerBlob)
                    VaultKeyManager.unwrapDek(secret, header)
                }.getOrNull()
                if (match != null) {
                    CryptoBytes.wipe(match)
                    return@withContext Result.failure(DuplicatePassphraseException())
                }
            }

            if (existing.size >= 2) {
                return@withContext Result.failure(IllegalStateException("Secondary space already configured"))
            }

            persistNewSlot(role = VaultSlotRole.SECONDARY, passphrase = secret)

            val current = _sessionState.value
            if (current is VaultSessionState.Unlocked && current.role == VaultSlotRole.PRIMARY) {
                _sessionState.value = current.copy(hasSecondarySlot = true)
            }
            Result.success(Unit)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            CryptoBytes.wipe(secret)
        }
    }

    suspend fun createFolder(name: String): VaultFolder = withContext(ioDispatcher) {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Folder name cannot be empty" }
        val current = requireUnlockedState()
        val folderId = UUID.randomUUID().toString()
        val nextSortOrder = (current.folders.maxOfOrNull { it.meta.sortOrder } ?: -1) + 1
        val meta = FolderMeta(
            name = trimmed.take(64),
            createdAt = System.currentTimeMillis(),
            sortOrder = nextSortOrder
        )

        val entity = withActiveDek { slotId, dek ->
            VaultFolderEntity(
                id = folderId,
                slotId = slotId,
                encryptedMeta = EncryptedMetaCodec.encryptFolderMeta(dek, slotId, folderId, meta)
            )
        } ?: throw VaultNotUnlockedException()

        store.insertFolder(entity)
        val created = VaultFolder(id = folderId, slotId = entity.slotId, meta = meta)
        refreshUnlockedState { state ->
            state.copy(folders = (state.folders + created).sortedWith(FOLDER_COMPARATOR))
        }
        created
    }

    suspend fun renameFolder(folderId: String, newName: String) = withContext(ioDispatcher) {
        val trimmed = newName.trim()
        require(trimmed.isNotEmpty()) { "Folder name cannot be empty" }
        val current = requireUnlockedState()
        val existing = current.folders.firstOrNull { it.id == folderId } ?: return@withContext
        val updatedMeta = existing.meta.copy(name = trimmed.take(64))

        val entity = withActiveDek { slotId, dek ->
            VaultFolderEntity(
                id = folderId,
                slotId = slotId,
                encryptedMeta = EncryptedMetaCodec.encryptFolderMeta(dek, slotId, folderId, updatedMeta)
            )
        } ?: throw VaultNotUnlockedException()

        store.updateFolder(entity)
        refreshUnlockedState { state ->
            val updated = state.folders.map {
                if (it.id == folderId) it.copy(meta = updatedMeta) else it
            }.sortedWith(FOLDER_COMPARATOR)
            state.copy(folders = updated)
        }
    }

    /**
     * Deletes a custom folder and moves all of its items safely back to uncategorized (`folderId = null`).
     * Never deletes encrypted item files.
     */
    suspend fun deleteFolder(folderId: String) = withContext(ioDispatcher) {
        val current = requireUnlockedState()
        val affectedItems = current.items.filter { it.meta.folderId == folderId }

        val updatedEntities = withActiveDek { slotId, dek ->
            affectedItems.map { item ->
                val newMeta = item.meta.copy(folderId = null)
                VaultItemEntity(
                    id = item.id,
                    slotId = slotId,
                    encryptedMeta = EncryptedMetaCodec.encryptItemMeta(dek, slotId, item.id, newMeta)
                )
            }
        } ?: throw VaultNotUnlockedException()

        if (updatedEntities.isNotEmpty()) {
            store.updateItems(updatedEntities)
        }
        store.deleteFolder(current.slotId, folderId)

        refreshUnlockedState { state ->
            state.copy(
                folders = state.folders.filterNot { it.id == folderId },
                items = state.items.map { item ->
                    if (item.meta.folderId == folderId) {
                        item.copy(meta = item.meta.copy(folderId = null))
                    } else {
                        item
                    }
                }
            )
        }
    }

    suspend fun commitImportedItem(itemId: String, meta: ItemMeta): VaultItem = withContext(ioDispatcher) {
        val entity = withActiveDek { slotId, dek ->
            VaultItemEntity(
                id = itemId,
                slotId = slotId,
                encryptedMeta = EncryptedMetaCodec.encryptItemMeta(dek, slotId, itemId, meta)
            )
        } ?: throw VaultNotUnlockedException()

        store.insertItem(entity)
        val item = VaultItem(id = itemId, slotId = entity.slotId, meta = meta)
        refreshUnlockedState { state ->
            state.copy(items = (listOf(item) + state.items).sortedByDescending { it.meta.importedAt })
        }
        item
    }

    suspend fun setFavorite(itemIds: Set<String>, isFavorite: Boolean) = withContext(ioDispatcher) {
        if (itemIds.isEmpty()) return@withContext
        val current = requireUnlockedState()
        val targets = current.items.filter { it.id in itemIds }
        if (targets.isEmpty()) return@withContext

        val updatedEntities = withActiveDek { slotId, dek ->
            targets.map { item ->
                val newMeta = item.meta.copy(isFavorite = isFavorite)
                VaultItemEntity(
                    id = item.id,
                    slotId = slotId,
                    encryptedMeta = EncryptedMetaCodec.encryptItemMeta(dek, slotId, item.id, newMeta)
                )
            }
        } ?: throw VaultNotUnlockedException()

        store.updateItems(updatedEntities)
        refreshUnlockedState { state ->
            state.copy(
                items = state.items.map { item ->
                    if (item.id in itemIds) {
                        item.copy(meta = item.meta.copy(isFavorite = isFavorite))
                    } else {
                        item
                    }
                }
            )
        }
    }

    suspend fun moveItemsToFolder(itemIds: Set<String>, targetFolderId: String?) = withContext(ioDispatcher) {
        if (itemIds.isEmpty()) return@withContext
        val current = requireUnlockedState()
        if (targetFolderId != null && current.folders.none { it.id == targetFolderId }) {
            return@withContext
        }
        val targets = current.items.filter { it.id in itemIds }
        if (targets.isEmpty()) return@withContext

        val updatedEntities = withActiveDek { slotId, dek ->
            targets.map { item ->
                val newMeta = item.meta.copy(folderId = targetFolderId)
                VaultItemEntity(
                    id = item.id,
                    slotId = slotId,
                    encryptedMeta = EncryptedMetaCodec.encryptItemMeta(dek, slotId, item.id, newMeta)
                )
            }
        } ?: throw VaultNotUnlockedException()

        store.updateItems(updatedEntities)
        refreshUnlockedState { state ->
            state.copy(
                items = state.items.map { item ->
                    if (item.id in itemIds) {
                        item.copy(meta = item.meta.copy(folderId = targetFolderId))
                    } else {
                        item
                    }
                }
            )
        }
    }

    suspend fun deleteItemsPermanently(
        itemIds: Set<String>,
        onThumbnailEvict: (String) -> Unit = {}
    ) = withContext(ioDispatcher) {
        if (itemIds.isEmpty()) return@withContext
        val current = requireUnlockedState()
        val targets = current.items.filter { it.id in itemIds }
        if (targets.isEmpty()) return@withContext

        // Wipe and unlink encrypted blobs first, then remove DB rows.
        targets.forEach { item ->
            fileStore.secureDeleteBlob(item.meta.contentFileUuid)
            item.meta.thumbFileUuid?.let { thumbUuid ->
                onThumbnailEvict(thumbUuid)
                fileStore.secureDeleteBlob(thumbUuid)
            }
        }
        store.deleteItems(current.slotId, targets.map { it.id })

        refreshUnlockedState { state ->
            state.copy(items = state.items.filterNot { it.id in itemIds })
        }
    }

    suspend fun saveNote(noteId: String?, meta: NoteMeta): VaultNote = withContext(ioDispatcher) {
        val resolvedId = noteId ?: UUID.randomUUID().toString()
        val entity = withActiveDek { slotId, dek ->
            VaultNoteEntity(
                id = resolvedId,
                slotId = slotId,
                encryptedMeta = NoteMetaCodec.encryptNoteMeta(dek, slotId, resolvedId, meta)
            )
        } ?: throw VaultNotUnlockedException()

        store.upsertNote(entity)
        val saved = VaultNote(id = resolvedId, slotId = entity.slotId, meta = meta)
        refreshUnlockedState { state ->
            val updated = (state.notes.filterNot { it.id == resolvedId } + saved)
                .sortedWith(NOTE_COMPARATOR)
            state.copy(notes = updated)
        }
        saved
    }

    /**
     * Synchronously encrypts a dirty note into a [VaultNoteEntity] while the active DEK is still
     * valid (used in a pre-lock hook so the DEK can be wiped immediately while the already-encrypted
     * row finishes persisting asynchronously).
     */
    fun encryptNoteForPreLockFlush(noteId: String, meta: NoteMeta): VaultNoteEntity? {
        return withActiveDek { slotId, dek ->
            VaultNoteEntity(
                id = noteId,
                slotId = slotId,
                encryptedMeta = NoteMetaCodec.encryptNoteMeta(dek, slotId, noteId, meta)
            )
        }
    }

    suspend fun persistEncryptedNoteEntity(entity: VaultNoteEntity) = withContext(ioDispatcher) {
        store.upsertNote(entity)
    }

    suspend fun setNotesPinned(noteIds: Set<String>, isPinned: Boolean) = withContext(ioDispatcher) {
        if (noteIds.isEmpty()) return@withContext
        val current = requireUnlockedState()
        val targets = current.notes.filter { it.id in noteIds }
        if (targets.isEmpty()) return@withContext

        val updatedEntities = withActiveDek { slotId, dek ->
            targets.map { note ->
                val newMeta = note.meta.copy(isPinned = isPinned)
                VaultNoteEntity(
                    id = note.id,
                    slotId = slotId,
                    encryptedMeta = NoteMetaCodec.encryptNoteMeta(dek, slotId, note.id, newMeta)
                )
            }
        } ?: throw VaultNotUnlockedException()

        store.updateNotes(updatedEntities)
        refreshUnlockedState { state ->
            val updated = state.notes.map { note ->
                if (note.id in noteIds) {
                    note.copy(meta = note.meta.copy(isPinned = isPinned))
                } else {
                    note
                }
            }.sortedWith(NOTE_COMPARATOR)
            state.copy(notes = updated)
        }
    }

    suspend fun deleteNotes(noteIds: Set<String>) = withContext(ioDispatcher) {
        if (noteIds.isEmpty()) return@withContext
        val current = requireUnlockedState()
        val targets = current.notes.filter { it.id in noteIds }
        if (targets.isEmpty()) return@withContext

        store.deleteNotes(current.slotId, targets.map { it.id })
        refreshUnlockedState { state ->
            state.copy(notes = state.notes.filterNot { it.id in noteIds })
        }
    }

    /**
     * Unlocks the PRIMARY slot directly using a Keystore-authenticated DEK unwrapped via
     * BiometricPrompt. Rejects non-PRIMARY slots and wipes the caller's DEK buffer in finally.
     */
    suspend fun unlockWithBiometricDek(
        slotId: String,
        unwrappedDek: ByteArray
    ): Boolean = withContext(cryptoDispatcher) {
        val candidateDek = unwrappedDek.copyOf()
        CryptoBytes.wipe(unwrappedDek)
        try {
            if (candidateDek.size != VaultKeyManager.DEK_BYTES) return@withContext false
            val slots = withContext(ioDispatcher) { store.getAllSlots() }
            val slot = slots.firstOrNull { it.slotId == slotId } ?: return@withContext false
            val descriptor = runCatching {
                EncryptedMetaCodec.decryptSlotDescriptor(candidateDek, slot.slotId, slot.verifyBlob)
            }.getOrNull() ?: return@withContext false

            if (descriptor.role != VaultSlotRole.PRIMARY) {
                return@withContext false
            }

            val retainedDek = candidateDek.copyOf()
            try {
                val catalog = loadCatalog(slot.slotId, retainedDek)
                val showHasSecondary = slots.size >= 2
                synchronized(keyLock) {
                    CryptoBytes.wipe(activeDek)
                    activeSlotId = slot.slotId
                    activeRole = VaultSlotRole.PRIMARY
                    activeDek = retainedDek
                }
                _sessionState.value = VaultSessionState.Unlocked(
                    slotId = slot.slotId,
                    role = VaultSlotRole.PRIMARY,
                    folders = catalog.folders,
                    items = catalog.items,
                    hasSecondarySlot = showHasSecondary,
                    notes = catalog.notes
                )
                true
            } catch (t: Throwable) {
                CryptoBytes.wipe(retainedDek)
                throw t
            }
        } finally {
            CryptoBytes.wipe(candidateDek)
        }
    }

    /**
     * Instantly rotates the currently unlocked slot's passphrase by re-wrapping its existing
     * 256-bit DEK under a fresh PBKDF2 salt + KEK and fresh AES-GCM IV. Zero `.bin` files are
     * touched or re-encrypted.
     */
    suspend fun rotatePassphrase(
        currentPassphrase: CharArray,
        newPassphrase: CharArray
    ): Result<Unit> = withContext(cryptoDispatcher) {
        val currentCopy = currentPassphrase.copyOf()
        val newCopy = newPassphrase.copyOf()
        CryptoBytes.wipe(currentPassphrase)
        CryptoBytes.wipe(newPassphrase)
        try {
            if (currentCopy.isEmpty() || newCopy.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Passphrase must not be empty"))
            }
            val unlocked = _sessionState.value as? VaultSessionState.Unlocked
                ?: return@withContext Result.failure(VaultNotUnlockedException())

            val slots = withContext(ioDispatcher) { store.getAllSlots() }
            val activeSlot = slots.firstOrNull { it.slotId == unlocked.slotId }
                ?: return@withContext Result.failure(IllegalStateException("Active slot missing"))

            // 1. Verify currentPassphrase actually unwraps the active slot.
            val verifyDek = runCatching {
                val header = EncryptedMetaCodec.decodeVaultHeader(activeSlot.slotId, activeSlot.headerBlob)
                VaultKeyManager.unwrapDek(currentCopy, header)
            }.getOrNull()
            if (verifyDek == null) {
                return@withContext Result.failure(InvalidPassphraseException())
            }
            CryptoBytes.wipe(verifyDek)

            // 2. Ensure newPassphrase does not collide with any sibling vault slot.
            for (other in slots) {
                if (other.slotId == activeSlot.slotId) continue
                val collision = runCatching {
                    val header = EncryptedMetaCodec.decodeVaultHeader(other.slotId, other.headerBlob)
                    VaultKeyManager.unwrapDek(newCopy, header)
                }.getOrNull()
                if (collision != null) {
                    CryptoBytes.wipe(collision)
                    return@withContext Result.failure(DuplicatePassphraseException())
                }
            }

            // 3. Re-wrap existing active DEK under newPassphrase with fresh salt & IV.
            val rotatedHeader = withActiveDek { slotId, dek ->
                VaultKeyManager.rewrapDek(
                    existingDek = dek,
                    newPassphrase = newCopy,
                    slotId = slotId,
                    iterations = kdfIterations
                )
            } ?: return@withContext Result.failure(VaultNotUnlockedException())

            val updatedEntity = activeSlot.copy(
                headerBlob = EncryptedMetaCodec.encodeVaultHeader(rotatedHeader)
            )
            withContext(ioDispatcher) {
                store.updateSlot(updatedEntity)
            }
            Result.success(Unit)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            CryptoBytes.wipe(currentCopy)
            CryptoBytes.wipe(newCopy)
        }
    }

    /**
     * Rotates the secondary (decoy) slot's passphrase from inside an unlocked PRIMARY session
     * without re-encrypting any files.
     */
    suspend fun rotateSecondaryPassphrase(
        currentSecondary: CharArray,
        newSecondary: CharArray
    ): Result<Unit> = withContext(cryptoDispatcher) {
        val currentCopy = currentSecondary.copyOf()
        val newCopy = newSecondary.copyOf()
        CryptoBytes.wipe(currentSecondary)
        CryptoBytes.wipe(newSecondary)
        try {
            if (currentCopy.isEmpty() || newCopy.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Passphrase must not be empty"))
            }
            val unlocked = _sessionState.value as? VaultSessionState.Unlocked
                ?: return@withContext Result.failure(VaultNotUnlockedException())
            if (unlocked.role != VaultSlotRole.PRIMARY) {
                return@withContext Result.failure(IllegalStateException("Requires primary space"))
            }

            val slots = withContext(ioDispatcher) { store.getAllSlots() }
            val primarySlot = slots.firstOrNull { it.slotId == unlocked.slotId }
                ?: return@withContext Result.failure(IllegalStateException("Primary slot missing"))
            val secondarySlot = slots.firstOrNull { it.slotId != unlocked.slotId }
                ?: return@withContext Result.failure(IllegalStateException("Secondary space not configured"))

            // Ensure newSecondary does not match primary passphrase.
            val primaryCollision = runCatching {
                val pHeader = EncryptedMetaCodec.decodeVaultHeader(primarySlot.slotId, primarySlot.headerBlob)
                VaultKeyManager.unwrapDek(newCopy, pHeader)
            }.getOrNull()
            if (primaryCollision != null) {
                CryptoBytes.wipe(primaryCollision)
                return@withContext Result.failure(DuplicatePassphraseException())
            }

            // Unwrap existing secondary DEK and re-wrap under newSecondary.
            val secondaryDek = runCatching {
                val sHeader = EncryptedMetaCodec.decodeVaultHeader(secondarySlot.slotId, secondarySlot.headerBlob)
                VaultKeyManager.unwrapDek(currentCopy, sHeader)
            }.getOrNull() ?: return@withContext Result.failure(InvalidPassphraseException())

            try {
                val rotated = VaultKeyManager.rewrapDek(
                    existingDek = secondaryDek,
                    newPassphrase = newCopy,
                    slotId = secondarySlot.slotId,
                    iterations = kdfIterations
                )
                withContext(ioDispatcher) {
                    store.updateSlot(
                        secondarySlot.copy(headerBlob = EncryptedMetaCodec.encodeVaultHeader(rotated))
                    )
                }
                Result.success(Unit)
            } finally {
                CryptoBytes.wipe(secondaryDek)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            CryptoBytes.wipe(currentCopy)
            CryptoBytes.wipe(newCopy)
        }
    }

    /**
     * Removes the secondary (decoy) space from inside an unlocked PRIMARY session.
     * If [optionalSecondaryPassphrase] is provided and valid, also unlinks its `.bin` blobs;
     * deleting the slot row cascades all secondary metadata rows and destroys the wrapped DEK.
     */
    suspend fun wipeSecondarySpace(
        optionalSecondaryPassphrase: CharArray? = null
    ): Result<Unit> = withContext(cryptoDispatcher) {
        val secretCopy = optionalSecondaryPassphrase?.copyOf()
        CryptoBytes.wipe(optionalSecondaryPassphrase)
        try {
            val unlocked = _sessionState.value as? VaultSessionState.Unlocked
                ?: return@withContext Result.failure(VaultNotUnlockedException())
            if (unlocked.role != VaultSlotRole.PRIMARY) {
                return@withContext Result.failure(IllegalStateException("Requires primary space"))
            }

            val slots = withContext(ioDispatcher) { store.getAllSlots() }
            val secondarySlot = slots.firstOrNull { it.slotId != unlocked.slotId }
                ?: return@withContext Result.success(Unit)

            if (secretCopy != null && secretCopy.isNotEmpty()) {
                val secDek = runCatching {
                    val header = EncryptedMetaCodec.decodeVaultHeader(secondarySlot.slotId, secondarySlot.headerBlob)
                    VaultKeyManager.unwrapDek(secretCopy, header)
                }.getOrNull()
                if (secDek != null) {
                    try {
                        withContext(ioDispatcher) {
                            store.getItemsForSlot(secondarySlot.slotId).forEach { row ->
                                val meta = runCatching {
                                    EncryptedMetaCodec.decryptItemMeta(secDek, secondarySlot.slotId, row.id, row.encryptedMeta)
                                }.getOrNull()
                                if (meta != null) {
                                    fileStore.secureDeleteBlob(meta.contentFileUuid)
                                    meta.thumbFileUuid?.let { fileStore.secureDeleteBlob(it) }
                                }
                            }
                        }
                    } finally {
                        CryptoBytes.wipe(secDek)
                    }
                }
            }

            withContext(ioDispatcher) {
                store.deleteSlot(secondarySlot.slotId)
            }

            refreshUnlockedState { state ->
                if (state.role == VaultSlotRole.PRIMARY) state.copy(hasSecondarySlot = false) else state
            }
            Result.success(Unit)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            CryptoBytes.wipe(secretCopy)
        }
    }

    /**
     * Computes total encrypted bytes on disk for the currently unlocked slot ONLY.
     */
    suspend fun computeActiveSlotDiskUsageBytes(): Long = withContext(ioDispatcher) {
        val unlocked = _sessionState.value as? VaultSessionState.Unlocked ?: return@withContext 0L
        var total = 0L
        for (item in unlocked.items) {
            total += fileStore.finalFile(item.meta.contentFileUuid).takeIf { it.exists() }?.length() ?: 0L
            item.meta.thumbFileUuid?.let { thumb ->
                total += fileStore.finalFile(thumb).takeIf { it.exists() }?.length() ?: 0L
            }
        }
        total
    }

    /**
     * Persists restored folders, items, and notes into the currently unlocked slot and updates
     * in-memory catalog state once.
     */
    suspend fun commitRestoredBatch(
        newFolders: List<VaultFolder>,
        newItems: List<VaultItem>,
        newNotes: List<VaultNote>
    ) = withContext(ioDispatcher) {
        val current = requireUnlockedState()

        val (folderEntities, itemEntities, noteEntities) = withActiveDek { slotId, dek ->
            require(slotId == current.slotId) { "Active slot changed during restore" }
            val fEnt = newFolders.map { folder ->
                VaultFolderEntity(
                    id = folder.id,
                    slotId = slotId,
                    encryptedMeta = EncryptedMetaCodec.encryptFolderMeta(dek, slotId, folder.id, folder.meta)
                )
            }
            val iEnt = newItems.map { item ->
                VaultItemEntity(
                    id = item.id,
                    slotId = slotId,
                    encryptedMeta = EncryptedMetaCodec.encryptItemMeta(dek, slotId, item.id, item.meta)
                )
            }
            val nEnt = newNotes.map { note ->
                VaultNoteEntity(
                    id = note.id,
                    slotId = slotId,
                    encryptedMeta = NoteMetaCodec.encryptNoteMeta(dek, slotId, note.id, note.meta)
                )
            }
            Triple(fEnt, iEnt, nEnt)
        } ?: throw VaultNotUnlockedException()

        folderEntities.forEach { store.insertFolder(it) }
        itemEntities.forEach { store.insertItem(it) }
        noteEntities.forEach { store.upsertNote(it) }

        refreshUnlockedState { state ->
            val mergedFolders = (state.folders + newFolders).distinctBy { it.id }.sortedWith(FOLDER_COMPARATOR)
            val mergedItems = (newItems + state.items).distinctBy { it.id }.sortedByDescending { it.meta.importedAt }
            val mergedNotes = (state.notes.filterNot { existing -> newNotes.any { it.id == existing.id } } + newNotes)
                .sortedWith(NOTE_COMPARATOR)
            state.copy(folders = mergedFolders, items = mergedItems, notes = mergedNotes)
        }
    }

    private suspend fun persistNewSlot(role: VaultSlotRole, passphrase: CharArray) {
        val slotId = UUID.randomUUID().toString()
        VaultKeyManager.createVaultSlot(
            passphrase = passphrase,
            slotId = slotId,
            iterations = kdfIterations
        ).use { created ->
            val headerBlob = EncryptedMetaCodec.encodeVaultHeader(created.header)
            val verifyBlob = EncryptedMetaCodec.encryptSlotDescriptor(
                dek = created.dek,
                slotId = slotId,
                descriptor = SlotDescriptor(role = role)
            )
            withContext(ioDispatcher) {
                store.insertSlot(
                    VaultSlotEntity(
                        slotId = slotId,
                        headerBlob = headerBlob,
                        verifyBlob = verifyBlob
                    )
                )
            }
        }
    }

    private data class DecryptedCatalog(
        val folders: List<VaultFolder>,
        val items: List<VaultItem>,
        val notes: List<VaultNote>
    )

    private suspend fun loadCatalog(
        slotId: String,
        dek: ByteArray
    ): DecryptedCatalog = withContext(ioDispatcher) {
        val folders = store.getFoldersForSlot(slotId).mapNotNull { row ->
            runCatching {
                val meta = EncryptedMetaCodec.decryptFolderMeta(dek, slotId, row.id, row.encryptedMeta)
                VaultFolder(id = row.id, slotId = slotId, meta = meta)
            }.getOrNull()
        }.sortedWith(FOLDER_COMPARATOR)

        val items = store.getItemsForSlot(slotId).mapNotNull { row ->
            runCatching {
                val meta = EncryptedMetaCodec.decryptItemMeta(dek, slotId, row.id, row.encryptedMeta)
                VaultItem(id = row.id, slotId = slotId, meta = meta)
            }.getOrNull()
        }.sortedByDescending { it.meta.importedAt }

        val notes = store.getNotesForSlot(slotId).mapNotNull { row ->
            runCatching {
                val meta = NoteMetaCodec.decryptNoteMeta(dek, slotId, row.id, row.encryptedMeta)
                VaultNote(id = row.id, slotId = slotId, meta = meta)
            }.getOrNull()
        }.sortedWith(NOTE_COMPARATOR)

        DecryptedCatalog(folders = folders, items = items, notes = notes)
    }

    private fun requireUnlockedState(): VaultSessionState.Unlocked {
        return _sessionState.value as? VaultSessionState.Unlocked ?: throw VaultNotUnlockedException()
    }

    private fun refreshUnlockedState(transform: (VaultSessionState.Unlocked) -> VaultSessionState.Unlocked) {
        val current = _sessionState.value
        if (current is VaultSessionState.Unlocked) {
            _sessionState.value = transform(current)
        }
    }

    companion object {
        private val FOLDER_COMPARATOR =
            compareBy<VaultFolder> { it.meta.sortOrder }.thenBy { it.meta.name.lowercase() }
        private val NOTE_COMPARATOR =
            compareByDescending<VaultNote> { it.meta.isPinned }
                .thenByDescending { it.meta.updatedAt }
    }
}
