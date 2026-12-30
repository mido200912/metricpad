package dev.metricpad.app.core.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.metricpad.app.core.crypto.ChunkedFileReader
import dev.metricpad.app.core.crypto.CryptoBytes
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bounded in-memory thumbnail cache backed by encrypted `.bin` thumbnail files.
 * Decrypts directly into memory and evicts all references immediately when the vault locks.
 */
class ThumbnailCache(
    private val fileStore: VaultFileStore,
    private val sessionManager: VaultSessionManager,
    maxBytes: Int = defaultBudgetBytes()
) {
    private val cache = BoundedMemoryCache<Bitmap>(
        maxBytes = maxBytes,
        sizeOf = { bmp -> bmp.allocationByteCount.coerceAtLeast(1) }
    )

    init {
        sessionManager.addOnLockListener { evictAll() }
    }

    fun getCached(thumbFileUuid: String): Bitmap? = cache.get(thumbFileUuid)

    suspend fun loadThumbnail(thumbFileUuid: String): Bitmap? {
        cache.get(thumbFileUuid)?.let { return it }

        return withContext(Dispatchers.IO) {
            val file = fileStore.finalFile(thumbFileUuid)
            if (!file.exists()) return@withContext null

            val bitmap = try {
                sessionManager.withActiveDek { _, dek ->
                    ChunkedFileReader.open(file, dek).use { reader ->
                        val bytes = reader.decryptToBytes(maxBytes = MAX_THUMB_BYTES)
                        try {
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        } finally {
                            CryptoBytes.wipe(bytes)
                        }
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                null
            }

            if (bitmap != null) {
                // Only cache if the vault is still unlocked after decryption finished.
                val stillUnlocked = sessionManager.withActiveDek { _, _ -> true } == true
                if (stillUnlocked) {
                    cache.put(thumbFileUuid, bitmap)
                } else {
                    return@withContext null
                }
            }
            bitmap
        }
    }

    fun evict(thumbFileUuid: String) {
        cache.remove(thumbFileUuid)
    }

    /**
     * Drops all strong bitmap references for GC without calling `Bitmap.recycle()`, avoiding
     * Compose Canvas draw races during rapid lock transitions.
     */
    fun evictAll() {
        cache.evictAll()
    }

    companion object {
        private const val MAX_CACHE_BYTES = 24 * 1024 * 1024 // 24 MiB cap
        private const val MAX_THUMB_BYTES = 4L * 1024L * 1024L

        fun defaultBudgetBytes(): Int {
            val tenthHeap = (Runtime.getRuntime().maxMemory() / 10L)
                .coerceIn(4L * 1024L * 1024L, MAX_CACHE_BYTES.toLong())
            return tenthHeap.toInt()
        }
    }
}
