package dev.metricpad.app.core.storage

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class SweepReport(
    val removedPartFiles: Int,
    val removedTempEntries: Int
)

/**
 * Manages encrypted content and thumbnail blobs under `filesDir/store/<uuid>.bin`.
 *
 * Staging rule: active imports always write to `<uuid>.bin.part` first and atomically
 * move to `<uuid>.bin` only after encryption and SHA-256 verification pass.
 *
 * Startup sweeper rule: ONLY `*.part` staging files and temporary directories are cleaned.
 * Committed `*.bin` files are NEVER swept automatically because locked sibling vault slots
 * share the same `store/` directory and their manifest rows cannot be read while locked.
 */
class VaultFileStore(
    filesDir: File,
    noBackupFilesDir: File,
    private val cacheDir: File? = null
) {
    val storeDir: File = File(filesDir, STORE_DIR_NAME)
    val tempDir: File = File(noBackupFilesDir, TEMP_DIR_NAME)

    fun ensureDirs() {
        storeDir.mkdirs()
        tempDir.mkdirs()
    }

    fun partFile(uuid: String): File {
        validateUuid(uuid)
        storeDir.mkdirs()
        return File(storeDir, "$uuid$PART_SUFFIX")
    }

    fun finalFile(uuid: String): File {
        validateUuid(uuid)
        storeDir.mkdirs()
        return File(storeDir, "$uuid$BLOB_SUFFIX")
    }

    fun commitPartAtomically(uuid: String): File {
        val src = partFile(uuid)
        val dst = finalFile(uuid)
        require(src.exists()) { "Staging part file missing for $uuid" }
        try {
            Files.move(
                src.toPath(),
                dst.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        return dst
    }

    fun deletePart(uuid: String) {
        val file = partFile(uuid)
        if (file.exists()) {
            file.delete()
        }
    }

    /**
     * Best-effort header wipe before unlinking a user-deleted encrypted blob.
     * Note: on flash/SSD storage with wear-leveling and copy-on-write filesystems,
     * overwriting blocks is defense-in-depth hygiene on top of AES-256-GCM encryption
     * rather than guaranteed physical media erasure.
     */
    fun secureDeleteBlob(uuid: String): Boolean {
        val file = finalFile(uuid)
        if (!file.exists()) return true
        runCatching {
            RandomAccessFile(file, "rw").use { raf ->
                val len = raf.length()
                val overwriteLen = minOf(len, HEADER_WIPE_BYTES.toLong()).toInt()
                if (overwriteLen > 0) {
                    raf.seek(0L)
                    raf.write(ByteArray(overwriteLen))
                }
                raf.setLength(0L)
                raf.fd.sync()
            }
        }
        return file.delete()
    }

    /**
     * Removes orphaned `*.part` staging files and temporary directories on app startup.
     * Never deletes `*.bin` files to avoid destroying files belonging to another locked vault slot.
     */
    fun sweepStartupOrphans(isImportActive: () -> Boolean): SweepReport {
        if (isImportActive()) {
            return SweepReport(removedPartFiles = 0, removedTempEntries = 0)
        }
        var removedParts = 0
        var removedTemps = 0

        if (storeDir.exists() && storeDir.isDirectory) {
            storeDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(PART_SUFFIX)) {
                    if (file.delete()) {
                        removedParts++
                    }
                }
            }
        }

        if (tempDir.exists() && tempDir.isDirectory) {
            tempDir.listFiles()?.forEach { entry ->
                if (entry.deleteRecursively()) {
                    removedTemps++
                }
            }
        }

        cacheDir?.takeIf { it.exists() && it.isDirectory }?.let { dir ->
            dir.listFiles()?.forEach { entry ->
                if (entry.deleteRecursively()) {
                    removedTemps++
                }
            }
        }

        return SweepReport(removedPartFiles = removedParts, removedTempEntries = removedTemps)
    }

    private fun validateUuid(uuid: String) {
        require(UUID_PATTERN.matches(uuid)) { "Unsafe blob identifier" }
    }

    companion object {
        private const val STORE_DIR_NAME = "store"
        private const val TEMP_DIR_NAME = "tmp"
        private const val BLOB_SUFFIX = ".bin"
        private const val PART_SUFFIX = ".bin.part"
        private const val HEADER_WIPE_BYTES = 4096
        private val UUID_PATTERN = Regex("^[a-fA-F0-9-]{8,64}$")
    }
}
