package dev.metricpad.app.feature.vault.viewer

import dev.metricpad.app.core.storage.ItemMeta
import dev.metricpad.app.core.storage.MediaKind
import dev.metricpad.app.core.storage.VaultItem
import org.junit.Assert.assertEquals
import org.junit.Test

class DocumentKindClassifierTest {

    private fun docItem(name: String, mime: String) = VaultItem(
        id = "id",
        slotId = "slot",
        meta = ItemMeta(
            originalName = name,
            mimeType = mime,
            mediaKind = MediaKind.DOCUMENT,
            sizeBytes = 100L,
            createdAt = 1L,
            importedAt = 1L,
            sha256Hex = "0".repeat(64),
            contentFileUuid = "00000000-0000-0000-0000-000000000000"
        )
    )

    @Test
    fun classify_routesPdfTextAndUnsupportedCorrectly() {
        assertEquals(DocumentPreviewKind.PDF, DocumentKindClassifier.classify(docItem("scan.pdf", "application/pdf")))
        assertEquals(DocumentPreviewKind.PDF, DocumentKindClassifier.classify(docItem("invoice.PDF", "application/octet-stream")))
        assertEquals(DocumentPreviewKind.TEXT, DocumentKindClassifier.classify(docItem("notes.md", "text/markdown")))
        assertEquals(DocumentPreviewKind.TEXT, DocumentKindClassifier.classify(docItem("config.json", "application/json")))
        assertEquals(DocumentPreviewKind.TEXT, DocumentKindClassifier.classify(docItem("Main.kt", "application/octet-stream")))
        assertEquals(DocumentPreviewKind.UNSUPPORTED, DocumentKindClassifier.classify(docItem("archive.zip", "application/zip")))
        assertEquals(DocumentPreviewKind.UNSUPPORTED, DocumentKindClassifier.classify(docItem("report.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")))
    }
}
