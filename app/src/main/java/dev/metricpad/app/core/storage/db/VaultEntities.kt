package dev.metricpad.app.core.storage.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Opaque vault slot row. Contains zero plaintext clue distinguishing primary vs. secondary slots.
 */
@Entity(tableName = "vault_slots")
data class VaultSlotEntity(
    @PrimaryKey
    @ColumnInfo(name = "slot_id")
    val slotId: String,
    @ColumnInfo(name = "header_blob", typeAffinity = ColumnInfo.BLOB)
    val headerBlob: ByteArray,
    @ColumnInfo(name = "verify_blob", typeAffinity = ColumnInfo.BLOB)
    val verifyBlob: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultSlotEntity) return false
        return slotId == other.slotId &&
            headerBlob.contentEquals(other.headerBlob) &&
            verifyBlob.contentEquals(other.verifyBlob)
    }

    override fun hashCode(): Int {
        var result = slotId.hashCode()
        result = 31 * result + headerBlob.contentHashCode()
        result = 31 * result + verifyBlob.contentHashCode()
        return result
    }

    override fun toString(): String = "VaultSlotEntity(slotId=$slotId)"
}

/**
 * Opaque folder row. Folder name and sort order live solely inside AES-GCM encrypted [encryptedMeta].
 */
@Entity(
    tableName = "vault_folders",
    foreignKeys = [
        ForeignKey(
            entity = VaultSlotEntity::class,
            parentColumns = ["slot_id"],
            childColumns = ["slot_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["slot_id"])]
)
data class VaultFolderEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "slot_id")
    val slotId: String,
    @ColumnInfo(name = "encrypted_meta", typeAffinity = ColumnInfo.BLOB)
    val encryptedMeta: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultFolderEntity) return false
        return id == other.id &&
            slotId == other.slotId &&
            encryptedMeta.contentEquals(other.encryptedMeta)
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + slotId.hashCode()
        result = 31 * result + encryptedMeta.contentHashCode()
        return result
    }

    override fun toString(): String = "VaultFolderEntity(id=$id)"
}

/**
 * Opaque vault item row. All metadata (name, MIME, kind, size, folder, favorite, SHA-256, blob UUIDs)
 * lives exclusively inside AES-GCM encrypted [encryptedMeta].
 */
@Entity(
    tableName = "vault_items",
    foreignKeys = [
        ForeignKey(
            entity = VaultSlotEntity::class,
            parentColumns = ["slot_id"],
            childColumns = ["slot_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["slot_id"])]
)
data class VaultItemEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "slot_id")
    val slotId: String,
    @ColumnInfo(name = "encrypted_meta", typeAffinity = ColumnInfo.BLOB)
    val encryptedMeta: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultItemEntity) return false
        return id == other.id &&
            slotId == other.slotId &&
            encryptedMeta.contentEquals(other.encryptedMeta)
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + slotId.hashCode()
        result = 31 * result + encryptedMeta.contentHashCode()
        return result
    }

    override fun toString(): String = "VaultItemEntity(id=$id)"
}

/**
 * Opaque encrypted note row. Title, body, checklist items, pin status, and timestamps live
 * solely inside AES-GCM encrypted [encryptedMeta].
 */
@Entity(
    tableName = "vault_notes",
    foreignKeys = [
        ForeignKey(
            entity = VaultSlotEntity::class,
            parentColumns = ["slot_id"],
            childColumns = ["slot_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["slot_id"])]
)
data class VaultNoteEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "slot_id")
    val slotId: String,
    @ColumnInfo(name = "encrypted_meta", typeAffinity = ColumnInfo.BLOB)
    val encryptedMeta: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultNoteEntity) return false
        return id == other.id &&
            slotId == other.slotId &&
            encryptedMeta.contentEquals(other.encryptedMeta)
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + slotId.hashCode()
        result = 31 * result + encryptedMeta.contentHashCode()
        return result
    }

    override fun toString(): String = "VaultNoteEntity(id=$id)"
}
