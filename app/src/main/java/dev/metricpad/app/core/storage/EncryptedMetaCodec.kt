package dev.metricpad.app.core.storage

import dev.metricpad.app.core.crypto.AeadCipher
import dev.metricpad.app.core.crypto.InvalidFormatException
import dev.metricpad.app.core.crypto.KeyDerivation
import dev.metricpad.app.core.crypto.VaultHeader
import dev.metricpad.app.core.crypto.VaultKeyManager
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Binary/AEAD codec for Room encrypted blobs.
 * Every metadata row binds {domain, slotId, recordId} in AAD so rows cannot be transplanted
 * across records, entity types, or vault slots.
 */
object EncryptedMetaCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    // 4B version + 4B iterations + 32B salt + 12B iv + 32B wrappedDek + 16B authTag = 100B
    const val HEADER_BLOB_SIZE =
        4 + 4 + KeyDerivation.SALT_BYTES + AeadCipher.IV_BYTES + VaultKeyManager.DEK_BYTES + AeadCipher.TAG_BYTES

    fun encodeVaultHeader(header: VaultHeader): ByteArray {
        require(header.salt.size == KeyDerivation.SALT_BYTES)
        require(header.iv.size == AeadCipher.IV_BYTES)
        require(header.wrappedDek.size == VaultKeyManager.DEK_BYTES)
        require(header.authTag.size == AeadCipher.TAG_BYTES)

        return ByteBuffer.allocate(HEADER_BLOB_SIZE)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(header.version)
            .putInt(header.iterations)
            .put(header.salt)
            .put(header.iv)
            .put(header.wrappedDek)
            .put(header.authTag)
            .array()
    }

    fun decodeVaultHeader(slotId: String, blob: ByteArray): VaultHeader {
        if (blob.size != HEADER_BLOB_SIZE) {
            throw InvalidFormatException("Invalid vault header blob length: ${blob.size}")
        }
        val buf = ByteBuffer.wrap(blob).order(ByteOrder.BIG_ENDIAN)
        val version = buf.int
        val iterations = buf.int
        val salt = ByteArray(KeyDerivation.SALT_BYTES).also { buf.get(it) }
        val iv = ByteArray(AeadCipher.IV_BYTES).also { buf.get(it) }
        val wrappedDek = ByteArray(VaultKeyManager.DEK_BYTES).also { buf.get(it) }
        val authTag = ByteArray(AeadCipher.TAG_BYTES).also { buf.get(it) }
        return VaultHeader(
            version = version,
            slotId = slotId,
            salt = salt,
            iterations = iterations,
            iv = iv,
            wrappedDek = wrappedDek,
            authTag = authTag
        )
    }

    fun encryptSlotDescriptor(dek: ByteArray, slotId: String, descriptor: SlotDescriptor): ByteArray {
        val plaintext = json.encodeToString(descriptor).toByteArray(StandardCharsets.UTF_8)
        return AeadCipher.encryptBlob(key = dek, plaintext = plaintext, aad = slotVerifyAad(slotId))
    }

    fun decryptSlotDescriptor(dek: ByteArray, slotId: String, blob: ByteArray): SlotDescriptor {
        val plaintext = AeadCipher.decryptBlob(key = dek, blob = blob, aad = slotVerifyAad(slotId))
        return json.decodeFromString(plaintext.toString(StandardCharsets.UTF_8))
    }

    fun encryptFolderMeta(dek: ByteArray, slotId: String, folderId: String, meta: FolderMeta): ByteArray {
        val plaintext = json.encodeToString(meta).toByteArray(StandardCharsets.UTF_8)
        return AeadCipher.encryptBlob(key = dek, plaintext = plaintext, aad = folderAad(slotId, folderId))
    }

    fun decryptFolderMeta(dek: ByteArray, slotId: String, folderId: String, blob: ByteArray): FolderMeta {
        val plaintext = AeadCipher.decryptBlob(key = dek, blob = blob, aad = folderAad(slotId, folderId))
        return json.decodeFromString(plaintext.toString(StandardCharsets.UTF_8))
    }

    fun encryptItemMeta(dek: ByteArray, slotId: String, itemId: String, meta: ItemMeta): ByteArray {
        val plaintext = json.encodeToString(meta).toByteArray(StandardCharsets.UTF_8)
        return AeadCipher.encryptBlob(key = dek, plaintext = plaintext, aad = itemAad(slotId, itemId))
    }

    fun decryptItemMeta(dek: ByteArray, slotId: String, itemId: String, blob: ByteArray): ItemMeta {
        val plaintext = AeadCipher.decryptBlob(key = dek, blob = blob, aad = itemAad(slotId, itemId))
        return json.decodeFromString(plaintext.toString(StandardCharsets.UTF_8))
    }

    private fun slotVerifyAad(slotId: String): ByteArray =
        "MPAD_SLOT_VERIFY_V1:$slotId".toByteArray(StandardCharsets.UTF_8)

    private fun folderAad(slotId: String, folderId: String): ByteArray =
        "MPAD_FOLDER_V1:$slotId:$folderId".toByteArray(StandardCharsets.UTF_8)

    private fun itemAad(slotId: String, itemId: String): ByteArray =
        "MPAD_ITEM_V1:$slotId:$itemId".toByteArray(StandardCharsets.UTF_8)
}
