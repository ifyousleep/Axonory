package com.ifyou.axonory

import com.ifyou.axonory.drive.DriveExchangeRegistry
import com.ifyou.axonory.drive.DriveExchangeSnapshot
import com.ifyou.axonory.drive.DriveRegistryLoadResult
import com.ifyou.axonory.drive.DriveRoundTripResult
import com.ifyou.axonory.drive.DriveRoundTripStatus
import com.ifyou.axonory.sync.SyncBinding
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.cancellation.CancellationException

internal class DriveResultFormat(val ok: String? = null, val okPrefix: String = "") {
    fun format(result: DriveRoundTripResult): String = when (result.status) {
        DriveRoundTripStatus.OK -> ok ?: (okPrefix + result.detail)
        DriveRoundTripStatus.AUTHORIZATION -> "authorization"
        DriveRoundTripStatus.FAILED -> result.detail.ifBlank { "failed" }
    }
}

internal class DriveStepResult<S>(
    val snapshot: S,
    val result: DriveRoundTripResult,
    val next: DriveStep<S>? = null,
    val persistOnly: Boolean = false,
    val commitOnTimeout: Boolean = true,
)

private enum class OpPhase { ENTERING, DETACHED, TIMED_OUT_BEFORE_DETACHED, FINISHED }

internal fun interface DriveStep<S> {
    fun run(snapshot: S): DriveStepResult<S>
}

/**
 * Runs the steps of a Drive operation through the existing single write owner, one operation at a time.
 *
 * Detached HTTP work never holds the writer queue. A step that prepares a `Publication` is persisted on the writer queue
 * before the next step may upload it.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class DriveStepEngine<S : DriveExchangeSnapshot<S>>(
    private val owner: Stage1OwnerPort,
    private val store: Stage1StateStore,
    private val registry: DriveExchangeRegistry<S>,
    private val binding: (account: String) -> SyncBinding,
) {
    private val activeToken = AtomicReference<Any?>(null)

    val busy: Boolean
        get() = activeToken.load() != null

    fun hasPendingPublication(account: String): Boolean = account.isNotBlank() && registry.hasPendingPublication(binding(account))

    private fun release(token: Any) {
        if (!activeToken.compareAndSet(token, null)) return
    }

    fun execute(account: String, format: DriveResultFormat, onResult: (String) -> Unit, firstStep: DriveStep<S>): Stage1OperationHandle {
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
        return startOperation(token, binding(account), format, onResult, firstStep)
    }

    private class CommitOutcome(val advance: Boolean, val message: String? = null)

    private fun startOperation(
        token: Any,
        binding: SyncBinding,
        format: DriveResultFormat,
        onResult: (String) -> Unit,
        firstStep: DriveStep<S>,
    ): Stage1OperationHandle {
        val phase = AtomicReference(OpPhase.ENTERING)
        val settled = AtomicBoolean(false)
        val finish: (String) -> Unit = { result ->
            if (settled.compareAndSet(false, true)) onResult(result)
        }
        var claimed: S? = null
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
        snapshot: S,
        step: DriveStep<S>,
        format: DriveResultFormat,
        phase: AtomicReference<OpPhase>,
        settled: AtomicBoolean,
        finish: (String) -> Unit,
    ) {
        val binding = snapshot.binding
        var stepResult: DriveStepResult<S>? = null
        var outcome: CommitOutcome? = null
        owner.detached(
            work = {
                stepResult = try {
                    step.run(snapshot)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    DriveStepResult(snapshot, DriveRoundTripResult(DriveRoundTripStatus.FAILED, "failed"))
                }
            },
            commit = {
                val completed = stepResult ?: DriveStepResult(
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
        completed: DriveStepResult<S>,
        format: DriveResultFormat,
        phase: AtomicReference<OpPhase>,
        settled: AtomicBoolean,
    ): CommitOutcome {
        if (settled.load()) {
            // Memory never runs ahead of the disk: without a save the pending publication stays, and a retry confirms it.
            if (completed.commitOnTimeout && isSaved(completed.snapshot)) {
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
        val saved = isSaved(completed.snapshot)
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

    /** Writes only what differs from the last saved state. */
    private fun isSaved(snapshot: S): Boolean {
        val serialized = registry.serializeWith(snapshot)
        return serialized == registry.exportSerialized() || safeStoreSave(serialized)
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

            Stage1StateLoadStatus.LOADED -> if (registry.loadPersisted(loaded.serialized) == DriveRegistryLoadResult.CORRUPTED) {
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
