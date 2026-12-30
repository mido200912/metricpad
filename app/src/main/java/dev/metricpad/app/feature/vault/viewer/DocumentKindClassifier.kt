package dev.metricpad.app.feature.vault.viewer

import dev.metricpad.app.core.crypto.ChunkedFileReader
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultItem
import dev.metricpad.app.core.storage.VaultSessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.util.Locale

enum class DocumentPreviewKind {
    TEXT,
    PDF,
    UNSUPPORTED
}

sealed interface TextLoadResult {
    data class Success(val content: String) : TextLoadResult
    data class TooLarge(val sizeBytes: Long) : TextLoadResult
    data object Failed : TextLoadResult
}

object DocumentKindClassifier {
    const val MAX_TEXT_PREVIEW_BYTES = 5L * 1024L * 1024L // 5 MiB safety cap

    private val TEXT_MIME_EXACT = setOf(
        "application/json",
        "application/xml",
        "application/javascript",
        "application/x-javascript",
        "application/x-yaml",
        "application/yaml",
        "application/toml",
        "application/sql",
        "application/x-sh"
    )

    private val TEXT_EXTENSIONS = setOf(
        "txt", "md", "markdown", "json", "csv", "tsv", "xml", "yaml", "yml", "toml",
        "ini", "conf", "cfg", "log", "properties", "env",
        "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "html", "htm", "css",
        "scss", "sql", "sh", "bash", "zsh", "c", "h", "cpp", "hpp", "cc", "rs", "go",
        "rb", "php", "swift", "dart", "gradle"
    )

    fun classify(item: VaultItem): DocumentPreviewKind {
        val mime = item.meta.mimeType.lowercase(Locale.US)
        val ext = item.meta.originalName.substringAfterLast('.', "").lowercase(Locale.US)

        if (mime == "application/pdf" || ext == "pdf") {
            return DocumentPreviewKind.PDF
        }
        if (mime.startsWith("text/") || mime in TEXT_MIME_EXACT || ext in TEXT_EXTENSIONS) {
            return DocumentPreviewKind.TEXT
        }
        return DocumentPreviewKind.UNSUPPORTED
    }

    suspend fun loadTextInMemory(
        item: VaultItem,
        fileStore: VaultFileStore,
        sessionManager: VaultSessionManager
    ): TextLoadResult = withContext(Dispatchers.IO) {
        if (item.meta.sizeBytes > MAX_TEXT_PREVIEW_BYTES) {
            return@withContext TextLoadResult.TooLarge(item.meta.sizeBytes)
        }
        val file = fileStore.finalFile(item.meta.contentFileUuid)
        if (!file.exists()) return@withContext TextLoadResult.Failed

        try {
            sessionManager.withActiveDek { _, dek ->
                ChunkedFileReader.open(file, dek).use { reader ->
                    if (reader.plaintextSize > MAX_TEXT_PREVIEW_BYTES) {
                        return@use TextLoadResult.TooLarge(reader.plaintextSize)
                    }
                    val bytes = reader.decryptToBytes(maxBytes = MAX_TEXT_PREVIEW_BYTES)
                    try {
                        TextLoadResult.Success(String(bytes, StandardCharsets.UTF_8))
                    } finally {
                        CryptoBytes.wipe(bytes)
                    }
                }
            } ?: TextLoadResult.Failed
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Throwable) {
            TextLoadResult.Failed
        }
    }
}
