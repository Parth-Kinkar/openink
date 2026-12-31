package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.LayerRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Version of the visibility decisions used to create a derived text cache. It ignores names,
 * lock state, and layer ordering (recognition follows writing chronology). The default all-
 * visible path keeps the original index signatures. If Notes is hidden, unknown membership
 * and newly recognized layer ids must be distinguished as well.
 */
internal fun LayerRegistry.readVisibilityKey(): String {
    if (layers.all { it.visible }) return ""
    val canonical = layers.sortedBy { it.id }.joinToString(";") { "${it.id}:${it.visible}" }
    return MessageDigest.getInstance("SHA-256")
        .digest(canonical.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
}

private const val VISIBILITY_MARK = "|layer-visibility-v1:"
internal fun visibleSignature(original: String, key: String): String =
    if (key.isEmpty()) original else original + VISIBILITY_MARK + key

internal fun signatureMatchesVisibility(signature: String, key: String): Boolean =
    if (key.isEmpty()) VISIBILITY_MARK !in signature else signature.endsWith(VISIBILITY_MARK + key)

/**
 * Disk consumers must fail closed while an editor's visibility change is waiting for its
 * serialized save. Each request has an identity so an older save cannot clear a newer hide.
 * This state is only a process-local guard; the registry is still the durable source of truth.
 */
internal object PendingLayerReads {
    private val next = AtomicLong()
    private data class Pending(val token: Long, val desiredVisibility: String?)
    private val pending = ConcurrentHashMap<String, Pending>()
    // A long index write for one notebook must not block a pen/visibility event in another.
    private val locks = ConcurrentHashMap<String, Any>()
    private fun lock(id: String) = locks.computeIfAbsent(id) { Any() }
    private val _versions = MutableStateFlow<Map<String, Long>>(emptyMap())
    val versions = _versions.asStateFlow()

    fun begin(id: String, desiredVisibility: String? = null): Long = synchronized(lock(id)) {
        next.incrementAndGet().also { token ->
            pending[id] = Pending(token, desiredVisibility)
            _versions.update { it + (id to token) }
        }
    }

    fun pending(id: String): Boolean = pending.containsKey(id)
    /** Null visibility marks a native replacement, not a normal editor layer save. */
    fun replacing(id: String): Boolean = pending[id]?.let { it.desiredVisibility == null } == true
    fun token(id: String): Long? = pending[id]?.token
    fun version(id: String): Long? = _versions.value[id]

    fun saved(id: String, token: Long?) = synchronized(lock(id)) {
        if (token != null && pending[id]?.token == token) {
            pending.remove(id)
            _versions.update { it + (id to next.incrementAndGet()) }
        }
    }

    /** A reopened editor may recover a registry that was saved but whose derived thumbnail
     * write failed. Reconfirm only the exact pending visibility, never a partial ZIP restore. */
    fun recoveredRegistry(id: String, key: String, expectedToken: Long? = token(id)) = synchronized(lock(id)) {
        pending[id]?.takeIf { it.desiredVisibility == key && it.token == expectedToken }?.let { saved(id, it.token) }
    }

    /** A stale indexer cannot publish between begin() and a replacement's cache invalidation. */
    fun publishIfUnchanged(id: String, version: Long?, publish: () -> Unit): Boolean = synchronized(lock(id)) {
        if (pending(id) || this.version(id) != version) return@synchronized false
        publish()
        true
    }
}

/** A UI cache can survive a notebook visit. Keep unrelated hits, but never reuse content
 * obtained before that notebook's layer-save/replacement generation changed. */
internal data class VersionedNotebookResults<T>(
    val versions: Map<String, Long> = emptyMap(),
    val values: Map<String, T> = emptyMap(),
) {
    fun current(currentVersions: Map<String, Long>): Map<String, T> =
        values.filterKeys { versions[it] == currentVersions[it] }
}
