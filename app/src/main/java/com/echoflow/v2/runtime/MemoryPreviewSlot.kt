package com.echoflow.v2.runtime

/** Owns one small preview. Callers may copy it under the lock, never borrow its lifetime. */
class MemoryPreviewSlot<T : AutoCloseable> : AutoCloseable {
    private var value: T? = null
    private var closed = false
    @Synchronized fun replace(next: T?) {
        if (closed) { next?.close(); return }
        if (value === next) return
        val previous = value; value = next
        previous?.close()
    }
    @Synchronized fun <R> read(block: (T?) -> R): R = block(value)
    @Synchronized fun take(): T? = value.also { value = null }
    fun clear() = replace(null)
    @Synchronized override fun close() { if (!closed) { clear(); closed = true } }
}
