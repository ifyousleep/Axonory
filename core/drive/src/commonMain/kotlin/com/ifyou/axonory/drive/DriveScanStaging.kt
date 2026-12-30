package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncCheckpoint
import com.ifyou.axonory.sync.SyncDigest
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncObject
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
enum class DriveScanMode { FULL, INCREMENTAL }

@HiddenFromObjC
enum class DriveScanPhase { FETCH_FENCING_TOKEN, INVENTORY, CATCH_UP, VERIFYING, READY_TO_COMMIT }

/** Metadata of one Drive listing or change entry queued inside the current page of a resumable scan. */
@HiddenFromObjC
data class DrivePendingEntry(val physicalId: String, val name: String, val size: Long?, val trashed: Boolean, val isChange: Boolean)

/** Persisted continuation of an unfinished scan, strictly separate from the confirmed checkpoint. */
@HiddenFromObjC
data class DriveScanRecord(
    val scanId: String,
    val binding: SyncBinding,
    val scope: String,
    val mode: DriveScanMode,
    val baseCheckpoint: SyncCheckpoint?,
    val phase: DriveScanPhase,
    val fencingToken: String?,
    val pageToken: String?,
    val afterPageNextToken: String?,
    val pageFinished: Boolean,
    val pendingEntries: List<DrivePendingEntry>,
    val candidateNewStartPageToken: String?,
    val candidateCatalogGeneration: String?,
    val candidateCheckpoint: SyncCheckpoint?,
    val totalObjects: Int,
    val totalBytes: Long,
    val totalPages: Int,
    val knownFingerprint: String = "",
    val verifyAfterLogicalId: String? = null,
    val verifyContextId: String? = null,
    val verifyRestarts: Int = 0,
)

/** Confirmed per-binding checkpoint pointer, catalog generation, optional publication freeze reason, and unconfirmed legacy recovery candidate. */
@HiddenFromObjC
data class DriveConfirmedState(
    val checkpoint: SyncCheckpoint?,
    val catalogGeneration: String?,
    val freezeReason: SyncFailure?,
    val pendingLegacyRecovery: SyncCheckpoint? = null,
    val pendingLegacyRecoveryDigests: Map<String, SyncDigest> = emptyMap(),
)

/**
 * Durability and recovery contract for bounded resumable Drive scanning.
 *
 * Implementations MUST uphold:
 * 1. Strict isolation by [SyncBinding] (provider, account, vault, incarnation).
 * 2. Complete separation between unfinished scan continuation/staged payloads and the confirmed checkpoint/catalog.
 * 3. Atomic per-binding persistence for [saveScan], [abortScan], [setFreezeReason], [recordLegacyRecoveryCandidate],
 *    [confirmLegacyRecovery], and [commitScan].
 * 4. Write-ahead ordering: callers write physical names, staged objects, seen page tokens, and dependency updates
 *    before [saveScan] advances past an entry or page, so replaying an uncommitted entry after crash is idempotent.
 * 5. Bounded-memory access via point lookups and sorted cursor pagination ([listStagedIds]) rather than loading the
 *    entire catalog or all staged bytes into RAM.
 * 6. Fail-closed behavior on corrupt active scan state: throw `TransportException(SyncFailure.RESET)` from [loadScan]
 *    without mutating confirmed state.
 *
 * This port is deliberately independent of real vault files, SBV3, or AXB1.
 */
@HiddenFromObjC
interface DriveScanStaging {
    fun confirmedState(binding: SyncBinding): DriveConfirmedState
    fun confirmedPhysicalName(binding: SyncBinding, physicalId: String): String?
    fun setFreezeReason(binding: SyncBinding, reason: SyncFailure)
    fun recordLegacyRecoveryCandidate(binding: SyncBinding, checkpoint: SyncCheckpoint, objects: Map<String, SyncDigest>)
    fun confirmLegacyRecovery(binding: SyncBinding, checkpoint: SyncCheckpoint, knownDigests: Map<String, SyncDigest>)

    fun loadScan(binding: SyncBinding): DriveScanRecord?
    fun saveScan(record: DriveScanRecord)
    fun abortScan(binding: SyncBinding, freezeReason: SyncFailure? = null)

    fun scanPhysicalName(binding: SyncBinding, scanId: String, physicalId: String): String?
    fun recordScanPhysicalName(binding: SyncBinding, scanId: String, physicalId: String, name: String)

    fun stagedDigest(binding: SyncBinding, scanId: String, logicalId: String): SyncDigest?
    fun putStagedObject(binding: SyncBinding, scanId: String, item: SyncObject, digest: SyncDigest)
    fun readStagedObject(binding: SyncBinding, scanId: String, logicalId: String): SyncObject?
    fun listStagedIds(binding: SyncBinding, scanId: String, afterLogicalId: String?, limit: Int): List<String>

    fun hasSeenPageToken(binding: SyncBinding, scanId: String, phase: DriveScanPhase, token: String): Boolean
    fun recordSeenPageToken(binding: SyncBinding, scanId: String, phase: DriveScanPhase, token: String)

    fun addPendingDependency(binding: SyncBinding, scanId: String, logicalId: String)
    fun resolvePendingDependency(binding: SyncBinding, scanId: String, logicalId: String)
    fun pendingDependencyCount(binding: SyncBinding, scanId: String): Int

    fun commitScan(binding: SyncBinding, scanId: String, checkpoint: SyncCheckpoint, catalogGeneration: String, scopedPrefix: String)
}

/** Reference in-memory [DriveScanStaging] partitioned per [SyncBinding] with defensive byte copies. */
@HiddenFromObjC
class InMemoryDriveScanStaging : DriveScanStaging {
    private class ConfirmedBucket {
        var checkpoint: SyncCheckpoint? = null
        var catalogGeneration: String? = null
        var freezeReason: SyncFailure? = null
        var pendingLegacyRecovery: SyncCheckpoint? = null
        var pendingLegacyRecoveryDigests: Map<String, SyncDigest> = emptyMap()
        val catalog = mutableMapOf<String, String>()
    }

    private class ActiveBucket(val scanId: String) {
        var record: DriveScanRecord? = null
        val physicalNames = mutableMapOf<String, String>()
        val digests = mutableMapOf<String, SyncDigest>()
        val payloads = mutableMapOf<String, ByteArray>()
        val seenTokens = mutableSetOf<Pair<DriveScanPhase, String>>()
        val pendingDependencies = mutableSetOf<String>()
    }

    private val confirmed = mutableMapOf<SyncBinding, ConfirmedBucket>()
    private val active = mutableMapOf<SyncBinding, ActiveBucket>()

    private fun confirmedBucket(binding: SyncBinding): ConfirmedBucket = confirmed.getOrPut(binding) { ConfirmedBucket() }

    private fun activeBucket(binding: SyncBinding, scanId: String): ActiveBucket {
        val existing = active[binding]
        if (existing != null) {
            if (existing.scanId != scanId) fail(SyncFailure.INCOMPLETE)
            return existing
        }
        return ActiveBucket(scanId).also { active[binding] = it }
    }

    private fun existingBucket(binding: SyncBinding, scanId: String): ActiveBucket? = active[binding]?.takeIf { it.scanId == scanId }

    override fun confirmedState(binding: SyncBinding): DriveConfirmedState {
        val bucket = confirmed[binding] ?: return DriveConfirmedState(null, null, null, null, emptyMap())
        return DriveConfirmedState(
            bucket.checkpoint,
            bucket.catalogGeneration,
            bucket.freezeReason,
            bucket.pendingLegacyRecovery,
            bucket.pendingLegacyRecoveryDigests,
        )
    }

    override fun confirmedPhysicalName(binding: SyncBinding, physicalId: String): String? = confirmed[binding]?.catalog?.get(physicalId)

    override fun setFreezeReason(binding: SyncBinding, reason: SyncFailure) {
        val bucket = confirmedBucket(binding)
        bucket.freezeReason = reason
        bucket.pendingLegacyRecovery = null
        bucket.pendingLegacyRecoveryDigests = emptyMap()
    }

    override fun recordLegacyRecoveryCandidate(binding: SyncBinding, checkpoint: SyncCheckpoint, objects: Map<String, SyncDigest>) {
        if (checkpoint.binding != binding) fail(SyncFailure.RESET)
        if (active[binding] != null) fail(SyncFailure.INCOMPLETE)
        val bucket = confirmedBucket(binding)
        if (bucket.catalogGeneration != null) fail(SyncFailure.RESET)
        if (objects.size > LEGACY_MAX_DOWNLOADS) fail(SyncFailure.LIMIT)
        if (objects.keys.any { !opaque.matches(it) }) invalid()
        bucket.pendingLegacyRecovery = checkpoint
        bucket.pendingLegacyRecoveryDigests = objects.toMap()
    }

    override fun confirmLegacyRecovery(binding: SyncBinding, checkpoint: SyncCheckpoint, knownDigests: Map<String, SyncDigest>) {
        if (checkpoint.binding != binding) fail(SyncFailure.RESET)
        if (active[binding] != null) fail(SyncFailure.INCOMPLETE)
        val bucket = confirmedBucket(binding)
        if (bucket.catalogGeneration != null || bucket.pendingLegacyRecovery != checkpoint) fail(SyncFailure.RESET)
        for ((id, expectedDigest) in bucket.pendingLegacyRecoveryDigests) {
            val supplied = knownDigests[id] ?: fail(SyncFailure.INCOMPLETE)
            if (supplied != expectedDigest) fail(SyncFailure.COLLISION)
        }
        bucket.freezeReason = null
        bucket.pendingLegacyRecovery = null
        bucket.pendingLegacyRecoveryDigests = emptyMap()
    }

    override fun loadScan(binding: SyncBinding): DriveScanRecord? = active[binding]?.record

    override fun saveScan(record: DriveScanRecord) {
        val bucket = activeBucket(record.binding, record.scanId)
        bucket.record = record.copy(pendingEntries = record.pendingEntries.toList())
    }

    override fun abortScan(binding: SyncBinding, freezeReason: SyncFailure?) {
        active.remove(binding)
        if (freezeReason != null) {
            val bucket = confirmedBucket(binding)
            bucket.freezeReason = freezeReason
            bucket.pendingLegacyRecovery = null
            bucket.pendingLegacyRecoveryDigests = emptyMap()
        }
    }

    override fun scanPhysicalName(binding: SyncBinding, scanId: String, physicalId: String): String? =
        existingBucket(binding, scanId)?.physicalNames?.get(physicalId)

    override fun recordScanPhysicalName(binding: SyncBinding, scanId: String, physicalId: String, name: String) {
        activeBucket(binding, scanId).physicalNames[physicalId] = name
    }

    override fun stagedDigest(binding: SyncBinding, scanId: String, logicalId: String): SyncDigest? =
        existingBucket(binding, scanId)?.digests?.get(logicalId)

    override fun putStagedObject(binding: SyncBinding, scanId: String, item: SyncObject, digest: SyncDigest) {
        if (item.binding != binding) fail(SyncFailure.RESET)
        val bucket = activeBucket(binding, scanId)
        bucket.digests[item.id] = digest
        bucket.payloads[item.id] = item.bytes()
    }

    override fun readStagedObject(binding: SyncBinding, scanId: String, logicalId: String): SyncObject? {
        val bytes = existingBucket(binding, scanId)?.payloads?.get(logicalId) ?: return null
        return SyncObject(binding, logicalId, bytes.copyOf())
    }

    override fun listStagedIds(binding: SyncBinding, scanId: String, afterLogicalId: String?, limit: Int): List<String> {
        if (limit <= 0) return emptyList()
        val bucket = existingBucket(binding, scanId) ?: return emptyList()
        return bucket.digests.keys
            .asSequence()
            .filter { afterLogicalId == null || it > afterLogicalId }
            .sorted()
            .take(limit)
            .toList()
    }

    override fun hasSeenPageToken(binding: SyncBinding, scanId: String, phase: DriveScanPhase, token: String): Boolean =
        existingBucket(binding, scanId)?.seenTokens?.contains(phase to token) == true

    override fun recordSeenPageToken(binding: SyncBinding, scanId: String, phase: DriveScanPhase, token: String) {
        activeBucket(binding, scanId).seenTokens += phase to token
    }

    override fun addPendingDependency(binding: SyncBinding, scanId: String, logicalId: String) {
        activeBucket(binding, scanId).pendingDependencies += logicalId
    }

    override fun resolvePendingDependency(binding: SyncBinding, scanId: String, logicalId: String) {
        existingBucket(binding, scanId)?.pendingDependencies?.remove(logicalId)
    }

    override fun pendingDependencyCount(binding: SyncBinding, scanId: String): Int =
        existingBucket(binding, scanId)?.pendingDependencies?.size ?: 0

    override fun commitScan(
        binding: SyncBinding,
        scanId: String,
        checkpoint: SyncCheckpoint,
        catalogGeneration: String,
        scopedPrefix: String,
    ) {
        val bucket = existingBucket(binding, scanId) ?: fail(SyncFailure.INCOMPLETE)
        val record = bucket.record ?: fail(SyncFailure.INCOMPLETE)
        val validCommit = record.binding == binding &&
            record.phase == DriveScanPhase.READY_TO_COMMIT &&
            record.candidateCheckpoint == checkpoint
        if (!validCommit || record.candidateCatalogGeneration != catalogGeneration) fail(SyncFailure.INCOMPLETE)
        val target = confirmedBucket(binding)
        if (record.mode == DriveScanMode.INCREMENTAL && target.freezeReason != null) fail(SyncFailure.RESET)
        val scoped = bucket.physicalNames.filterValues { it.startsWith(scopedPrefix) }
        if (record.mode == DriveScanMode.FULL) {
            target.catalog.clear()
            target.freezeReason = null
            target.pendingLegacyRecovery = null
            target.pendingLegacyRecoveryDigests = emptyMap()
        }
        target.catalog.putAll(scoped)
        target.checkpoint = checkpoint
        target.catalogGeneration = catalogGeneration
        active.remove(binding)
    }
}
