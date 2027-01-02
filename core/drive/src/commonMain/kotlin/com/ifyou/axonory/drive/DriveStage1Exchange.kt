package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.Publication
import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncCheckpoint
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncKnownHistory
import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.SyncScanBudget
import com.ifyou.axonory.sync.SyncScanStep
import com.ifyou.axonory.sync.TransportException
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
const val STAGE1_TEST_VAULT = "stage1test"

@HiddenFromObjC
const val STAGE1_TEST_INCARNATION = "plain"

@HiddenFromObjC
fun stage1Binding(account: String, project: String = AXONORY_GOOGLE_PROJECT): SyncBinding =
    SyncBinding(project, account, STAGE1_TEST_VAULT, STAGE1_TEST_INCARNATION)

@HiddenFromObjC
fun defaultDriveWait(): DriveWait = blockingWait

/**
 * Detached per-binding state for Stage 1 synthetic exchange.
 * Always copied deeply before crossing between the single write owner and detached network I/O.
 */
@HiddenFromObjC
class Stage1BindingSnapshot(
    val binding: SyncBinding,
    val staging: InMemoryDriveScanStaging = InMemoryDriveScanStaging(),
    val pendingPublication: Publication? = null,
    val applied: Map<String, SyncObject> = emptyMap(),
    val checkpoint: SyncCheckpoint? = null,
) {
    val isPublicationFrozen: Boolean
        get() {
            if (staging.confirmedState(binding).freezeReason != null) return true
            return try {
                staging.loadScan(binding) != null
            } catch (_: TransportException) {
                true
            }
        }

    fun copy(): Stage1BindingSnapshot = Stage1BindingSnapshot(
        binding = binding,
        staging = staging.snapshot(),
        pendingPublication = pendingPublication?.let {
            Publication(SyncObject(it.item.binding, it.item.id, it.item.bytes()), it.allocation)
        },
        applied = applied.mapValues { (_, obj) -> SyncObject(obj.binding, obj.id, obj.bytes()) },
        checkpoint = checkpoint,
    )

    fun hasGenesis(): Boolean = applied[STAGE1_GENESIS_ID]?.let { decodeStage1Genesis(it.bytes(), binding) } == true

    fun appliedNotes(): List<Stage1TestNote> = applied.entries
        .filter { it.key != STAGE1_GENESIS_ID }
        .mapNotNull { (_, obj) -> decodeStage1TestNote(obj.bytes()) }

    fun knownHistory(): SyncKnownHistory = SyncKnownHistory.of(binding, applied.values)

    internal fun withUpdates(
        staging: InMemoryDriveScanStaging = this.staging,
        pendingPublication: Publication? = this.pendingPublication,
        applied: Map<String, SyncObject> = this.applied,
        checkpoint: SyncCheckpoint? = this.checkpoint,
    ) = Stage1BindingSnapshot(binding, staging, pendingPublication, applied, checkpoint)
}

/**
 * Owner-confined registry of Stage 1 exchange state, strictly partitioned by [SyncBinding]
 * (provider project, verified account permission ID, vault alias, incarnation).
 * Must be accessed only from the single write owner queue.
 */
@HiddenFromObjC
class Stage1ExchangeRegistry {
    private class Bucket(var snapshot: Stage1BindingSnapshot, var inFlight: Boolean = false)

    private val buckets = mutableMapOf<SyncBinding, Bucket>()

    private fun bucket(binding: SyncBinding): Bucket = buckets.getOrPut(binding) { Bucket(Stage1BindingSnapshot(binding)) }

    /** Marks [binding] in flight and returns a detached deep copy, or null if already in flight. */
    fun begin(binding: SyncBinding): Stage1BindingSnapshot? {
        val target = bucket(binding)
        if (target.inFlight) return null
        target.inFlight = true
        return target.snapshot.copy()
    }

    /** Commits the completed detached snapshot under its binding and clears the in-flight flag. */
    fun commit(snapshot: Stage1BindingSnapshot) {
        val target = bucket(snapshot.binding)
        target.snapshot = snapshot.copy()
        target.inFlight = false
    }

    fun abort(binding: SyncBinding) {
        buckets[binding]?.inFlight = false
    }

    fun snapshot(binding: SyncBinding): Stage1BindingSnapshot = bucket(binding).snapshot.copy()

    fun hasPendingPublication(binding: SyncBinding): Boolean = buckets[binding]?.snapshot?.pendingPublication != null
}

@HiddenFromObjC
class Stage1OperationOutcome(val snapshot: Stage1BindingSnapshot, val result: DriveRoundTripResult, val failure: SyncFailure? = null)

/**
 * Stateless Stage 1 synthetic exchange running exclusively over [DriveTransport] in
 * [DriveObjectNamespace.STAGE1_PLAINTEXT] (`ax1p.`). Never reads, writes, or deletes `ax1.` objects.
 *
 * ## Simultaneous first creation contract
 * 1. The synthetic store uses flat immutable `ax1p.` objects with no mutable shared manifest and no
 *    compare-and-swap assumption.
 * 2. Both clients may initialize an empty store concurrently. Each writes a canonical deterministic
 *    [STAGE1_GENESIS_ID] marker (`ax1p.<vault>.<incarnation>.genesis`) containing only version, vault,
 *    incarnation, and SHA-256 checksum (no timestamps, randomness, or account identifiers).
 * 3. Each client writes its own synthetic notes under distinct client-generated logical IDs; neither
 *    client overwrites the other or selects winners by arrival order or timestamp.
 * 4. If both genesis creates race past listing visibility, two physical `genesis` files hold identical
 *    canonical bytes and coalesce into a single logical [STAGE1_GENESIS_ID] object on scan. Divergent
 *    bytes under the same logical ID fail closed with [SyncFailure.COLLISION] and freeze publication.
 * 5. Create receipts never advance the read checkpoint; convergence happens through full/incremental
 *    resumable scans (`syncPull`) and `acknowledgeScan`.
 */
@HiddenFromObjC
object Stage1SyntheticExchange {
    fun syncPull(
        snapshot: Stage1BindingSnapshot,
        http: DriveHttp,
        authorization: DriveAuthorization,
        wait: DriveWait = blockingWait,
        budget: SyncScanBudget = SyncScanBudget(),
    ): Stage1OperationOutcome {
        val working = snapshot.copy()
        val transport = plaintextTransport(working, http, authorization, wait)
        return try {
            val next = performPull(working, transport, budget)
            Stage1OperationOutcome(next, DriveRoundTripResult(DriveRoundTripStatus.OK, next.applied.size.toString()))
        } catch (error: TransportException) {
            failedOutcome(working, error.failure)
        }
    }

    fun initializeStore(
        snapshot: Stage1BindingSnapshot,
        http: DriveHttp,
        authorization: DriveAuthorization,
        wait: DriveWait = blockingWait,
    ): Stage1OperationOutcome {
        val working = snapshot.copy()
        val transport = plaintextTransport(working, http, authorization, wait)
        return try {
            val pending = working.pendingPublication
            if (pending != null) {
                return publishPrepared(working, pending, transport, http, authorization, wait)
            }
            val synced = if (working.checkpoint == null || transport.isPublicationFrozen) {
                performPull(working, transport, SyncScanBudget())
            } else {
                working
            }
            if (synced.hasGenesis()) {
                return Stage1OperationOutcome(synced, DriveRoundTripResult(DriveRoundTripStatus.OK, "initialized"))
            }
            val genesis = SyncObject(synced.binding, STAGE1_GENESIS_ID, encodeStage1Genesis(synced.binding))
            val prepared = plaintextTransport(synced, http, authorization, wait).prepare(genesis)
            val retained = synced.withUpdates(pendingPublication = prepared)
            publishPrepared(retained, prepared, plaintextTransport(retained, http, authorization, wait), http, authorization, wait)
        } catch (error: TransportException) {
            failedOutcome(working, error.failure)
        }
    }

    fun leaveNote(
        snapshot: Stage1BindingSnapshot,
        platform: String,
        timestamp: Long,
        http: DriveHttp,
        authorization: DriveAuthorization,
        wait: DriveWait = blockingWait,
        logicalId: String = opaqueId("xd"),
    ): Stage1OperationOutcome {
        val working = snapshot.copy()
        val existing = working.pendingPublication
        if (existing != null) {
            if (existing.item.binding != working.binding) {
                return failedOutcome(working, SyncFailure.RESET)
            }
            val transport = plaintextTransport(working, http, authorization, wait)
            return publishPrepared(working, existing, transport, http, authorization, wait)
        }
        if (platform != "android" && platform != "macos") {
            return failedOutcome(working, SyncFailure.INVALID_DATA)
        }
        val transport = plaintextTransport(working, http, authorization, wait)
        return try {
            val ready = if (transport.isPublicationFrozen) {
                performPull(working, transport, SyncScanBudget())
            } else {
                working
            }
            val prepared = plaintextTransport(ready, http, authorization, wait)
                .prepare(SyncObject(ready.binding, logicalId, encodeStage1TestNote(platform, timestamp)))
            val retained = ready.withUpdates(pendingPublication = prepared)
            publishPrepared(retained, prepared, plaintextTransport(retained, http, authorization, wait), http, authorization, wait)
        } catch (error: TransportException) {
            failedOutcome(working, error.failure)
        }
    }

    fun readOtherNote(
        snapshot: Stage1BindingSnapshot,
        localPlatform: String,
        http: DriveHttp,
        authorization: DriveAuthorization,
        wait: DriveWait = blockingWait,
    ): Stage1OperationOutcome {
        val working = snapshot.copy()
        val readOnly = Stage1BindingSnapshot(working.binding)
        val transport = plaintextTransport(readOnly, http, authorization, wait)
        return try {
            val scanned = performPull(readOnly, transport, SyncScanBudget())
            val newest = scanned.appliedNotes()
                .filter { it.platform != localPlatform }
                .maxByOrNull { it.timestamp }
                ?: return Stage1OperationOutcome(working, DriveRoundTripResult(DriveRoundTripStatus.FAILED, "none"))
            Stage1OperationOutcome(working, DriveRoundTripResult(DriveRoundTripStatus.OK, "${newest.platform}:${newest.timestamp}"))
        } catch (error: TransportException) {
            failedOutcome(working, error.failure)
        }
    }

    fun roundTrip(
        snapshot: Stage1BindingSnapshot,
        note: ByteArray,
        http: DriveHttp,
        authorization: DriveAuthorization,
        wait: DriveWait = blockingWait,
    ): Stage1OperationOutcome {
        val working = snapshot.copy()
        val result = DriveNoteRoundTrip(working.binding, http, authorization, wait).run(note)
        return Stage1OperationOutcome(working, result)
    }

    fun deleteAll(
        snapshot: Stage1BindingSnapshot,
        http: DriveHttp,
        authorization: DriveAuthorization,
        wait: DriveWait = blockingWait,
    ): Stage1OperationOutcome {
        val working = snapshot.copy()
        val result = DriveCrossDeviceNotes(working.binding, http, authorization, wait).deleteAll()
        val next = if (result.status == DriveRoundTripStatus.OK) Stage1BindingSnapshot(working.binding) else working
        return Stage1OperationOutcome(next, result)
    }

    private fun publishPrepared(
        working: Stage1BindingSnapshot,
        publication: Publication,
        transport: DriveTransport,
        http: DriveHttp,
        authorization: DriveAuthorization,
        wait: DriveWait,
    ): Stage1OperationOutcome {
        var current = working
        return try {
            if (transport.isPublicationFrozen) {
                current = performPull(current, transport, SyncScanBudget())
            }
            val activeTransport = plaintextTransport(current, http, authorization, wait)
            activeTransport.publish(publication)
            val detail = publishedDetail(publication)
            val cleared = current.withUpdates(pendingPublication = null)
            Stage1OperationOutcome(cleared, DriveRoundTripResult(DriveRoundTripStatus.OK, detail))
        } catch (error: TransportException) {
            failedOutcome(current.withUpdates(pendingPublication = publication), error.failure)
        }
    }

    private fun performPull(working: Stage1BindingSnapshot, transport: DriveTransport, budget: SyncScanBudget): Stage1BindingSnapshot {
        val after = if (transport.isPublicationFrozen) null else working.checkpoint
        val known = working.knownHistory()
        var step = transport.scanStep(after, known, budget)
        while (step is SyncScanStep.Portion) {
            step = transport.scanStep(after, known, budget)
        }
        val done = step as SyncScanStep.Complete
        val nextApplied = working.applied.toMutableMap()
        var cursor: String? = null
        while (true) {
            val batch = transport.readStagedBatch(done.scanId, cursor, budget)
            if (batch.isEmpty()) break
            for (item in batch) {
                val existing = nextApplied[item.id]
                if (existing != null && !existing.matches(item)) fail(SyncFailure.COLLISION)
                nextApplied[item.id] = item
                cursor = item.id
            }
        }
        transport.acknowledgeScan(done.scanId, done.checkpoint, SyncKnownHistory.of(working.binding, nextApplied.values))
        return working.withUpdates(applied = nextApplied, checkpoint = done.checkpoint)
    }

    private fun publishedDetail(publication: Publication): String {
        if (publication.item.id == STAGE1_GENESIS_ID) return "genesis"
        val note = decodeStage1TestNote(publication.item.bytes())
        return if (note != null) "${note.platform}:${note.timestamp}" else publication.item.id
    }

    private fun plaintextTransport(snapshot: Stage1BindingSnapshot, http: DriveHttp, authorization: DriveAuthorization, wait: DriveWait) =
        DriveTransport(
            binding = snapshot.binding,
            http = http,
            authorization = authorization,
            staging = snapshot.staging,
            wait = wait,
            namespace = DriveObjectNamespace.STAGE1_PLAINTEXT,
        )

    private fun failedOutcome(snapshot: Stage1BindingSnapshot, failure: SyncFailure): Stage1OperationOutcome {
        val status = if (failure == SyncFailure.AUTHORIZATION) {
            DriveRoundTripStatus.AUTHORIZATION
        } else {
            DriveRoundTripStatus.FAILED
        }
        return Stage1OperationOutcome(snapshot, DriveRoundTripResult(status, failure.name), failure)
    }
}
