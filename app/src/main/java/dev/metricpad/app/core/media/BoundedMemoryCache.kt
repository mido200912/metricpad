package dev.metricpad.app.core.media

/**
 * Thread-safe, byte-budgeted LRU cache with zero Android dependencies so cache eviction
 * behavior and vault-lock clearing can be unit-tested directly on the JVM.
 */
class BoundedMemoryCache<V : Any>(
    private val maxBytes: Int,
    private val sizeOf: (V) -> Int
) {
    init {
        require(maxBytes > 0) { "maxBytes must be positive" }
    }

    private val entries = LinkedHashMap<String, V>(32, 0.75f, true)
    private var currentBytes = 0

    @Synchronized
    fun get(key: String): V? = entries[key]

    @Synchronized
    fun put(key: String, value: V) {
        val valueSize = sizeOf(value).coerceAtLeast(1)
        if (valueSize > maxBytes) {
            remove(key)
            return
        }
        val previous = entries.put(key, value)
        if (previous != null) {
            currentBytes -= sizeOf(previous).coerceAtLeast(1)
        }
        currentBytes += valueSize
        trimToSize()
    }

    @Synchronized
    fun remove(key: String): V? {
        val removed = entries.remove(key)
        if (removed != null) {
            currentBytes -= sizeOf(removed).coerceAtLeast(1)
        }
        return removed
    }

    @Synchronized
    fun evictAll() {
        entries.clear()
        currentBytes = 0
    }

    @Synchronized
    fun sizeCount(): Int = entries.size

    @Synchronized
    fun sizeBytes(): Int = currentBytes

    private fun trimToSize() {
        val iterator = entries.entries.iterator()
        while (currentBytes > maxBytes && iterator.hasNext()) {
            val eldest = iterator.next()
            currentBytes -= sizeOf(eldest.value).coerceAtLeast(1)
            iterator.remove()
        }
    }
}
