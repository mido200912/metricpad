package dev.metricpad.app.core.storage

import kotlinx.serialization.Serializable
import java.util.Locale

/**
 * Role is stored exclusively inside the AES-GCM encrypted `verifyBlob` of a vault slot,
 * never as a plaintext column or preference.
 */
enum class VaultSlotRole {
    PRIMARY,
    SECONDARY
}

enum class MediaKind {
    PHOTO,
    VIDEO,
    AUDIO,
    DOCUMENT
}

@Serializable
data class SlotDescriptor(
    val role: VaultSlotRole,
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

@Serializable
data class FolderMeta(
    val name: String,
    val createdAt: Long,
    val sortOrder: Int = 0
)

@Serializable
data class ItemMeta(
    val originalName: String,
    val mimeType: String,
    val mediaKind: MediaKind,
    val sizeBytes: Long,
    val durationMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val createdAt: Long,
    val importedAt: Long,
    val folderId: String? = null,
    val isFavorite: Boolean = false,
    val sha256Hex: String,
    val contentFileUuid: String,
    val thumbFileUuid: String? = null
)

/**
 * Decrypted folder record held in memory only while the owning vault slot is unlocked.
 */
data class VaultFolder(
    val id: String,
    val slotId: String,
    val meta: FolderMeta
)

/**
 * Decrypted vault item held in memory only while the owning vault slot is unlocked.
 */
data class VaultItem(
    val id: String,
    val slotId: String,
    val meta: ItemMeta
)

enum class NoteType {
    TEXT,
    CHECKLIST
}

@Serializable
data class NoteChecklistItem(
    val id: String,
    val text: String,
    val checked: Boolean = false,
    val order: Int = 0
)

@Serializable
data class NoteMeta(
    val title: String = "",
    val noteType: NoteType = NoteType.TEXT,
    val body: String = "",
    val checklistItems: List<NoteChecklistItem> = emptyList(),
    val isPinned: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long
)

/**
 * Decrypted note record held in memory only while the owning vault slot is unlocked.
 */
data class VaultNote(
    val id: String,
    val slotId: String,
    val meta: NoteMeta
)

object MediaMetadataUtils {
    private val CONTROL_CHARS = Regex("[\\p{Cntrl}/\\\\:*?\"<>|]")

    fun sanitizeFileName(raw: String?, fallback: String = "item"): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return fallback
        val cleaned = CONTROL_CHARS.replace(trimmed, "_").trim('.', ' ')
        return if (cleaned.isEmpty()) fallback else cleaned.take(180)
    }

    fun inferMediaKind(mimeType: String?, fileName: String?): MediaKind {
        val mime = mimeType?.lowercase(Locale.US).orEmpty()
        if (mime.startsWith("image/")) return MediaKind.PHOTO
        if (mime.startsWith("video/")) return MediaKind.VIDEO
        if (mime.startsWith("audio/")) return MediaKind.AUDIO

        val ext = fileName?.substringAfterLast('.', "")?.lowercase(Locale.US).orEmpty()
        return when (ext) {
            "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "avif" -> MediaKind.PHOTO
            "mp4", "mkv", "mov", "webm", "avi", "3gp", "m4v" -> MediaKind.VIDEO
            "mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "amr" -> MediaKind.AUDIO
            else -> MediaKind.DOCUMENT
        }
    }
}
