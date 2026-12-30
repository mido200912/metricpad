package dev.metricpad.app.core.storage

import dev.metricpad.app.core.crypto.AeadCipher
import dev.metricpad.app.core.crypto.CryptoBytes
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets

/**
 * AES-256-GCM codec for encrypted note payloads stored in `vault_notes.encrypted_meta`.
 * Uses a fresh 12-byte random IV per write and binds `{slotId, noteId}` in AAD so note rows
 * cannot be transplanted across records or between primary and decoy vaults.
 */
object NoteMetaCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encryptNoteMeta(
        dek: ByteArray,
        slotId: String,
        noteId: String,
        meta: NoteMeta
    ): ByteArray {
        val plaintext = json.encodeToString(meta).toByteArray(StandardCharsets.UTF_8)
        return try {
            AeadCipher.encryptBlob(
                key = dek,
                plaintext = plaintext,
                aad = noteAad(slotId, noteId)
            )
        } finally {
            CryptoBytes.wipe(plaintext)
        }
    }

    fun decryptNoteMeta(
        dek: ByteArray,
        slotId: String,
        noteId: String,
        blob: ByteArray
    ): NoteMeta {
        val plaintext = AeadCipher.decryptBlob(
            key = dek,
            blob = blob,
            aad = noteAad(slotId, noteId)
        )
        return try {
            json.decodeFromString(plaintext.toString(StandardCharsets.UTF_8))
        } finally {
            CryptoBytes.wipe(plaintext)
        }
    }

    private fun noteAad(slotId: String, noteId: String): ByteArray =
        "MPAD_NOTE_V1:$slotId:$noteId".toByteArray(StandardCharsets.UTF_8)
}
