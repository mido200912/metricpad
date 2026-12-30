package dev.metricpad.app.core.media

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import dev.metricpad.app.core.crypto.ChunkedFileReader
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultItem
import dev.metricpad.app.core.storage.VaultNotUnlockedException
import dev.metricpad.app.core.storage.VaultSessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the temporary seekable file backing Android's `PdfRenderer`.
 *
 * Platform trade-off: `android.graphics.pdf.PdfRenderer` requires a seekable `ParcelFileDescriptor`
 * backed by a filesystem file rather than an in-memory byte buffer. To minimize exposure, this
 * handle decrypts strictly into `noBackupFilesDir/tmp/<randomUuid>.tmp`, overwrites the entire file
 * with zeros, truncates to 0 bytes, and deletes it on [close] or whenever [VaultSessionManager.lock]
 * fires. Startup orphan sweeping in `VaultFileStore` clears `noBackupFilesDir/tmp/` on crash recovery.
 */
class TempPdfFileHandle private constructor(
    val tempFile: File,
    private val sessionManager: VaultSessionManager,
    private val onBeforeFileWipe: (() -> Unit)? = null
) : Closeable {

    private val closed = AtomicBoolean(false)
    private val lockListener: () -> Unit = { close() }

    init {
        sessionManager.addOnLockListener(lockListener)
    }

    fun isClosed(): Boolean = closed.get()

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        sessionManager.removeOnLockListener(lockListener)
        try {
            onBeforeFileWipe?.invoke()
        } finally {
            wipeAndDelete(tempFile)
        }
    }

    companion object {
        private const val WIPE_BUFFER_SIZE = 16 * 1024

        fun open(
            contentFileUuid: String,
            fileStore: VaultFileStore,
            sessionManager: VaultSessionManager,
            onBeforeFileWipe: (() -> Unit)? = null
        ): TempPdfFileHandle {
            val encryptedFile = fileStore.finalFile(contentFileUuid)
            if (!encryptedFile.exists()) {
                throw IOException("Encrypted PDF blob not found")
            }

            fileStore.tempDir.mkdirs()
            val tempFile = File(fileStore.tempDir, "${UUID.randomUUID()}.tmp")

            try {
                val decrypted = sessionManager.withActiveDek { _, dek ->
                    ChunkedFileReader.open(encryptedFile, dek).use { reader ->
                        FileOutputStream(tempFile).use { out ->
                            reader.decryptAll(out)
                            out.flush()
                        }
                    }
                    true
                } ?: throw VaultNotUnlockedException()

                if (!decrypted) {
                    throw IOException("Failed to decrypt PDF")
                }
                return TempPdfFileHandle(
                    tempFile = tempFile,
                    sessionManager = sessionManager,
                    onBeforeFileWipe = onBeforeFileWipe
                )
            } catch (t: Throwable) {
                wipeAndDelete(tempFile)
                throw t
            }
        }

        private fun wipeAndDelete(file: File) {
            if (!file.exists()) return
            runCatching {
                RandomAccessFile(file, "rw").use { raf ->
                    var remaining = raf.length()
                    val zeros = ByteArray(WIPE_BUFFER_SIZE)
                    raf.seek(0L)
                    while (remaining > 0L) {
                        val toWrite = minOf(remaining, zeros.size.toLong()).toInt()
                        raf.write(zeros, 0, toWrite)
                        remaining -= toWrite.toLong()
                    }
                    raf.setLength(0L)
                    raf.fd.sync()
                }
            }
            file.delete()
        }
    }
}

/**
 * Lazy-rendering, lock-safe PDF viewer session backed by [TempPdfFileHandle] and Android's
 * [PdfRenderer] with a 3-page in-memory LRU cache.
 */
class PdfTempSession private constructor(
    private val fileHandle: TempPdfFileHandle,
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer
) : Closeable {

    private val renderLock = Any()
    private val closed = AtomicBoolean(false)

    // Tiny 3-page LRU cache (each slot counts as 1 unit).
    private val pageCache = BoundedMemoryCache<Bitmap>(
        maxBytes = MAX_CACHED_PAGES,
        sizeOf = { 1 }
    )

    val pageCount: Int = renderer.pageCount

    fun getCachedPage(pageIndex: Int, widthPx: Int): Bitmap? =
        pageCache.get(cacheKey(pageIndex, widthPx))

    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        if (closed.get() || pageIndex !in 0 until pageCount) return@withContext null
        val safeWidth = targetWidthPx.coerceIn(240, 2200)
        val key = cacheKey(pageIndex, safeWidth)
        pageCache.get(key)?.let { return@withContext it }

        synchronized(renderLock) {
            if (closed.get() || fileHandle.isClosed()) return@synchronized null
            pageCache.get(key)?.let { return@synchronized it }

            runCatching {
                renderer.openPage(pageIndex).use { page ->
                    val aspect = if (page.width > 0) page.height.toFloat() / page.width.toFloat() else 1.414f
                    val heightPx = (safeWidth * aspect).toInt().coerceIn(240, 4096)
                    val bitmap = Bitmap.createBitmap(safeWidth, heightPx, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    if (!closed.get()) {
                        pageCache.put(key, bitmap)
                    }
                    bitmap
                }
            }.getOrNull()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        closeRendererResources()
        fileHandle.close()
    }

    private fun closeRendererResources() {
        synchronized(renderLock) {
            pageCache.evictAll()
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
    }

    private fun cacheKey(pageIndex: Int, widthPx: Int): String = "${pageIndex}_$widthPx"

    companion object {
        private const val MAX_CACHED_PAGES = 3

        suspend fun open(
            item: VaultItem,
            fileStore: VaultFileStore,
            sessionManager: VaultSessionManager
        ): PdfTempSession = withContext(Dispatchers.IO) {
            var sessionRef: PdfTempSession? = null
            val handle = TempPdfFileHandle.open(
                contentFileUuid = item.meta.contentFileUuid,
                fileStore = fileStore,
                sessionManager = sessionManager,
                onBeforeFileWipe = { sessionRef?.closeRendererResources() }
            )
            var pfd: ParcelFileDescriptor? = null
            var renderer: PdfRenderer? = null
            try {
                pfd = ParcelFileDescriptor.open(handle.tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
                renderer = PdfRenderer(pfd)
                val created = PdfTempSession(fileHandle = handle, pfd = pfd, renderer = renderer)
                sessionRef = created
                created
            } catch (t: Throwable) {
                runCatching { renderer?.close() }
                runCatching { pfd?.close() }
                handle.close()
                throw t
            }
        }
    }
}
