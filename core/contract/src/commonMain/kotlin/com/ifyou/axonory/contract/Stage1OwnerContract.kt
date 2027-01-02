package com.ifyou.axonory.contract

import com.ifyou.axonory.InMemoryStage1StateStore
import com.ifyou.axonory.Stage1DriveCoordinator
import com.ifyou.axonory.Stage1OwnerPort
import com.ifyou.axonory.Stage1StateLoad
import com.ifyou.axonory.Stage1StateStore
import com.ifyou.axonory.drive.APP_DATA_SCOPE
import com.ifyou.axonory.drive.DRIVE_ABOUT_ENDPOINT
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveHttp
import com.ifyou.axonory.drive.DriveRequest
import com.ifyou.axonory.drive.DriveResponse
import com.ifyou.axonory.drive.DriveWait
import com.ifyou.axonory.drive.GOOGLE_TOKENINFO_ENDPOINT
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Then
import com.ifyou.axonory.storage.FileValue
import com.ifyou.axonory.storage.ImportSource
import com.ifyou.axonory.storage.Note
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.window.Arrival
import com.ifyou.axonory.window.Browser
import com.ifyou.axonory.window.Door
import com.ifyou.axonory.window.Found
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent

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
            val drive = ContractFakeDrive()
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
            val drive = ContractFakeDrive()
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
            val drive = ContractFakeDrive()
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
            val drive = ContractFakeDrive()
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
            val drive = ContractFakeDrive()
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
            val drive = ContractFakeDrive()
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
            val drive = ContractFakeDrive()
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
            val drive = ContractFakeDrive()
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
            val drive = ContractFakeDrive()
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
                ContractFakeDrive(),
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
                ContractFakeDrive(),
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
            val drive = ContractFakeDrive()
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
            val drive = ContractFakeDrive()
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
            val drive = ContractFakeDrive()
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

    private const val NOTE = "a.md"

    private object Notes : ImportSource {
        private val texts = mapOf(NOTE to "альфа")
        override fun childrenAt(folder: String) = texts.keys.map { Item(it, false) }
        override fun load(path: String, binary: Boolean) = texts.getValue(path)
    }

    private class Files(
        override val identity: String,
        override val visible: Boolean,
        val names: MutableMap<String, String> = mutableMapOf(),
    ) : WorkingFiles {
        var refuses: (String) -> Boolean = { false }
        override fun mkdir(path: String) = Status.OK
        override fun digest(text: String) = text.hashCode().toString()
        override fun fetch(name: String) = FileValue(names[name])
        override fun put(name: String, expected: String?, value: String?): Status {
            if (refuses(name)) return Status.ACCESS
            if (names[name] != expected) return Status.CONFLICT
            if (value == null) names.remove(name) else names[name] = value
            return Status.OK
        }

        fun copy() = WorkingVault(Files(identity, visible, names.toMutableMap()))
    }

    private class Shelf(files: Files) : Browser {
        val vault = WorkingVault(files)
        override val key = files.identity
        override val label = "stage1-contract"
        override val notes = vault
        override val portable = true
    }

    private class ContractRun(val bench: Stage1OwnerBench, val openBench: () -> Stage1OwnerBench, val name: String) {
        val window = bench.window
        val desk = bench.desk
        val files = Files("00000000-0000-4000-8000-00000000000c", visible = true)

        init {
            val shelf = Shelf(files)
            same(Status.OK, shelf.vault.initialize(Notes).status, "new vault")
            window.accept(
                WindowIntent.Enter(
                    object : Door {
                        override fun open() = Found(
                            Arrival(
                                shelf,
                                shelf.vault.store,
                                Place(Route.Folder("")),
                                emptyList(),
                                emptySet(),
                                whole = false,
                                greeting = null,
                            ),
                        )

                        override fun leaving() = Unit
                        override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
                        override fun failed() = error("$name: vault failed to open")
                    },
                ),
            )
            settle()
            window.accept(WindowIntent.Go(Place(Route.Folder(""), Pick.Note(NOTE)), null))
            settle()
            same("альфа", desk.text(), "initial note text")
        }

        fun check(right: Boolean, message: () -> String) {
            if (!right) error("$name: ${message()}")
        }

        fun same(expected: Any?, found: Any?, what: String) = check(expected == found) { "$what: expected $expected, found $found" }

        fun settle() = repeat(12) {
            bench.work()
            bench.show()
            bench.network()
            bench.work()
            bench.show()
        }

        fun file() = files.names["/$NOTE"]?.let { Note(it).body }
        fun draft() = checkNotNull(files.copy().read(NOTE).document).takeIf { it.hasDraft }?.initial
    }
}

private class ContractFakeDrive : DriveHttp {
    class Stored(val id: String, val name: String, val bytes: ByteArray) {
        fun meta() = """{"id":"$id","name":"$name","size":"${bytes.size}","trashed":false}"""
    }

    private val spaces = mutableMapOf<String, MutableList<Stored>>()
    private var nextId = 0
    val expiredTokens = mutableSetOf<String>()
    val forbiddenIds = mutableSetOf<String>()
    val createdNames = mutableListOf<String>()
    var uploads = 0
    var generateIdCalls = 0
    var hideListing = false
    var loseNextPostAndRead = false
    private var failReadCount = 0
    var onPostBeforeCommit: (() -> Unit)? = null

    fun filesFor(account: String) = spaces.getOrPut(account) { mutableListOf() }

    fun seed(id: String, name: String, bytes: ByteArray, account: String) {
        filesFor(account) += Stored(id, name, bytes.copyOf())
    }

    private fun json(body: String, status: Int = 200) = DriveResponse(status, body.encodeToByteArray())

    override fun execute(request: DriveRequest, bearer: String, maxBytes: Int): DriveResponse? {
        if (bearer in expiredTokens) return json("""{"error":"invalid_token"}""", 401)
        if (request.url == GOOGLE_TOKENINFO_ENDPOINT) return json("""{"aud":"client","scope":"$APP_DATA_SCOPE"}""")
        if (request.url == DRIVE_ABOUT_ENDPOINT) {
            val perm = if (bearer == "bob") "perm-2" else "perm-1"
            return json("""{"user":{"permissionId":"$perm"}}""")
        }
        val mapped = if (bearer == "alice-fresh") "alice" else bearer
        val files = filesFor(mapped)
        val path = request.url.substringAfter("/drive/v3/")
        if (request.method == "POST") {
            return handleUpload(request, bearer, files)
        }
        if (request.method == "DELETE") {
            val id = path.removePrefix("files/")
            if (id in forbiddenIds) error("must not delete forbidden object $id")
            files.removeAll { it.id == id }
            return DriveResponse(204, ByteArray(0))
        }
        return when (path) {
            "files/generateIds" -> {
                generateIdCalls++
                json("""{"ids":["f${++nextId}"]}""")
            }

            "changes/startPageToken" -> json("""{"startPageToken":"c/+=${files.size}"}""")

            "files" -> {
                val q = request.query["q"].orEmpty()
                val exact = if ("name = '" in q) q.substringAfter("name = '").dropLast(1) else ""
                val matched = when {
                    hideListing -> emptyList()
                    exact.isEmpty() -> files
                    else -> files.filter { it.name == exact }
                }
                json("""{"files":[${matched.joinToString(",") { it.meta() }}]}""")
            }

            "changes" -> {
                val entries = files.joinToString(",") { """{"removed":false,"fileId":"${it.id}","file":${it.meta()}}""" }
                json("""{"changes":[$entries],"newStartPageToken":"c/+=${files.size}"}""")
            }

            else -> handleRead(request, path, files)
        }
    }

    private fun handleUpload(request: DriveRequest, bearer: String, files: MutableList<Stored>): DriveResponse? {
        val boundary = checkNotNull(request.contentType).substringAfter("multipart/related; boundary=")
        val raw = checkNotNull(request.body)
        val header = raw.decodeToString().substringBefore("application/octet-stream\r\n\r\n") + "application/octet-stream\r\n\r\n"
        val id = Regex(""""id":"([^"]+)"""").find(header)?.groupValues?.get(1).orEmpty()
        val name = Regex(""""name":"([^"]+)"""").find(header)?.groupValues?.get(1).orEmpty()
        check(name.startsWith("ax1p.")) { "unexpected upload name: $name" }
        createdNames += name
        onPostBeforeCommit?.also { onPostBeforeCommit = null }?.invoke()
        if (bearer in expiredTokens) return json("""{"error":"invalid_token"}""", 401)
        uploads++
        if (files.any { it.id == id }) return json("{}", 409)
        val end = raw.size - "\r\n--$boundary--\r\n".length
        files += Stored(id, name, raw.copyOfRange(header.length, end))
        if (loseNextPostAndRead) {
            loseNextPostAndRead = false
            failReadCount = 3
            return null
        }
        return json("""{"id":"$id"}""")
    }

    private fun handleRead(request: DriveRequest, path: String, files: List<Stored>): DriveResponse? {
        val id = path.removePrefix("files/")
        if (id in forbiddenIds) error("must not read forbidden object $id")
        if (failReadCount > 0) {
            failReadCount--
            return null
        }
        val file = files.firstOrNull { it.id == id } ?: return json("{}", 404)
        return if (request.query["alt"] == "media") DriveResponse(200, file.bytes) else json(file.meta())
    }
}
