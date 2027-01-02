package com.ifyou.axonory

import com.ifyou.axonory.drive.AXONORY_GOOGLE_PROJECT
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveHttp
import com.ifyou.axonory.drive.DriveHttpSession
import com.ifyou.axonory.drive.DriveRoundTripStatus
import com.ifyou.axonory.drive.DriveTokenAuthorization
import com.ifyou.axonory.drive.DriveWait
import com.ifyou.axonory.drive.STAGE1_GENESIS_ID
import com.ifyou.axonory.drive.Stage1BindingSnapshot
import com.ifyou.axonory.drive.Stage1ExchangeRegistry
import com.ifyou.axonory.drive.Stage1OperationOutcome
import com.ifyou.axonory.drive.Stage1SyntheticExchange
import com.ifyou.axonory.drive.defaultDriveWait
import com.ifyou.axonory.drive.stage1Binding
import kotlin.native.HiddenFromObjC

enum class Stage1StateLoadStatus { ABSENT, LOADED, FAILED }

class Stage1StateLoad(val status: Stage1StateLoadStatus, val serialized: String? = null) {
    companion object {
        fun absent(): Stage1StateLoad = Stage1StateLoad(Stage1StateLoadStatus.ABSENT, null)
        fun loaded(serialized: String): Stage1StateLoad = Stage1StateLoad(Stage1StateLoadStatus.LOADED, serialized)
        fun failed(): Stage1StateLoad = Stage1StateLoad(Stage1StateLoadStatus.FAILED, null)
    }
}

/**
 * Persists Stage 1 synthetic retry state (pending `ax1p.` publication and freeze reason per binding)
 * separately from real vault files, `SBV3`, `AXB1`, and OAuth tokens.
 */
interface Stage1StateStore {
    fun load(): Stage1StateLoad
    fun save(serialized: String): Boolean
    fun clear()
}

/** Default in-memory [Stage1StateStore] for tests and callers that do not pass a durable file store. */
class InMemoryStage1StateStore : Stage1StateStore {
    private var stored: String? = null
    override fun load(): Stage1StateLoad = stored?.let(Stage1StateLoad::loaded) ?: Stage1StateLoad.absent()
    override fun save(serialized: String): Boolean {
        stored = serialized
        return true
    }
    override fun clear() {
        stored = null
    }
}

/**
 * Platform adapter onto the existing single vault write owner ([ADR 0007](docs/adr/0007-vault-owner.md)).
 *
 * - [enter] runs on the serial writer queue after checkpointing any open draft; on failure it calls
 *   [failed] with `"draft_failed"`, `"busy"`, or `"failed"`. If the UI/window closes before [done],
 *   it calls [closed].
 * - [detached] executes blocking Drive HTTP I/O off the writer queue, then always runs [commit] on
 *   the serial writer queue even if the UI/window has closed, followed by [deliver] (when UI is alive)
 *   or [closed] (when UI is gone).
 * - [recover] executes cleanup on the serial writer queue independently of UI lifetime.
 */
interface Stage1OwnerPort {
    val busy: Boolean
    fun enter(work: () -> Unit, done: () -> Unit, failed: (String) -> Unit, closed: () -> Unit)
    fun detached(work: () -> Unit, commit: () -> Unit, deliver: () -> Unit, closed: () -> Unit)
    fun recover(work: () -> Unit, done: () -> Unit)
}

/** Handle allowing callers to abort and release coordinator state if an owner never replies. */
class Stage1OperationHandle internal constructor(private val onTimeout: () -> Unit) {
    fun timeout() = onTimeout()
}

/**
 * Coordinates Stage 1 synthetic `ax1p.` Drive operations through the existing single write owner.
 *
 * Detached HTTP work never holds the writer queue, every prepared `Publication` (including canonical
 * deterministic `genesis` on first write) is persisted via [Stage1StateStore] on the writer queue
 * before `POST`, and binding state is strictly partitioned by verified account.
 */
class Stage1DriveCoordinator(owner: Stage1OwnerPort, store: Stage1StateStore) {
    constructor(owner: Stage1OwnerPort) : this(owner, InMemoryStage1StateStore())

    private val engine = DriveStepEngine(owner, store, Stage1ExchangeRegistry()) { stage1Binding(it) }

    val busy: Boolean
        get() = engine.busy

    @HiddenFromObjC
    fun hasPendingPublication(account: String): Boolean = engine.hasPendingPublication(account)

    fun roundTrip(clientId: String, account: String, accessToken: String, note: String, onResult: (String) -> Unit): Stage1OperationHandle =
        executeSingleWithOwnedHttp(account, DriveResultFormat(ok = "ok"), onResult) { snapshot, http ->
            val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, DriveAccessTokenSource { accessToken }, http)
            Stage1SyntheticExchange.roundTrip(snapshot, note.encodeToByteArray(), http, auth)
        }

    fun leaveTestNote(
        clientId: String,
        account: String,
        accessToken: String,
        platform: String,
        timestamp: Long,
        onResult: (String) -> Unit,
    ): Stage1OperationHandle = engine.execute(
        account,
        DriveResultFormat(okPrefix = "left:"),
        onResult,
        leaveNoteStep(platform, timestamp, null) { block ->
            withOwnedHttp { http ->
                val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, DriveAccessTokenSource { accessToken }, http)
                block(http, auth, defaultDriveWait())
            }
        },
    )

    fun readOtherTestNote(
        clientId: String,
        account: String,
        accessToken: String,
        platform: String,
        onResult: (String) -> Unit,
    ): Stage1OperationHandle = executeSingleWithOwnedHttp(account, DriveResultFormat(okPrefix = "read:"), onResult) { snapshot, http ->
        val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, DriveAccessTokenSource { accessToken }, http)
        Stage1SyntheticExchange.readOtherNote(snapshot, platform, http, auth)
    }

    fun deleteTestNotes(clientId: String, account: String, accessToken: String, onResult: (String) -> Unit): Stage1OperationHandle =
        executeSingleWithOwnedHttp(account, DriveResultFormat(okPrefix = "deleted:"), onResult) { snapshot, http ->
            val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, DriveAccessTokenSource { accessToken }, http)
            Stage1SyntheticExchange.deleteAll(snapshot, http, auth)
        }

    @HiddenFromObjC
    fun roundTripWithTokens(
        http: DriveHttp,
        clientId: String,
        account: String,
        tokens: DriveAccessTokenSource,
        note: String,
        wait: DriveWait = defaultDriveWait(),
        onResult: (String) -> Unit,
    ): Stage1OperationHandle = executeSingle(account, DriveResultFormat(ok = "ok"), onResult) { snapshot ->
        val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, tokens, http)
        Stage1SyntheticExchange.roundTrip(snapshot, note.encodeToByteArray(), http, auth, wait)
    }

    @HiddenFromObjC
    fun leaveTestNoteWithTokens(
        http: DriveHttp,
        clientId: String,
        account: String,
        tokens: DriveAccessTokenSource,
        platform: String,
        timestamp: Long,
        logicalId: String? = null,
        wait: DriveWait = defaultDriveWait(),
        onResult: (String) -> Unit,
    ): Stage1OperationHandle = engine.execute(
        account,
        DriveResultFormat(okPrefix = "left:"),
        onResult,
        leaveNoteStep(platform, timestamp, logicalId) { block ->
            val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, tokens, http)
            block(http, auth, wait)
        },
    )

    @HiddenFromObjC
    fun readOtherTestNoteWithTokens(
        http: DriveHttp,
        clientId: String,
        account: String,
        tokens: DriveAccessTokenSource,
        platform: String,
        wait: DriveWait = defaultDriveWait(),
        onResult: (String) -> Unit,
    ): Stage1OperationHandle = executeSingle(account, DriveResultFormat(okPrefix = "read:"), onResult) { snapshot ->
        val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, tokens, http)
        Stage1SyntheticExchange.readOtherNote(snapshot, platform, http, auth, wait)
    }

    @HiddenFromObjC
    fun deleteTestNotesWithTokens(
        http: DriveHttp,
        clientId: String,
        account: String,
        tokens: DriveAccessTokenSource,
        wait: DriveWait = defaultDriveWait(),
        onResult: (String) -> Unit,
    ): Stage1OperationHandle = executeSingle(account, DriveResultFormat(okPrefix = "deleted:"), onResult) { snapshot ->
        val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, tokens, http)
        Stage1SyntheticExchange.deleteAll(snapshot, http, auth, wait)
    }

    @HiddenFromObjC
    fun syncPullWithTokens(
        http: DriveHttp,
        clientId: String,
        account: String,
        tokens: DriveAccessTokenSource,
        wait: DriveWait = defaultDriveWait(),
        onResult: (String) -> Unit,
    ): Stage1OperationHandle = executeSingle(account, DriveResultFormat(okPrefix = "synced:"), onResult) { snapshot ->
        val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, tokens, http)
        Stage1SyntheticExchange.syncPull(snapshot, http, auth, wait)
    }

    private fun leaveNoteStep(
        platform: String,
        timestamp: Long,
        logicalId: String?,
        withTransport: ((DriveHttp, DriveTokenAuthorization, DriveWait) -> Stage1OperationOutcome) -> Stage1OperationOutcome,
    ): DriveStep<Stage1BindingSnapshot> {
        val publishNoteStep = DriveStep<Stage1BindingSnapshot> { snapshot ->
            val outcome = withTransport { http, auth, wait ->
                Stage1SyntheticExchange.publishPending(snapshot, http, auth, wait)
            }
            DriveStepResult(outcome.snapshot, outcome.result)
        }
        val prepareNoteStep = DriveStep<Stage1BindingSnapshot> { snapshot ->
            val outcome = withTransport { http, auth, wait ->
                if (logicalId == null) {
                    Stage1SyntheticExchange.prepareNote(snapshot, platform, timestamp, http, auth, wait)
                } else {
                    Stage1SyntheticExchange.prepareNote(snapshot, platform, timestamp, http, auth, wait, logicalId)
                }
            }
            if (outcome.result.status != DriveRoundTripStatus.OK) {
                DriveStepResult(outcome.snapshot, outcome.result)
            } else {
                DriveStepResult(outcome.snapshot, outcome.result, next = publishNoteStep, persistOnly = true, commitOnTimeout = false)
            }
        }
        val publishGenesisStep = DriveStep<Stage1BindingSnapshot> { snapshot ->
            val outcome = withTransport { http, auth, wait ->
                Stage1SyntheticExchange.publishPending(snapshot, http, auth, wait)
            }
            if (outcome.result.status != DriveRoundTripStatus.OK) {
                DriveStepResult(outcome.snapshot, outcome.result)
            } else {
                DriveStepResult(outcome.snapshot, outcome.result, next = prepareNoteStep, persistOnly = true)
            }
        }
        return DriveStep { snapshot ->
            val pending = snapshot.pendingPublication
            if (pending != null) {
                return@DriveStep if (pending.item.id == STAGE1_GENESIS_ID) {
                    publishGenesisStep.run(snapshot)
                } else {
                    publishNoteStep.run(snapshot)
                }
            }
            val genesisStep = withTransport { http, auth, wait ->
                Stage1SyntheticExchange.prepareGenesisIfNeeded(snapshot, http, auth, wait)
            }
            when {
                genesisStep.result.status != DriveRoundTripStatus.OK -> DriveStepResult(genesisStep.snapshot, genesisStep.result)

                genesisStep.result.detail == "initialized" -> prepareNoteStep.run(genesisStep.snapshot)

                else -> DriveStepResult(
                    genesisStep.snapshot,
                    genesisStep.result,
                    next = publishGenesisStep,
                    persistOnly = true,
                    commitOnTimeout = false,
                )
            }
        }
    }

    private fun withOwnedHttp(block: (DriveHttp) -> Stage1OperationOutcome): Stage1OperationOutcome {
        val session = DriveHttpSession()
        return try {
            block(session.httpClient())
        } finally {
            session.close()
        }
    }

    private fun executeSingleWithOwnedHttp(
        account: String,
        format: DriveResultFormat,
        onResult: (String) -> Unit,
        block: (Stage1BindingSnapshot, DriveHttp) -> Stage1OperationOutcome,
    ): Stage1OperationHandle = executeSingle(account, format, onResult) { snapshot ->
        withOwnedHttp { http -> block(snapshot, http) }
    }

    private fun executeSingle(
        account: String,
        format: DriveResultFormat,
        onResult: (String) -> Unit,
        block: (Stage1BindingSnapshot) -> Stage1OperationOutcome,
    ): Stage1OperationHandle = engine.execute(account, format, onResult) { snapshot ->
        val outcome = block(snapshot)
        DriveStepResult(outcome.snapshot, outcome.result)
    }
}
