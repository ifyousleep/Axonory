package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.Publication
import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncCheckpoint
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncKnownHistory
import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.SyncScanBudget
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
    override val binding: SyncBinding,
    val staging: InMemoryDriveScanStaging = InMemoryDriveScanStaging(),
    override val pendingPublication: Publication? = null,
    val applied: Map<String, SyncObject> = emptyMap(),
    val checkpoint: SyncCheckpoint? = null,
) : DriveExchangeSnapshot<Stage1BindingSnapshot> {
    val isPublicationFrozen: Boolean
        get() {
            if (staging.confirmedState(binding).freezeReason != null) return true
            return try {
                staging.loadScan(binding) != null
            } catch (_: TransportException) {
                true
            }
        }

    fun freezeReason(): SyncFailure? = staging.confirmedState(binding).freezeReason

    override fun copy(): Stage1BindingSnapshot = Stage1BindingSnapshot(
        binding = binding,
        staging = staging.snapshot(),
        pendingPublication = pendingPublication?.detached(),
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

/** Only the pending publication and the freeze reason of every binding. */
@HiddenFromObjC
fun encodeStage1RegistryState(snapshots: Collection<Stage1BindingSnapshot>): String =
    encodeExchangeState(snapshots.map { ExchangeEntry(it.binding, it.pendingPublication, it.freezeReason()) })

/** Null on any malformed, out-of-scope or duplicate entry (fail-closed without mixing bindings). */
@HiddenFromObjC
fun decodeStage1RegistryState(raw: String): Map<SyncBinding, Stage1BindingSnapshot>? {
    val entries = decodeExchangeState(raw) { it.vault == STAGE1_TEST_VAULT && it.incarnation == STAGE1_TEST_INCARNATION } ?: return null
    return entries.associate { entry ->
        val staging = InMemoryDriveScanStaging()
        entry.freeze?.let { staging.setFreezeReason(entry.binding, it) }
        entry.binding to Stage1BindingSnapshot(entry.binding, staging, entry.pending)
    }
}

/** See [DriveExchangeRegistry]. */
@HiddenFromObjC
class Stage1ExchangeRegistry : DriveExchangeRegistry<Stage1BindingSnapshot>(Stage1Codec)

private object Stage1Codec : DriveExchangeCodec<Stage1BindingSnapshot> {
    override fun empty(binding: SyncBinding) = Stage1BindingSnapshot(binding)
    override fun encode(snapshots: Collection<Stage1BindingSnapshot>) = encodeStage1RegistryState(snapshots)
    override fun decode(raw: String) = decodeStage1RegistryState(raw)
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
 * 2. The first [leaveNote] (or [initializeStore]) on an empty store writes a canonical deterministic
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

    fun prepareGenesisIfNeeded(
        snapshot: Stage1BindingSnapshot,
        http: DriveHttp,
        authorization: DriveAuthorization,
        wait: DriveWait = blockingWait,
    ): Stage1OperationOutcome {
        val working = snapshot.copy()
        if (working.pendingPublication != null) {
            return Stage1OperationOutcome(working, DriveRoundTripResult(DriveRoundTripStatus.OK, "pending"))
        }
        val transport = plaintextTransport(working, http, authorization, wait)
        return try {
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
            Stage1OperationOutcome(
                synced.withUpdates(pendingPublication = prepared),
                DriveRoundTripResult(DriveRoundTripStatus.OK, "prepared"),
            )
        } catch (error: TransportException) {
            failedOutcome(working, error.failure)
        }
    }

    fun prepareNote(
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
            return if (existing.item.binding != working.binding) {
                failedOutcome(working, SyncFailure.RESET)
            } else {
                Stage1OperationOutcome(working, DriveRoundTripResult(DriveRoundTripStatus.OK, "pending"))
            }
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
            Stage1OperationOutcome(
                ready.withUpdates(pendingPublication = prepared),
                DriveRoundTripResult(DriveRoundTripStatus.OK, "prepared"),
            )
        } catch (error: TransportException) {
            failedOutcome(working, error.failure)
        }
    }

    fun publishPending(
        snapshot: Stage1BindingSnapshot,
        http: DriveHttp,
        authorization: DriveAuthorization,
        wait: DriveWait = blockingWait,
    ): Stage1OperationOutcome {
        val working = snapshot.copy()
        val pending = working.pendingPublication ?: return failedOutcome(working, SyncFailure.INVALID_DATA)
        if (pending.item.binding != working.binding) {
            return failedOutcome(working, SyncFailure.RESET)
        }
        val transport = plaintextTransport(working, http, authorization, wait)
        return publishPrepared(working, pending, transport, http, authorization, wait)
    }

    fun initializeStore(
        snapshot: Stage1BindingSnapshot,
        http: DriveHttp,
        authorization: DriveAuthorization,
        wait: DriveWait = blockingWait,
        onPrepared: (Stage1BindingSnapshot) -> Unit = {},
    ): Stage1OperationOutcome {
        val prepared = prepareGenesisIfNeeded(snapshot, http, authorization, wait)
        if (prepared.result.status != DriveRoundTripStatus.OK || prepared.result.detail == "initialized") {
            return prepared
        }
        if (prepared.result.detail == "prepared") {
            onPrepared(prepared.snapshot.copy())
        }
        return publishPending(prepared.snapshot, http, authorization, wait)
    }

    fun leaveNote(
        snapshot: Stage1BindingSnapshot,
        platform: String,
        timestamp: Long,
        http: DriveHttp,
        authorization: DriveAuthorization,
        wait: DriveWait = blockingWait,
        logicalId: String = opaqueId("xd"),
        onPrepared: (Stage1BindingSnapshot) -> Unit = {},
    ): Stage1OperationOutcome {
        var working = snapshot.copy()
        if (working.pendingPublication != null) {
            return publishPending(working, http, authorization, wait)
        }
        if (platform != "android" && platform != "macos") {
            return failedOutcome(working, SyncFailure.INVALID_DATA)
        }
        val genesisStep = initializeStore(working, http, authorization, wait, onPrepared)
        if (genesisStep.result.status != DriveRoundTripStatus.OK) return genesisStep
        working = genesisStep.snapshot
        val noteStep = prepareNote(working, platform, timestamp, http, authorization, wait, logicalId)
        if (noteStep.result.status != DriveRoundTripStatus.OK) return noteStep
        onPrepared(noteStep.snapshot.copy())
        return publishPending(noteStep.snapshot, http, authorization, wait)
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
            val nextApplied = if (publication.item.id == STAGE1_GENESIS_ID) {
                current.applied + (STAGE1_GENESIS_ID to publication.item)
            } else {
                current.applied
            }
            // Create receipts never advance the read checkpoint.
            val cleared = current.withUpdates(pendingPublication = null, applied = nextApplied)
            Stage1OperationOutcome(cleared, DriveRoundTripResult(DriveRoundTripStatus.OK, detail))
        } catch (error: TransportException) {
            failedOutcome(current.withUpdates(pendingPublication = publication), error.failure)
        }
    }

    private fun performPull(working: Stage1BindingSnapshot, transport: DriveTransport, budget: SyncScanBudget): Stage1BindingSnapshot {
        val after = if (transport.isPublicationFrozen) null else working.checkpoint
        val known = working.knownHistory()
        val pulled = transport.pull(after, known, working.applied, budget)
        return working.withUpdates(applied = pulled.applied, checkpoint = pulled.checkpoint)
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
