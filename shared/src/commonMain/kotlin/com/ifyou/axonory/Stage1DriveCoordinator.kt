package com.ifyou.axonory

import com.ifyou.axonory.drive.AXONORY_GOOGLE_PROJECT
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveHttp
import com.ifyou.axonory.drive.DriveHttpSession
import com.ifyou.axonory.drive.DriveRoundTripResult
import com.ifyou.axonory.drive.DriveRoundTripStatus
import com.ifyou.axonory.drive.DriveTokenAuthorization
import com.ifyou.axonory.drive.DriveWait
import com.ifyou.axonory.drive.Stage1BindingSnapshot
import com.ifyou.axonory.drive.Stage1ExchangeRegistry
import com.ifyou.axonory.drive.Stage1OperationOutcome
import com.ifyou.axonory.drive.Stage1SyntheticExchange
import com.ifyou.axonory.drive.defaultDriveWait
import com.ifyou.axonory.drive.stage1Binding
import kotlin.native.HiddenFromObjC

/**
 * Platform adapter onto the existing single vault write owner ([ADR 0007](docs/adr/0007-vault-owner.md)).
 *
 * - [enter] runs on the serial writer queue after checkpointing any open draft; if the draft cannot
 *   be saved, [failed] is invoked and [work] does not run.
 * - [detached] executes blocking Drive HTTP I/O off the writer queue and invokes [done] on the main thread.
 * - [commit] persists the resulting binding snapshot back onto the owner queue and invokes [done] on the main thread.
 */
interface Stage1OwnerPort {
    val busy: Boolean
    fun enter(work: () -> Unit, done: () -> Unit, failed: () -> Unit)
    fun commit(work: () -> Unit, done: () -> Unit)
    fun detached(work: () -> Unit, done: () -> Unit)
}

private class Stage1ResultFormat(val ok: String? = null, val okPrefix: String = "") {
    fun format(result: DriveRoundTripResult): String = when (result.status) {
        DriveRoundTripStatus.OK -> ok ?: (okPrefix + result.detail)
        DriveRoundTripStatus.AUTHORIZATION -> "authorization"
        DriveRoundTripStatus.FAILED -> result.detail.ifBlank { "failed" }
    }
}

/**
 * Coordinates Stage 1 synthetic `ax1p.` Drive operations through the existing single write owner.
 * Detached HTTP work never holds the writer queue, and binding state is partitioned by verified account.
 */
class Stage1DriveCoordinator(private val owner: Stage1OwnerPort) {
    private var active = false
    private val registry = Stage1ExchangeRegistry()

    val busy: Boolean
        get() = active

    fun hasPendingPublication(account: String): Boolean {
        if (account.isBlank()) return false
        return registry.hasPendingPublication(stage1Binding(account))
    }

    fun roundTrip(clientId: String, account: String, accessToken: String, note: String, onResult: (String) -> Unit) =
        executeWithOwnedHttp(account, Stage1ResultFormat(ok = "ok"), onResult) { snapshot, http ->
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
    ) = executeWithOwnedHttp(account, Stage1ResultFormat(okPrefix = "left:"), onResult) { snapshot, http ->
        val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, DriveAccessTokenSource { accessToken }, http)
        Stage1SyntheticExchange.leaveNote(snapshot, platform, timestamp, http, auth)
    }

    fun readOtherTestNote(clientId: String, account: String, accessToken: String, platform: String, onResult: (String) -> Unit) =
        executeWithOwnedHttp(account, Stage1ResultFormat(okPrefix = "read:"), onResult) { snapshot, http ->
            val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, DriveAccessTokenSource { accessToken }, http)
            Stage1SyntheticExchange.readOtherNote(snapshot, platform, http, auth)
        }

    fun deleteTestNotes(clientId: String, account: String, accessToken: String, onResult: (String) -> Unit) =
        executeWithOwnedHttp(account, Stage1ResultFormat(okPrefix = "deleted:"), onResult) { snapshot, http ->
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
    ) = execute(account, Stage1ResultFormat(ok = "ok"), onResult) { snapshot ->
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
    ) = execute(account, Stage1ResultFormat(okPrefix = "left:"), onResult) { snapshot ->
        val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, tokens, http)
        if (logicalId == null) {
            Stage1SyntheticExchange.leaveNote(snapshot, platform, timestamp, http, auth, wait)
        } else {
            Stage1SyntheticExchange.leaveNote(snapshot, platform, timestamp, http, auth, wait, logicalId)
        }
    }

    @HiddenFromObjC
    fun readOtherTestNoteWithTokens(
        http: DriveHttp,
        clientId: String,
        account: String,
        tokens: DriveAccessTokenSource,
        platform: String,
        wait: DriveWait = defaultDriveWait(),
        onResult: (String) -> Unit,
    ) = execute(account, Stage1ResultFormat(okPrefix = "read:"), onResult) { snapshot ->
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
    ) = execute(account, Stage1ResultFormat(okPrefix = "deleted:"), onResult) { snapshot ->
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
    ) = execute(account, Stage1ResultFormat(okPrefix = "synced:"), onResult) { snapshot ->
        val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, tokens, http)
        Stage1SyntheticExchange.syncPull(snapshot, http, auth, wait)
    }

    private fun executeWithOwnedHttp(
        account: String,
        format: Stage1ResultFormat,
        onResult: (String) -> Unit,
        block: (Stage1BindingSnapshot, DriveHttp) -> Stage1OperationOutcome,
    ) = execute(account, format, onResult) { snapshot ->
        val session = DriveHttpSession()
        try {
            block(snapshot, session.httpClient())
        } finally {
            session.close()
        }
    }

    private fun execute(
        account: String,
        format: Stage1ResultFormat,
        onResult: (String) -> Unit,
        block: (Stage1BindingSnapshot) -> Stage1OperationOutcome,
    ) {
        if (active || owner.busy) {
            onResult("busy")
            return
        }
        if (account.isBlank()) {
            onResult("signed_out")
            return
        }
        val binding = stage1Binding(account)
        active = true
        var claimed: Stage1BindingSnapshot? = null
        owner.enter(
            work = { claimed = registry.begin(binding) },
            done = {
                val snapshot = claimed
                if (snapshot == null) {
                    active = false
                    onResult("busy")
                } else {
                    runDetached(snapshot, format, onResult, block)
                }
            },
            failed = {
                active = false
                onResult("draft_failed")
            },
        )
    }

    private fun runDetached(
        snapshot: Stage1BindingSnapshot,
        format: Stage1ResultFormat,
        onResult: (String) -> Unit,
        block: (Stage1BindingSnapshot) -> Stage1OperationOutcome,
    ) {
        var outcome: Stage1OperationOutcome? = null
        owner.detached(
            work = {
                outcome = try {
                    block(snapshot)
                } catch (_: Throwable) {
                    Stage1OperationOutcome(snapshot, DriveRoundTripResult(DriveRoundTripStatus.FAILED, "failed"))
                }
            },
            done = {
                val completed = outcome ?: Stage1OperationOutcome(
                    snapshot,
                    DriveRoundTripResult(DriveRoundTripStatus.FAILED, "failed"),
                )
                owner.commit(
                    work = { registry.commit(completed.snapshot) },
                    done = {
                        active = false
                        onResult(format.format(completed.result))
                    },
                )
            },
        )
    }
}
