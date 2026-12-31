package com.ifyou.axonory.sync

import kotlin.native.HiddenFromObjC

/** Provider instance, stable account and opaque vault/incarnation aliases. */
@HiddenFromObjC
data class SyncBinding(val provider: String, val account: String, val vault: String, val incarnation: String) {
    init {
        require(listOf(provider, account, vault, incarnation).none(String::isBlank))
    }
}

@HiddenFromObjC
data class SyncCheckpoint(val binding: SyncBinding, val token: String)

@HiddenFromObjC
data class SyncBatch(val objects: List<SyncObject>, val checkpoint: SyncCheckpoint)

/** Stable publication identity and exact wire bytes. No interpretation or authentication here. */
@HiddenFromObjC
class SyncObject(val binding: SyncBinding, val id: String, bytes: ByteArray) {
    private val content = bytes.copyOf()
    val size get() = content.size
    fun bytes() = content.copyOf()
    fun digest(): SyncDigest = SyncDigest.of(content)
    fun matches(other: SyncObject) = binding == other.binding && id == other.id && content.contentEquals(other.content)
}

/** Retain this whole attempt across retries, including any provider-specific allocation. */
@HiddenFromObjC
class Publication(val item: SyncObject, val allocation: String)

@HiddenFromObjC
enum class SyncFailure {
    AUTHORIZATION,
    ACCESS,
    QUOTA,
    TRANSIENT,
    UNKNOWN_PUBLICATION,
    COLLISION,
    RESET,
    INCOMPLETE,
    INVALID_DATA,
    LIMIT,
    CANCELLED,
}

@HiddenFromObjC
class TransportException(val failure: SyncFailure) : Exception(failure.name)

/**
 * Worker-only, serialized per session. Failures throw TransportException. No operation acknowledges local state.
 */
@HiddenFromObjC
interface SyncPublisher {
    val binding: SyncBinding
    fun prepare(item: SyncObject): Publication

    /** Success confirms exact read-back only. On uncertainty replay the same publication. */
    fun publish(publication: Publication)
}

/**
 * Null starts full inventory. Return a complete bounded batch or fail, never expose an intermediate page.
 * Compare with retained history even on incremental reads. A provider without a feed may always rescan.
 */
@HiddenFromObjC
interface SyncTransport : SyncPublisher {
    fun read(after: SyncCheckpoint?, known: Collection<SyncObject>): SyncBatch
}
