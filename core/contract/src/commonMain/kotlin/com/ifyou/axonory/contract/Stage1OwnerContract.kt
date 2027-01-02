package com.ifyou.axonory.contract

import com.ifyou.axonory.InMemoryStage1StateStore
import com.ifyou.axonory.Stage1DriveCoordinator
import com.ifyou.axonory.Stage1OwnerPort
import com.ifyou.axonory.Stage1StateLoad
import com.ifyou.axonory.Stage1StateStore
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveWait
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Then

/** A [WriterBench] that also exposes its [Stage1OwnerPort] and a manual queue for detached Drive I/O. */
interface Stage1OwnerBench : WriterBench {
    val owner: Stage1OwnerPort

    /** Runs all queued detached network tasks (off the writer queue). */
    fun network()
}

/**
 * Shared contract verifying that Stage 1 synthetic `ax1p.` Drive operations execute through each
 * platform's existing single [Writer] without touching real vault files, blocking typing during I/O,
 * losing persisted retry state across restarts, or deadlocking when an owner does not reply.
 */
object Stage1OwnerContract {
    private val zeroWait = DriveWait { _, _ -> }

    @Throws(IllegalStateException::class)
    fun verify(open: () -> Stage1OwnerBench) {
        for ((name, scenario) in scenarios) {
            ContractRun(open(), open, name).scenario()
        }
    }

    private val scenarios: Map<String, ContractRun.() -> Unit> = mapOf(
        "draft goes before Stage 1, vault stays untouched, editor stays responsive" to {
            val drive = SyntheticDrive("ax1p.")
            val coordinator = Stage1DriveCoordinator(bench.owner)
            bench.type("правка")
            var result: String? = null
            coordinator.leaveTestNoteWithTokens(
                drive,
                "client",
                "perm-1",
                DriveAccessTokenSource { "alice" },
                "android",
                100L,
                "n_draft",
                zeroWait,
            ) { result = it }
            check(desk.busy) { "enter phase must run on the writer queue" }
            bench.work()
            bench.show()
            same("правка", draft(), "draft checkpointed before detached network")
            check(!desk.busy) { "writer must be free while detached network I/O runs" }
            check(result == null) { "network must wait until drained" }

            bench.type("правка 2")
            settle()
            same("left:android:100", result, "Stage 1 result")
            same("альфа", file(), "real vault file must stay untouched")
            same("правка 2", draft(), "typing during detached I/O must be kept")
            same(2, drive.uploads, "genesis + note upload count")
        },
        "failed draft blocks Stage 1 before network" to {
            val drive = SyntheticDrive("ax1p.")
            val coordinator = Stage1DriveCoordinator(bench.owner)
            files.refuses = { it.endsWith(".draft") }
            bench.type("правка")
            var result: String? = null
            coordinator.leaveTestNoteWithTokens(
                drive,
                "client",
                "perm-1",
                DriveAccessTokenSource { "alice" },
                "android",
                100L,
                "n_blocked",
                zeroWait,
            ) { result = it }
            settle()
            same("draft_failed", result, "Stage 1 refusal on draft failure")
            check(bench.stuck) { "user must be told the draft failed" }
            same(0, drive.uploads, "no upload may run when draft fails")
        },
        "busy writer rejects Stage 1 immediately" to {
            val drive = SyntheticDrive("ax1p.")
            val coordinator = Stage1DriveCoordinator(bench.owner)
            desk.step(Attempt.CHANGE, { Then(null) {} }) {}
            check(desk.busy) { "writer must be busy" }
            var result: String? = null
            coordinator.leaveTestNoteWithTokens(
                drive,
                "client",
                "perm-1",
                DriveAccessTokenSource { "alice" },
                "android",
                100L,
                "n_busy",
                zeroWait,
            ) { result = it }
            same("busy", result, "Stage 1 must refuse when writer is busy")
            settle()
            same(0, drive.uploads, "no upload may run when busy")
        },
        "overlapping Stage 1 operation is refused while in flight" to {
            val drive = SyntheticDrive("ax1p.")
            val coordinator = Stage1DriveCoordinator(bench.owner)
            var first: String? = null
            var second: String? = null
            coordinator.leaveTestNoteWithTokens(
                drive,
                "client",
                "perm-1",
                DriveAccessTokenSource { "alice" },
                "android",
                100L,
                "n_first",
                zeroWait,
            ) { first = it }
            bench.work()
            bench.show()
            check(coordinator.busy) { "coordinator must stay busy during detached I/O" }
            coordinator.readOtherTestNoteWithTokens(
                drive,
                "client",
                "perm-1",
                DriveAccessTokenSource { "alice" },
                "macos",
                zeroWait,
            ) { second = it }
            same("busy", second, "overlapping call must return busy")
            settle()
            same("left:android:100", first, "first call must complete")
            same(2, drive.uploads, "only first call's genesis + note run")
        },
        "lost reply retries same prepared publication through writer without duplicate" to {
            val drive = SyntheticDrive("ax1p.")
            val coordinator = Stage1DriveCoordinator(bench.owner)
            val alice = DriveAccessTokenSource { "alice" }
            var init: String? = null
            coordinator.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 1L, "n_init", zeroWait) { init = it }
            settle()
            same("left:android:1", init, "initial genesis + note")
            val uploadsBefore = drive.uploads

            drive.loseNextPostAndRead = true
            var first: String? = null
            coordinator.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 100L, "n_lost", zeroWait) { first = it }
            settle()
            same("TRANSIENT", first, "lost reply result")
            check(coordinator.hasPendingPublication("perm-1")) { "pending publication must be retained" }
            same(1, drive.filesFor("alice").count { it.name == "ax1p.stage1test.plain.n_lost" }, "committed file count")

            var retry: String? = null
            coordinator.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 999L, "n_other", zeroWait) { retry = it }
            settle()
            same("left:android:100", retry, "retry must resume original publication")
            check(!coordinator.hasPendingPublication("perm-1")) { "pending publication must clear after verify" }
            same(uploadsBefore + 1, drive.uploads, "retry must not upload a second copy")
            same(1, drive.filesFor("alice").count { it.name == "ax1p.stage1test.plain.n_lost" }, "single file on server")
        },
        "auth expiry resumes for same account and isolates other account through writer" to {
            val drive = SyntheticDrive("ax1p.")
            val coordinator = Stage1DriveCoordinator(bench.owner)
            var aliceToken = "alice"
            val alice = DriveAccessTokenSource { aliceToken }
            var init: String? = null
            coordinator.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 1L, "n_init", zeroWait) { init = it }
            settle()
            same("left:android:1", init, "initial genesis + note")

            drive.onPostBeforeCommit = { drive.expiredTokens += "alice" }
            var expired: String? = null
            coordinator.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 100L, "n_auth", zeroWait) { expired = it }
            settle()
            same("authorization", expired, "expired grant result")
            check(coordinator.hasPendingPublication("perm-1")) { "alice pending publication retained" }
            same(0, drive.filesFor("alice").count { it.name == "ax1p.stage1test.plain.n_auth" }, "alice upload did not commit")
            val allocs = drive.generateIdCalls

            var bobResult: String? = null
            coordinator.leaveTestNoteWithTokens(
                drive,
                "client",
                "perm-2",
                DriveAccessTokenSource { "bob" },
                "macos",
                200L,
                "n_bob",
                zeroWait,
            ) { bobResult = it }
            settle()
            same("left:macos:200", bobResult, "bob operation succeeds independently")
            same(
                setOf("ax1p.stage1test.plain.genesis", "ax1p.stage1test.plain.n_bob"),
                drive.filesFor("bob").map { it.name }.toSet(),
                "bob only writes bob store",
            )
            check(coordinator.hasPendingPublication("perm-1")) { "alice pending publication stays intact" }

            aliceToken = "alice-fresh"
            var resumed: String? = null
            coordinator.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 999L, "n_unused", zeroWait) { resumed = it }
            settle()
            same("left:android:100", resumed, "alice resumes exact original publication")
            check(!coordinator.hasPendingPublication("perm-1")) { "pending publication cleared" }
            // Bob allocated 2 IDs (genesis + n_bob); Alice reused her retained allocation.
            same(allocs + 2, drive.generateIdCalls, "only bob allocated new IDs")
            same(1, drive.filesFor("alice").count { it.name == "ax1p.stage1test.plain.n_auth" }, "alice object persisted")
        },
        "Stage 1 through writer isolates ax1p from ax1 objects" to {
            val drive = SyntheticDrive("ax1p.")
            val secret = "ciphertext".encodeToByteArray()
            drive.seed("enc_1", "ax1.stage1test.plain.secret", secret, "alice")
            drive.forbiddenIds += "enc_1"
            val coordinator = Stage1DriveCoordinator(bench.owner)
            val alice = DriveAccessTokenSource { "alice" }

            var left: String? = null
            coordinator.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 50L, "n_iso", zeroWait) { left = it }
            settle()
            same("left:android:50", left, "leave ax1p note")

            var read: String? = null
            coordinator.readOtherTestNoteWithTokens(drive, "client", "perm-1", alice, "macos", zeroWait) { read = it }
            settle()
            same("read:android:50", read, "read ax1p note")

            var rt: String? = null
            coordinator.roundTripWithTokens(drive, "client", "perm-1", alice, "probe", zeroWait) { rt = it }
            settle()
            same("ok", rt, "round-trip ax1p note")

            var deleted: String? = null
            coordinator.deleteTestNotesWithTokens(drive, "client", "perm-1", alice, zeroWait) { deleted = it }
            settle()
            same("deleted:2", deleted, "delete only ax1p objects (genesis + note)")
            same(listOf("enc_1"), drive.filesFor("alice").map { it.id }, "ax1 object must remain")
            check(drive.filesFor("alice").single().bytes.contentEquals(secret)) { "ax1 bytes must stay intact" }
            check(drive.createdNames.isNotEmpty() && drive.createdNames.all { it.startsWith("ax1p.") }) {
                "all uploads must use ax1p."
            }
        },
        "simultaneous first creation through real leaveTestNote keeps genesis and both notes" to {
            val drive = SyntheticDrive("ax1p.")
            val other = ContractRun(openBench(), openBench, "$name (peer)")
            val coordA = Stage1DriveCoordinator(bench.owner)
            val coordB = Stage1DriveCoordinator(other.bench.owner)
            val alice = DriveAccessTokenSource { "alice" }

            var resA: String? = null
            var resB: String? = null
            coordA.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 10L, "n_a", zeroWait) { resA = it }
            coordB.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "macos", 20L, "n_b", zeroWait) { resB = it }
            bench.work()
            bench.show()
            other.bench.work()
            other.bench.show()
            bench.network()
            other.bench.network()
            // Simulate listing visibility lag after both clients observed the empty store (checkpoint c/+=0).
            drive.hideListing = true
            settle()
            other.settle()
            same("left:android:10", resA, "android first leave")
            same("left:macos:20", resB, "macos first leave")
            same(2, drive.filesFor("alice").count { it.name == "ax1p.stage1test.plain.genesis" }, "identical genesis files")

            drive.hideListing = false
            var syncA: String? = null
            var syncB: String? = null
            coordA.syncPullWithTokens(drive, "client", "perm-1", alice, zeroWait) { syncA = it }
            coordB.syncPullWithTokens(drive, "client", "perm-1", alice, zeroWait) { syncB = it }
            settle()
            other.settle()
            same("synced:3", syncA, "android sees genesis + both notes")
            same("synced:3", syncB, "macos sees genesis + both notes")

            var readA: String? = null
            var readB: String? = null
            coordA.readOtherTestNoteWithTokens(drive, "client", "perm-1", alice, "android", zeroWait) { readA = it }
            coordB.readOtherTestNoteWithTokens(drive, "client", "perm-1", alice, "macos", zeroWait) { readB = it }
            settle()
            other.settle()
            same("read:macos:20", readA, "android reads macos note")
            same("read:android:10", readB, "macos reads android note")
        },
        "restarted coordinator recovers persisted pending publication without duplicate" to {
            val drive = SyntheticDrive("ax1p.")
            val store = InMemoryStage1StateStore()
            val coord1 = Stage1DriveCoordinator(bench.owner, store)
            val alice = DriveAccessTokenSource { "alice" }
            var init: String? = null
            coord1.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 1L, "n_init", zeroWait) { init = it }
            settle()
            same("left:android:1", init, "initial note")
            val uploadsBefore = drive.uploads

            drive.loseNextPostAndRead = true
            var lost: String? = null
            coord1.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 77L, "n_survive", zeroWait) { lost = it }
            settle()
            same("TRANSIENT", lost, "lost reply persisted")

            // Fresh Writer bench + fresh coordinator backed only by the persisted store.
            val restarted = ContractRun(openBench(), openBench, "$name (restarted)")
            val coord2 = Stage1DriveCoordinator(restarted.bench.owner, store)
            val allocsBeforeResume = drive.generateIdCalls
            var retried: String? = null
            coord2.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 99L, "n_unused", zeroWait) { retried = it }
            restarted.settle()
            same("left:android:77", retried, "restarted coordinator resumes exact note")
            same(allocsBeforeResume, drive.generateIdCalls, "no new allocation on restart resume")
            same(uploadsBefore + 1, drive.uploads, "no duplicate upload on restart resume")
            same(1, drive.filesFor("alice").count { it.name == "ax1p.stage1test.plain.n_survive" }, "single object on server")
        },
        "non-draft enter failure reports failed instead of draft_failed" to {
            val failingOwner = object : Stage1OwnerPort by bench.owner {
                override fun enter(work: () -> Unit, done: () -> Unit, failed: (String) -> Unit, closed: () -> Unit) {
                    failed("failed")
                }
            }
            val coordinator = Stage1DriveCoordinator(failingOwner)
            var result: String? = null
            coordinator.leaveTestNoteWithTokens(
                SyntheticDrive("ax1p."),
                "client",
                "perm-1",
                DriveAccessTokenSource { "alice" },
                "android",
                10L,
                "n_fail",
                zeroWait,
            ) { result = it }
            same("failed", result, "non-draft enter failure must not masquerade as draft_failed")
            check(!coordinator.busy) { "coordinator must release busy on failure" }
        },
        "unresponsive owner timeout releases coordinator and ignores late reply" to {
            var lateReply: (() -> Unit)? = null
            val silentOwner = object : Stage1OwnerPort by bench.owner {
                override fun enter(work: () -> Unit, done: () -> Unit, failed: (String) -> Unit, closed: () -> Unit) {
                    lateReply = {
                        work()
                        done()
                    }
                }
            }
            val coordinator = Stage1DriveCoordinator(silentOwner)
            val results = mutableListOf<String>()
            val handle = coordinator.leaveTestNoteWithTokens(
                SyntheticDrive("ax1p."),
                "client",
                "perm-1",
                DriveAccessTokenSource { "alice" },
                "android",
                10L,
                "n_silent",
                zeroWait,
            ) { results += it }
            check(coordinator.busy) { "coordinator stays busy while awaiting owner" }
            handle.timeout()
            same(listOf("failed"), results, "timeout resolves exactly once")
            check(!coordinator.busy) { "timeout releases coordinator" }
            lateReply?.invoke()
            settle()
            same(listOf("failed"), results, "late callback must be ignored after timeout")
        },
        "store save failure blocks publication before network upload" to {
            val drive = SyntheticDrive("ax1p.")
            val refusingStore = object : Stage1StateStore {
                override fun load(): Stage1StateLoad = Stage1StateLoad.absent()
                override fun save(serialized: String): Boolean = false
                override fun clear() = Unit
            }
            val coordinator = Stage1DriveCoordinator(bench.owner, refusingStore)
            var result: String? = null
            coordinator.leaveTestNoteWithTokens(
                drive,
                "client",
                "perm-1",
                DriveAccessTokenSource { "alice" },
                "android",
                10L,
                "n_unsaved",
                zeroWait,
            ) { result = it }
            settle()
            same("storage_failed", result, "failed pre-POST save must abort publication")
            same(0, drive.uploads, "no upload may execute when pre-POST save fails")
            check(!coordinator.busy) { "coordinator releases busy after storage_failed" }
        },
        "corrupted persisted state fails closed without treating store as empty" to {
            val drive = SyntheticDrive("ax1p.")
            val corruptRaw = "{corrupt"
            val corruptStore = object : Stage1StateStore {
                var saved = corruptRaw
                override fun load(): Stage1StateLoad = Stage1StateLoad.loaded(saved)
                override fun save(serialized: String): Boolean {
                    saved = serialized
                    return true
                }

                override fun clear() = Unit
            }
            val coordinator = Stage1DriveCoordinator(bench.owner, corruptStore)
            var result: String? = null
            coordinator.leaveTestNoteWithTokens(
                drive,
                "client",
                "perm-1",
                DriveAccessTokenSource { "alice" },
                "android",
                10L,
                "n_corrupt",
                zeroWait,
            ) { result = it }
            settle()
            same("corrupted_state", result, "corrupt state must fail closed")
            same(0, drive.uploads, "corrupt state must never trigger uploads")
            same(corruptRaw, corruptStore.saved, "corrupt state must not be overwritten")
            check(!coordinator.busy) { "coordinator releases busy after corrupted_state" }
        },
        "timeout during write blocks new request until late reply finishes on FakeDrive" to {
            val drive = SyntheticDrive("ax1p.")
            val store = InMemoryStage1StateStore()
            val coordinator = Stage1DriveCoordinator(bench.owner, store)
            val alice = DriveAccessTokenSource { "alice" }
            var init: String? = null
            coordinator.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 1L, "n_init", zeroWait) { init = it }
            settle()
            same("left:android:1", init, "initial store created")
            val uploadsAfterInit = drive.uploads

            val op1Results = mutableListOf<String>()
            val handle = coordinator.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 100L, "n_slow", zeroWait) {
                op1Results += it
            }
            // Step enter -> prepareNote (off writer queue) -> persistOnly commit; POST now sits queued in network().
            bench.work()
            bench.show()
            bench.network()
            bench.work()
            bench.show()
            same(uploadsAfterInit, drive.uploads, "POST must not have run before timeout")
            check(coordinator.busy) { "coordinator busy during detached write" }

            handle.timeout()
            same(listOf("failed"), op1Results, "timeout resolves caller once")
            check(coordinator.busy) { "barrier stays busy while detached write is in flight" }

            val blockedResults = mutableListOf<String>()
            coordinator.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 200L, "n_blocked", zeroWait) {
                blockedResults += it
            }
            same(listOf("busy"), blockedResults, "new request refused while timed-out write is in flight")
            same(uploadsAfterInit, drive.uploads, "blocked request does not upload")

            settle()
            same(listOf("failed"), op1Results, "late reply must not fire callback a second time")
            check(!coordinator.busy) { "late reply releases completion barrier" }
            same(uploadsAfterInit + 1, drive.uploads, "late POST committed once")
            same(1, drive.filesFor("alice").count { it.name == "ax1p.stage1test.plain.n_slow" }, "late object stored once")
            check(!coordinator.hasPendingPublication("perm-1")) { "pending cleared after late commit" }

            var after: String? = null
            coordinator.leaveTestNoteWithTokens(drive, "client", "perm-1", alice, "android", 300L, "n_after", zeroWait) { after = it }
            settle()
            same("left:android:300", after, "follow-up request runs after barrier clears")
            same(uploadsAfterInit + 2, drive.uploads, "no duplicate uploads")
        },
    )
}
