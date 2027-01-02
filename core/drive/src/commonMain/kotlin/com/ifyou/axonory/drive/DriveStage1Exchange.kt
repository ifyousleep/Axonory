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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
const val STAGE1_TEST_VAULT = "stage1test"

@HiddenFromObjC
const val STAGE1_TEST_INCARNATION = "plain"

private const val STAGE1_STATE_VERSION = 1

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

    fun freezeReason(): SyncFailure? = staging.confirmedState(binding).freezeReason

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
 * Encodes only durable Stage 1 retry state (pending publication and freeze reason per binding).
 * Never stores OAuth tokens or vault files.
 */
@HiddenFromObjC
fun encodeStage1RegistryState(snapshots: Collection<Stage1BindingSnapshot>): String = buildJsonObject {
    put("v", JsonPrimitive(STAGE1_STATE_VERSION))
    put(
        "entries",
        buildJsonArray {
            for (snapshot in snapshots) {
                val pending = snapshot.pendingPublication
                val freeze = snapshot.freezeReason()
                if (pending == null && freeze == null) continue
                add(encodeStage1Entry(snapshot.binding, pending, freeze))
            }
        },
    )
}.toString()

private fun encodeStage1Entry(binding: SyncBinding, pending: Publication?, freeze: SyncFailure?): JsonObject = buildJsonObject {
    put("provider", JsonPrimitive(binding.provider))
    put("account", JsonPrimitive(binding.account))
    put("vault", JsonPrimitive(binding.vault))
    put("incarnation", JsonPrimitive(binding.incarnation))
    if (freeze != null) put("freeze", JsonPrimitive(freeze.name))
    if (pending != null) {
        put(
            "pending",
            buildJsonObject {
                put("id", JsonPrimitive(pending.item.id))
                put("allocation", JsonPrimitive(pending.allocation))
                put("bytesHex", JsonPrimitive(pending.item.bytes().toHexString()))
            },
        )
    }
}

/**
 * Strictly decodes persisted Stage 1 retry state. Returns null on any malformed, corrupt,
 * out-of-scope, or duplicate entry (fail-closed without mixing bindings).
 */
@HiddenFromObjC
fun decodeStage1RegistryState(raw: String): Map<SyncBinding, Stage1BindingSnapshot>? {
    val root = try {
        raw.encodeToByteArray().json()
    } catch (_: TransportException) {
        return null
    }
    if (root["v"] != JsonPrimitive(STAGE1_STATE_VERSION)) return null
    val entries = root["entries"] as? JsonArray ?: return null
    val result = mutableMapOf<SyncBinding, Stage1BindingSnapshot>()
    for (element in entries) {
        val obj = element as? JsonObject ?: return null
        val snapshot = decodeStage1Entry(obj) ?: return null
        if (snapshot.binding in result) return null
        result[snapshot.binding] = snapshot
    }
    return result
}

private fun decodeStage1Entry(obj: JsonObject): Stage1BindingSnapshot? {
    val provider = obj.nonBlankString("provider") ?: return null
    val account = obj.nonBlankString("account") ?: return null
    val vault = obj.nonBlankString("vault") ?: return null
    val incarnation = obj.nonBlankString("incarnation") ?: return null
    if (vault != STAGE1_TEST_VAULT || incarnation != STAGE1_TEST_INCARNATION) return null
    val binding = SyncBinding(provider, account, vault, incarnation)
    val freeze = decodeStage1Freeze(obj) ?: return null
    val pending = decodeStage1Pending(obj, binding) ?: return null
    val staging = InMemoryDriveScanStaging()
    freeze.value?.let { staging.setFreezeReason(binding, it) }
    return Stage1BindingSnapshot(binding = binding, staging = staging, pendingPublication = pending.value)
}

private class DecodedOptional<T>(val value: T?)

private fun decodeStage1Freeze(obj: JsonObject): DecodedOptional<SyncFailure>? {
    if ("freeze" !in obj) return DecodedOptional(null)
    val name = obj.nonBlankString("freeze") ?: return null
    val failure = SyncFailure.entries.firstOrNull { it.name == name } ?: return null
    return DecodedOptional(failure)
}

private fun decodeStage1Pending(obj: JsonObject, binding: SyncBinding): DecodedOptional<Publication>? {
    if ("pending" !in obj) return DecodedOptional(null)
    val pending = obj["pending"] as? JsonObject ?: return null
    val id = pending.nonBlankString("id")?.takeIf(opaque::matches) ?: return null
    val allocation = pending.nonBlankString("allocation")?.takeIf(opaque::matches) ?: return null
    val hex = (pending["bytesHex"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    if (hex.length % 2 != 0 || hex.length / 2 > MAX_OBJECT) return null
    val bytes = try {
        hex.hexToByteArray()
    } catch (_: IllegalArgumentException) {
        return null
    }
    return DecodedOptional(Publication(SyncObject(binding, id, bytes), allocation))
}

private fun JsonObject.nonBlankString(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content

@HiddenFromObjC
enum class Stage1RegistryLoadResult { OK, CORRUPTED }

/**
 * Owner-confined registry of Stage 1 exchange state, strictly partitioned by [SyncBinding]
 * (provider project, verified account permission ID, vault alias, incarnation).
 *
 * Mutable buckets are accessed only from the single write owner queue; [hasPendingPublication]
 * reads an immutable [AtomicReference] index safely from any thread.
 */
@OptIn(ExperimentalAtomicApi::class)
@HiddenFromObjC
class Stage1ExchangeRegistry {
    private class Bucket(var snapshot: Stage1BindingSnapshot, var inFlightToken: Any? = null)

    private val buckets = mutableMapOf<SyncBinding, Bucket>()
    private val pendingBindings = AtomicReference<Set<SyncBinding>>(emptySet())
    private var loaded = false
    private var corrupted = false

    val isLoaded: Boolean
        get() = loaded

    val isCorrupted: Boolean
        get() = corrupted

    private fun bucket(binding: SyncBinding): Bucket = buckets.getOrPut(binding) { Bucket(Stage1BindingSnapshot(binding)) }

    private fun syncPendingIndex() {
        pendingBindings.store(
            buckets.entries
                .filter { it.value.snapshot.pendingPublication != null }
                .map { it.key }
                .toSet(),
        )
    }

    /** Loads persisted state once on the owner queue without treating corrupt data as empty. */
    fun loadPersisted(raw: String?): Stage1RegistryLoadResult {
        if (loaded) return if (corrupted) Stage1RegistryLoadResult.CORRUPTED else Stage1RegistryLoadResult.OK
        loaded = true
        if (raw == null) return Stage1RegistryLoadResult.OK
        val restored = decodeStage1RegistryState(raw)
        if (restored == null) {
            corrupted = true
            return Stage1RegistryLoadResult.CORRUPTED
        }
        for ((binding, snapshot) in restored) {
            if (binding !in buckets) {
                buckets[binding] = Bucket(snapshot.copy())
            }
        }
        syncPendingIndex()
        return Stage1RegistryLoadResult.OK
    }

    /** Loads persisted state once on the owner queue without overwriting bindings already touched in memory. */
    fun loadIfNeeded(rawProvider: () -> String?): Stage1RegistryLoadResult = loadPersisted(rawProvider())

    /** Marks [binding] in flight with [claimToken] and returns a detached deep copy, or null if corrupted or already in flight. */
    fun begin(binding: SyncBinding, claimToken: Any = Any()): Stage1BindingSnapshot? {
        if (corrupted) return null
        val target = bucket(binding)
        if (target.inFlightToken != null) return null
        target.inFlightToken = claimToken
        return target.snapshot.copy()
    }

    /** Encodes current buckets with [snapshot] substituted, without mutating in-memory buckets. */
    fun serializeWith(snapshot: Stage1BindingSnapshot): String {
        val combined = buckets.mapValuesTo(linkedMapOf()) { it.value.snapshot }
        combined[snapshot.binding] = snapshot
        return encodeStage1RegistryState(combined.values)
    }

    /** Saves an intermediate snapshot (e.g., prepared Publication before POST) while keeping [snapshot]'s binding in flight. */
    fun saveSnapshot(snapshot: Stage1BindingSnapshot): String {
        val target = bucket(snapshot.binding)
        target.snapshot = snapshot.copy()
        syncPendingIndex()
        return exportSerialized()
    }

    /** Commits the completed detached snapshot under its binding, clears matching in-flight token, and returns serialized state. */
    fun commit(snapshot: Stage1BindingSnapshot, claimToken: Any? = null): String {
        val target = bucket(snapshot.binding)
        target.snapshot = snapshot.copy()
        if (claimToken == null || target.inFlightToken === claimToken) {
            target.inFlightToken = null
        }
        syncPendingIndex()
        return exportSerialized()
    }

    fun abort(binding: SyncBinding, claimToken: Any? = null) {
        val target = buckets[binding] ?: return
        if (claimToken == null || target.inFlightToken === claimToken) {
            target.inFlightToken = null
        }
    }

    fun exportSerialized(): String = encodeStage1RegistryState(buckets.values.map { it.snapshot })

    fun snapshot(binding: SyncBinding): Stage1BindingSnapshot = bucket(binding).snapshot.copy()

    fun hasPendingPublication(binding: SyncBinding): Boolean = binding in pendingBindings.load()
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
