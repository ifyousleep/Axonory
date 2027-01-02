package com.ifyou.axonory

import com.ifyou.axonory.drive.AXONORY_GOOGLE_PROJECT
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveHttp
import com.ifyou.axonory.drive.DriveHttpSession
import com.ifyou.axonory.drive.DriveRoundTripResult
import com.ifyou.axonory.drive.DriveRoundTripStatus
import com.ifyou.axonory.drive.DriveTokenAuthorization
import com.ifyou.axonory.drive.DriveWait
import com.ifyou.axonory.drive.STAGE1_GENESIS_ID
import com.ifyou.axonory.drive.Stage1BindingSnapshot
import com.ifyou.axonory.drive.Stage1ExchangeRegistry
import com.ifyou.axonory.drive.Stage1OperationOutcome
import com.ifyou.axonory.drive.Stage1RegistryLoadResult
import com.ifyou.axonory.drive.Stage1SyntheticExchange
import com.ifyou.axonory.drive.defaultDriveWait
import com.ifyou.axonory.drive.stage1Binding
import com.ifyou.axonory.sync.SyncBinding
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.cancellation.CancellationException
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

private class Stage1ResultFormat(val ok: String? = null, val okPrefix: String = "") {
    fun format(result: DriveRoundTripResult): String = when (result.status) {
        DriveRoundTripStatus.OK -> ok ?: (okPrefix + result.detail)
        DriveRoundTripStatus.AUTHORIZATION -> "authorization"
        DriveRoundTripStatus.FAILED -> result.detail.ifBlank { "failed" }
    }
}

private class Stage1StepResult(
    val snapshot: Stage1BindingSnapshot,
    val result: DriveRoundTripResult,
    val next: Stage1Step? = null,
    val persistOnly: Boolean = false,
    val commitOnTimeout: Boolean = true,
)

private enum class OpPhase { ENTERING, DETACHED, TIMED_OUT_BEFORE_DETACHED, FINISHED }

private fun interface Stage1Step {
    fun run(snapshot: Stage1BindingSnapshot): Stage1StepResult
}

/**
 * Coordinates Stage 1 synthetic `ax1p.` Drive operations through the existing single write owner.
 *
 * Detached HTTP work never holds the writer queue, every prepared `Publication` (including canonical
 * deterministic `genesis` on first write) is persisted via [Stage1StateStore] on the writer queue
 * before `POST`, and binding state is strictly partitioned by verified account.
 */
@OptIn(ExperimentalAtomicApi::class)
class Stage1DriveCoordinator(private val owner: Stage1OwnerPort, private val store: Stage1StateStore) {
    constructor(owner: Stage1OwnerPort) : this(owner, InMemoryStage1StateStore())

    private val activeToken = AtomicReference<Any?>(null)
    private val registry = Stage1ExchangeRegistry()

    val busy: Boolean
        get() = activeToken.load() != null

    @HiddenFromObjC
    fun hasPendingPublication(account: String): Boolean {
        if (account.isBlank()) return false
        return registry.hasPendingPublication(stage1Binding(account))
    }

    fun roundTrip(clientId: String, account: String, accessToken: String, note: String, onResult: (String) -> Unit): Stage1OperationHandle =
        executeSingleWithOwnedHttp(account, Stage1ResultFormat(ok = "ok"), onResult) { snapshot, http ->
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
    ): Stage1OperationHandle = execute(
        account,
        Stage1ResultFormat(okPrefix = "left:"),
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
    ): Stage1OperationHandle = executeSingleWithOwnedHttp(account, Stage1ResultFormat(okPrefix = "read:"), onResult) { snapshot, http ->
        val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, DriveAccessTokenSource { accessToken }, http)
        Stage1SyntheticExchange.readOtherNote(snapshot, platform, http, auth)
    }

    fun deleteTestNotes(clientId: String, account: String, accessToken: String, onResult: (String) -> Unit): Stage1OperationHandle =
        executeSingleWithOwnedHttp(account, Stage1ResultFormat(okPrefix = "deleted:"), onResult) { snapshot, http ->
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
    ): Stage1OperationHandle = executeSingle(account, Stage1ResultFormat(ok = "ok"), onResult) { snapshot ->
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
    ): Stage1OperationHandle = execute(
        account,
        Stage1ResultFormat(okPrefix = "left:"),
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
    ): Stage1OperationHandle = executeSingle(account, Stage1ResultFormat(okPrefix = "read:"), onResult) { snapshot ->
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
    ): Stage1OperationHandle = executeSingle(account, Stage1ResultFormat(okPrefix = "deleted:"), onResult) { snapshot ->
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
    ): Stage1OperationHandle = executeSingle(account, Stage1ResultFormat(okPrefix = "synced:"), onResult) { snapshot ->
        val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, tokens, http)
        Stage1SyntheticExchange.syncPull(snapshot, http, auth, wait)
    }

    private fun leaveNoteStep(
        platform: String,
        timestamp: Long,
        logicalId: String?,
        withTransport: ((DriveHttp, DriveTokenAuthorization, DriveWait) -> Stage1OperationOutcome) -> Stage1OperationOutcome,
    ): Stage1Step {
        val publishNoteStep = Stage1Step { snapshot ->
            val outcome = withTransport { http, auth, wait ->
                Stage1SyntheticExchange.publishPending(snapshot, http, auth, wait)
            }
            Stage1StepResult(outcome.snapshot, outcome.result)
        }
        val prepareNoteStep = Stage1Step { snapshot ->
            val outcome = withTransport { http, auth, wait ->
                if (logicalId == null) {
                    Stage1SyntheticExchange.prepareNote(snapshot, platform, timestamp, http, auth, wait)
                } else {
                    Stage1SyntheticExchange.prepareNote(snapshot, platform, timestamp, http, auth, wait, logicalId)
                }
            }
            if (outcome.result.status != DriveRoundTripStatus.OK) {
                Stage1StepResult(outcome.snapshot, outcome.result)
            } else {
                Stage1StepResult(outcome.snapshot, outcome.result, next = publishNoteStep, persistOnly = true, commitOnTimeout = false)
            }
        }
        val publishGenesisStep = Stage1Step { snapshot ->
            val outcome = withTransport { http, auth, wait ->
                Stage1SyntheticExchange.publishPending(snapshot, http, auth, wait)
            }
            if (outcome.result.status != DriveRoundTripStatus.OK) {
                Stage1StepResult(outcome.snapshot, outcome.result)
            } else {
                Stage1StepResult(outcome.snapshot, outcome.result, next = prepareNoteStep, persistOnly = true)
            }
        }
        return Stage1Step { snapshot ->
            val pending = snapshot.pendingPublication
            if (pending != null) {
                return@Stage1Step if (pending.item.id == STAGE1_GENESIS_ID) {
                    publishGenesisStep.run(snapshot)
                } else {
                    publishNoteStep.run(snapshot)
                }
            }
            val genesisStep = withTransport { http, auth, wait ->
                Stage1SyntheticExchange.prepareGenesisIfNeeded(snapshot, http, auth, wait)
            }
            when {
                genesisStep.result.status != DriveRoundTripStatus.OK -> Stage1StepResult(genesisStep.snapshot, genesisStep.result)

                genesisStep.result.detail == "initialized" -> prepareNoteStep.run(genesisStep.snapshot)

                else -> Stage1StepResult(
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
        format: Stage1ResultFormat,
        onResult: (String) -> Unit,
        block: (Stage1BindingSnapshot, DriveHttp) -> Stage1OperationOutcome,
    ): Stage1OperationHandle = executeSingle(account, format, onResult) { snapshot ->
        withOwnedHttp { http -> block(snapshot, http) }
    }

    private fun executeSingle(
        account: String,
        format: Stage1ResultFormat,
        onResult: (String) -> Unit,
        block: (Stage1BindingSnapshot) -> Stage1OperationOutcome,
    ): Stage1OperationHandle = execute(account, format, onResult) { snapshot ->
        val outcome = block(snapshot)
        Stage1StepResult(outcome.snapshot, outcome.result)
    }

    private fun release(token: Any) {
        if (!activeToken.compareAndSet(token, null)) return
    }

    private fun execute(
        account: String,
        format: Stage1ResultFormat,
        onResult: (String) -> Unit,
        firstStep: Stage1Step,
    ): Stage1OperationHandle {
        val token = Any()
        if (!activeToken.compareAndSet(null, token)) {
            onResult("busy")
            return Stage1OperationHandle {}
        }
        if (owner.busy || account.isBlank()) {
            release(token)
            onResult(if (account.isBlank()) "signed_out" else "busy")
            return Stage1OperationHandle {}
        }
        return startOperation(token, stage1Binding(account), format, onResult, firstStep)
    }

    private class CommitOutcome(val advance: Boolean, val message: String? = null)

    private fun startOperation(
        token: Any,
        binding: SyncBinding,
        format: Stage1ResultFormat,
        onResult: (String) -> Unit,
        firstStep: Stage1Step,
    ): Stage1OperationHandle {
        val phase = AtomicReference(OpPhase.ENTERING)
        val settled = AtomicBoolean(false)
        val finish: (String) -> Unit = { result ->
            if (settled.compareAndSet(false, true)) onResult(result)
        }
        var claimed: Stage1BindingSnapshot? = null
        var enterFailure: String? = null
        owner.enter(
            work = {
                if (settled.load() || phase.load() != OpPhase.ENTERING) return@enter
                enterFailure = loadRegistryForEnter()
                if (enterFailure == null) claimed = registry.begin(binding, token)
            },
            done = {
                val failure = enterFailure
                val snapshot = claimed
                when {
                    failure != null -> {
                        phase.store(OpPhase.FINISHED)
                        release(token)
                        finish(failure)
                    }

                    snapshot == null -> {
                        phase.store(OpPhase.FINISHED)
                        release(token)
                        finish("busy")
                    }

                    phase.compareAndSet(OpPhase.ENTERING, OpPhase.DETACHED) -> {
                        runStep(token, snapshot, firstStep, format, phase, settled, finish)
                    }
                }
            },
            failed = { reason ->
                if (phase.compareAndSet(OpPhase.ENTERING, OpPhase.FINISHED)) {
                    release(token)
                    finish(reason.ifBlank { "failed" })
                }
            },
            closed = {
                if (phase.compareAndSet(OpPhase.ENTERING, OpPhase.FINISHED)) {
                    owner.recover(work = {
                        registry.abort(binding, token)
                        release(token)
                    }) { finish("cancelled") }
                }
            },
        )
        return Stage1OperationHandle {
            if (phase.compareAndSet(OpPhase.ENTERING, OpPhase.TIMED_OUT_BEFORE_DETACHED)) {
                if (settled.compareAndSet(false, true)) {
                    release(token)
                    owner.recover({ registry.abort(binding, token) }) {}
                    onResult("failed")
                }
            } else if (settled.compareAndSet(false, true)) {
                // Detached work is already in flight: hold the coordinator busy barrier until commit finishes.
                onResult("failed")
            }
        }
    }

    private fun runStep(
        token: Any,
        snapshot: Stage1BindingSnapshot,
        step: Stage1Step,
        format: Stage1ResultFormat,
        phase: AtomicReference<OpPhase>,
        settled: AtomicBoolean,
        finish: (String) -> Unit,
    ) {
        val binding = snapshot.binding
        var stepResult: Stage1StepResult? = null
        var outcome: CommitOutcome? = null
        owner.detached(
            work = {
                stepResult = try {
                    step.run(snapshot)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    Stage1StepResult(snapshot, DriveRoundTripResult(DriveRoundTripStatus.FAILED, "failed"))
                }
            },
            commit = {
                val completed = stepResult ?: Stage1StepResult(
                    snapshot,
                    DriveRoundTripResult(DriveRoundTripStatus.FAILED, "failed"),
                )
                outcome = commitStep(token, completed, format, phase, settled)
            },
            deliver = {
                val completed = stepResult
                val next = completed?.next
                val committed = outcome
                if (committed?.advance == true && completed != null && next != null) {
                    if (settled.load()) {
                        abortDetached(binding, token, phase) {}
                    } else {
                        runStep(token, completed.snapshot, next, format, phase, settled, finish)
                    }
                } else {
                    finish(committed?.message ?: "failed")
                }
            },
            closed = {
                val committed = outcome
                if (committed?.advance == true && stepResult?.next != null) {
                    abortDetached(binding, token, phase) { finish("cancelled") }
                } else {
                    finish(committed?.message ?: "cancelled")
                }
            },
        )
    }

    private fun commitStep(
        token: Any,
        completed: Stage1StepResult,
        format: Stage1ResultFormat,
        phase: AtomicReference<OpPhase>,
        settled: AtomicBoolean,
    ): CommitOutcome {
        if (settled.load()) {
            if (completed.commitOnTimeout) {
                val serialized = registry.serializeWith(completed.snapshot)
                if (serialized != registry.exportSerialized()) safeStoreSave(serialized)
                registry.commit(completed.snapshot, token)
            } else {
                registry.abort(completed.snapshot.binding, token)
            }
            phase.store(OpPhase.FINISHED)
            release(token)
            return CommitOutcome(advance = false)
        }
        val next = completed.next
        if (completed.persistOnly && next != null) {
            val saved = safeStoreSave(registry.serializeWith(completed.snapshot))
            if (!saved) {
                registry.abort(completed.snapshot.binding, token)
                phase.store(OpPhase.FINISHED)
                release(token)
                return CommitOutcome(advance = false, message = "storage_failed")
            }
            registry.saveSnapshot(completed.snapshot)
            return CommitOutcome(advance = true)
        }
        val serialized = registry.serializeWith(completed.snapshot)
        val saved = if (serialized != registry.exportSerialized()) safeStoreSave(serialized) else true
        registry.commit(completed.snapshot, token)
        phase.store(OpPhase.FINISHED)
        release(token)
        val message = if (!saved &&
            completed.result.status == DriveRoundTripStatus.OK
        ) {
            "storage_failed"
        } else {
            format.format(completed.result)
        }
        return CommitOutcome(advance = false, message = message)
    }

    private fun loadRegistryForEnter(): String? {
        if (registry.isLoaded) return if (registry.isCorrupted) "corrupted_state" else null
        val loaded = safeStoreLoad()
        return when (loaded.status) {
            Stage1StateLoadStatus.FAILED -> "storage_failed"

            Stage1StateLoadStatus.ABSENT -> {
                registry.loadPersisted(null)
                null
            }

            Stage1StateLoadStatus.LOADED -> if (registry.loadPersisted(loaded.serialized) == Stage1RegistryLoadResult.CORRUPTED) {
                "corrupted_state"
            } else {
                null
            }
        }
    }

    private fun abortDetached(binding: SyncBinding, token: Any, phase: AtomicReference<OpPhase>, onDone: () -> Unit) {
        owner.recover(work = {
            registry.abort(binding, token)
            phase.store(OpPhase.FINISHED)
            release(token)
        }, done = onDone)
    }

    private fun safeStoreLoad(): Stage1StateLoad = try {
        store.load()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        Stage1StateLoad.failed()
    }

    private fun safeStoreSave(serialized: String): Boolean = try {
        store.save(serialized)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }
}
