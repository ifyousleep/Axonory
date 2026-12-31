package com.ifyou.axonory.sync

import kotlin.native.HiddenFromObjC

private const val SHA256_HEX_LENGTH = 64

private fun isLowerHex(ch: Char): Boolean = ch in '0'..'9' || ch in 'a'..'f'

/** Size and lowercase SHA-256 digest of raw wire bytes for bounded duplicate detection. */
@HiddenFromObjC
data class SyncDigest(val size: Int, val sha256: String) {
    init {
        require(size >= 0 && sha256.length == SHA256_HEX_LENGTH)
        require(sha256.all(::isLowerHex))
    }

    companion object {
        fun of(bytes: ByteArray): SyncDigest = SyncDigest(bytes.size, syncSha256(bytes))
    }
}

/** Per-step limits for bounded resumable scanning and staged batch drainage. */
@HiddenFromObjC
data class SyncScanBudget(val maxObjects: Int = 64, val maxBytes: Int = 8 * 1024 * 1024, val maxPages: Int = 8) {
    init {
        require(maxObjects > 0 && maxBytes > 0 && maxPages > 0)
    }
}

@HiddenFromObjC
fun interface SyncCancellation {
    fun isCancelled(): Boolean
}

private val opaqueContextId = Regex("[A-Za-z0-9_-]{1,128}")

/** Extracts opaque logical publication IDs (such as parents or blobs) required before accepting an object. */
@HiddenFromObjC
fun interface SyncDependencyExtractor {
    val contextId: String?
        get() = null

    fun dependenciesOf(item: SyncObject): Set<String>

    companion object {
        val NONE: SyncDependencyExtractor = named("none") { emptySet() }

        fun named(contextId: String, extractor: SyncDependencyExtractor): SyncDependencyExtractor =
            NamedDependencyExtractor(contextId, extractor)
    }
}

private class NamedDependencyExtractor(override val contextId: String, private val delegate: SyncDependencyExtractor) :
    SyncDependencyExtractor {
    init {
        require(opaqueContextId.matches(contextId))
    }

    override fun dependenciesOf(item: SyncObject): Set<String> = delegate.dependenciesOf(item)
}

/** Streaming view over accepted logical history without forcing payloads into one RAM collection. */
@HiddenFromObjC
interface SyncKnownHistory {
    val binding: SyncBinding
    fun digestOf(id: String): SyncDigest?
    fun matches(item: SyncObject, digest: SyncDigest): Boolean = item.binding == binding && digestOf(item.id) == digest
    fun forEachId(action: (String) -> Unit)

    companion object {
        fun empty(binding: SyncBinding): SyncKnownHistory = EmptyKnownHistory(binding)

        fun of(binding: SyncBinding, items: Collection<SyncObject>): SyncKnownHistory {
            val objects = mutableMapOf<String, SyncObject>()
            val digests = mutableMapOf<String, SyncDigest>()
            for (item in items) {
                require(item.binding == binding)
                val existing = objects.put(item.id, item)
                if (existing != null) {
                    require(existing.matches(item))
                } else {
                    digests[item.id] = item.digest()
                }
            }
            return StaticKnownHistory(binding, objects, digests)
        }
    }
}

private class EmptyKnownHistory(override val binding: SyncBinding) : SyncKnownHistory {
    override fun digestOf(id: String): SyncDigest? = null
    override fun forEachId(action: (String) -> Unit) = Unit
}

private class StaticKnownHistory(
    override val binding: SyncBinding,
    private val objects: Map<String, SyncObject>,
    private val digests: Map<String, SyncDigest>,
) : SyncKnownHistory {
    override fun digestOf(id: String): SyncDigest? = digests[id]
    override fun matches(item: SyncObject, digest: SyncDigest): Boolean {
        val expected = objects[item.id] ?: return false
        return item.binding == binding && digests[item.id] == digest && expected.matches(item)
    }

    override fun forEachId(action: (String) -> Unit) {
        objects.keys.forEach(action)
    }
}

@HiddenFromObjC
data class SyncScanProgress(
    val objectsInStep: Int,
    val bytesInStep: Int,
    val pagesInStep: Int,
    val totalObjects: Int,
    val totalBytes: Long,
    val totalPages: Int,
    val pendingDependencies: Int,
) {
    init {
        require(objectsInStep >= 0 && bytesInStep >= 0 && pagesInStep >= 0)
        require(totalObjects >= 0 && totalBytes >= 0L && totalPages >= 0 && pendingDependencies >= 0)
    }
}

@HiddenFromObjC
sealed interface SyncScanStep {
    val scanId: String
    val progress: SyncScanProgress

    @HiddenFromObjC
    data class Portion(override val scanId: String, override val progress: SyncScanProgress) : SyncScanStep

    @HiddenFromObjC
    data class Complete(override val scanId: String, val checkpoint: SyncCheckpoint, override val progress: SyncScanProgress) : SyncScanStep
}

/** Bounded resumable scans with separate staging and explicit confirmation. */
@HiddenFromObjC
interface ResumableSyncTransport : SyncPublisher {
    val isPublicationFrozen: Boolean

    fun scanStep(
        after: SyncCheckpoint?,
        known: SyncKnownHistory,
        budget: SyncScanBudget = SyncScanBudget(),
        dependencies: SyncDependencyExtractor = SyncDependencyExtractor.NONE,
        cancellation: SyncCancellation = SyncCancellation { false },
    ): SyncScanStep

    fun readStagedBatch(scanId: String, afterLogicalId: String? = null, budget: SyncScanBudget = SyncScanBudget()): List<SyncObject>

    /** Supply a stable view of durably applied objects, independent of the scan staging area. */
    fun acknowledgeScan(scanId: String, checkpoint: SyncCheckpoint, applied: SyncKnownHistory)

    fun abortScan()
}
