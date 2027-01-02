package com.ifyou.axonory

import com.ifyou.axonory.drive.APP_DATA_SCOPE
import com.ifyou.axonory.drive.DRIVE_ABOUT_ENDPOINT
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveHttp
import com.ifyou.axonory.drive.DriveRequest
import com.ifyou.axonory.drive.DriveResponse
import com.ifyou.axonory.drive.DriveWait
import com.ifyou.axonory.drive.GOOGLE_TOKENINFO_ENDPOINT
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Stage1DriveCoordinatorTest {
    private val zeroWait = DriveWait { _, _ -> }

    @Test fun executesAllFiveOperationsThroughOwnerPhases() {
        val owner = ManualStage1Owner()
        val store = InMemoryStage1StateStore()
        val coordinator = Stage1DriveCoordinator(owner, store)
        val drive = CoordinatorFakeDrive()
        val tokens = DriveAccessTokenSource { "alice" }

        assertEquals("ok", runOp(owner) { coordinator.roundTripWithTokens(drive, "c", "perm-1", tokens, "hello", zeroWait, it) })
        assertTrue(drive.filesFor("alice").isEmpty())

        assertEquals(
            "left:android:100",
            runOp(owner) { coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", tokens, "android", 100L, "n1", zeroWait, it) },
        )
        assertEquals(2, drive.filesFor("alice").size)
        assertEquals("synced:2", runOp(owner) { coordinator.syncPullWithTokens(drive, "c", "perm-1", tokens, zeroWait, it) })
        assertEquals(
            "none",
            runOp(owner) {
                coordinator.readOtherTestNoteWithTokens(drive, "c", "perm-1", tokens, "android", zeroWait, it)
            },
        )
        assertEquals(
            "read:android:100",
            runOp(owner) { coordinator.readOtherTestNoteWithTokens(drive, "c", "perm-1", tokens, "macos", zeroWait, it) },
        )
        assertEquals("deleted:2", runOp(owner) { coordinator.deleteTestNotesWithTokens(drive, "c", "perm-1", tokens, zeroWait, it) })
        assertTrue(drive.filesFor("alice").isEmpty())
        assertEquals(listOf("enter", "detached", "commit", "deliver"), owner.lastTrace)
    }

    @Test fun refusesWhenOwnerBusyOverlappingDraftFailsOrSignedOut() {
        val owner = ManualStage1Owner()
        val coordinator = Stage1DriveCoordinator(owner)
        val drive = CoordinatorFakeDrive()
        val tokens = DriveAccessTokenSource { "alice" }

        val blankResults = mutableListOf<String>()
        coordinator.leaveTestNoteWithTokens(drive, "c", "", tokens, "android", 10L, wait = zeroWait) { blankResults += it }
        assertEquals(listOf("signed_out"), blankResults)
        assertFalse(coordinator.hasPendingPublication(""))

        owner.busy = true
        val busyResults = mutableListOf<String>()
        coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", tokens, "android", 10L, wait = zeroWait) { busyResults += it }
        assertEquals(listOf("busy"), busyResults)
        owner.busy = false

        owner.failEnterReason = "draft_failed"
        val draftResults = mutableListOf<String>()
        coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", tokens, "android", 10L, wait = zeroWait) { draftResults += it }
        owner.drain()
        assertEquals(listOf("draft_failed"), draftResults)
        assertFalse(coordinator.busy)

        owner.failEnterReason = "failed"
        val genericResults = mutableListOf<String>()
        coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", tokens, "android", 10L, wait = zeroWait) { genericResults += it }
        owner.drain()
        assertEquals(listOf("failed"), genericResults)
        assertFalse(coordinator.busy)
        owner.failEnterReason = null

        val first = mutableListOf<String>()
        val second = mutableListOf<String>()
        coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", tokens, "android", 10L, wait = zeroWait) { first += it }
        assertTrue(coordinator.busy)
        coordinator.readOtherTestNoteWithTokens(drive, "c", "perm-1", tokens, "macos", zeroWait) { second += it }
        assertEquals(listOf("busy"), second)
        owner.drain()
        assertFalse(coordinator.busy)
        assertEquals(listOf("left:android:10"), first)
    }

    @Test fun retainsPendingPublicationAcrossRestartAndIsolatesAccounts() {
        val owner = ManualStage1Owner()
        val store = InMemoryStage1StateStore()
        val coordinator = Stage1DriveCoordinator(owner, store)
        val drive = CoordinatorFakeDrive()
        val alice = DriveAccessTokenSource { "alice" }
        val bob = DriveAccessTokenSource { "bob" }

        assertEquals(
            "left:android:1",
            runOp(owner) { coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 1L, "n_init", zeroWait, it) },
        )
        val uploadsAfterInit = drive.uploads

        drive.losePostAndRead = true
        val first =
            runOp(owner) { coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 100L, "n_lost", zeroWait, it) }
        assertEquals("TRANSIENT", first)
        assertTrue(coordinator.hasPendingPublication("perm-1"))
        assertFalse(coordinator.hasPendingPublication("perm-2"))
        assertEquals(uploadsAfterInit + 1, drive.uploads)

        // Simulate process restart with a brand-new owner and coordinator backed by the same persisted store.
        drive.losePostAndRead = false
        val restartedOwner = ManualStage1Owner()
        val restarted = Stage1DriveCoordinator(restartedOwner, store)
        val bobResult = runOp(restartedOwner) {
            restarted.leaveTestNoteWithTokens(drive, "c", "perm-2", bob, "macos", 200L, "n_bob", zeroWait, it)
        }
        assertEquals("left:macos:200", bobResult)
        assertEquals(2, drive.filesFor("bob").size)
        val uploadsAfterBob = drive.uploads

        val retried = runOp(restartedOwner) {
            restarted.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 999L, "n_new", zeroWait, it)
        }
        assertEquals("left:android:100", retried)
        assertFalse(restarted.hasPendingPublication("perm-1"))
        assertEquals(uploadsAfterBob, drive.uploads)
        assertEquals(1, drive.filesFor("alice").count { it.name == "ax1p.stage1test.plain.n_lost" })
    }

    @Test fun windowCloseDuringEnterAndDetachedReleasesState() {
        val owner = ManualStage1Owner()
        val store = InMemoryStage1StateStore()
        val coordinator = Stage1DriveCoordinator(owner, store)
        val drive = CoordinatorFakeDrive()
        val alice = DriveAccessTokenSource { "alice" }

        owner.closeOnEnter = true
        val enterClosed = mutableListOf<String>()
        coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 10L, "n_c1", zeroWait) { enterClosed += it }
        owner.drain()
        assertEquals(listOf("cancelled"), enterClosed)
        assertFalse(coordinator.busy)
        owner.closeOnEnter = false

        owner.closeOnDetached = true
        val detachedClosed = mutableListOf<String>()
        coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 20L, "n_c2", zeroWait) { detachedClosed += it }
        owner.drain()
        assertEquals(listOf("cancelled"), detachedClosed)
        assertFalse(coordinator.busy)
        // Persisted intermediate genesis publication stays durable for next launch.
        assertTrue(store.load().serialized.orEmpty().contains("genesis"))
    }

    @Test fun timeoutOnUnresponsiveOwnerReleasesCoordinatorAndIgnoresLateReply() {
        val silent = ManualStage1Owner().apply { silentEnter = true }
        val coordinator = Stage1DriveCoordinator(silent)
        val drive = CoordinatorFakeDrive()
        val results = mutableListOf<String>()
        val handle = coordinator.leaveTestNoteWithTokens(
            drive,
            "c",
            "perm-1",
            DriveAccessTokenSource { "alice" },
            "android",
            10L,
            wait = zeroWait,
        ) { results += it }
        assertTrue(coordinator.busy)

        handle.timeout()
        assertEquals(listOf("failed"), results)
        assertFalse(coordinator.busy)

        // Late callback from silent owner must not fire onResult a second time.
        silent.releaseSilentEnter()
        silent.drain()
        assertEquals(listOf("failed"), results)
        assertFalse(coordinator.busy)
    }

    @Test fun handlesExceptionsPropagatesCancellationAndReportsAuthFailure() {
        val owner = ManualStage1Owner()
        val coordinator = Stage1DriveCoordinator(owner)
        val exploding = DriveHttp { _, _, _ -> error("boom") }
        val result = runOp(owner) {
            coordinator.roundTripWithTokens(exploding, "c", "perm-1", DriveAccessTokenSource { "alice" }, "note", zeroWait, it)
        }
        assertEquals("failed", result)
        assertFalse(coordinator.busy)

        val cancelling = DriveHttp { _, _, _ -> throw CancellationException("stop") }
        owner.lastTrace.clear()
        val cancelOut = mutableListOf<String>()
        coordinator.roundTripWithTokens(cancelling, "c", "perm-1", DriveAccessTokenSource { "alice" }, "note", zeroWait) { cancelOut += it }
        assertFailsWith<CancellationException> { owner.drain() }

        val rejected = DriveHttp { _, _, _ -> DriveResponse(401, "{}".encodeToByteArray()) }
        val authResult = runOp(owner) {
            coordinator.deleteTestNotesWithTokens(rejected, "c", "perm-1", DriveAccessTokenSource { "alice" }, zeroWait, it)
        }
        assertEquals("authorization", authResult)
        assertFalse(coordinator.busy)
    }

    @Test fun saveFailureBlocksPublicationBeforeNetworkUpload() {
        val owner = ManualStage1Owner()
        val store = FailingStage1StateStore(failSave = true)
        val coordinator = Stage1DriveCoordinator(owner, store)
        val drive = CoordinatorFakeDrive()
        val alice = DriveAccessTokenSource { "alice" }

        val failed = runOp(owner) {
            coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 10L, "n_unpersisted", zeroWait, it)
        }
        assertEquals("storage_failed", failed)
        assertEquals(0, drive.uploads)
        assertFalse(coordinator.busy)
        assertFalse(coordinator.hasPendingPublication("perm-1"))

        store.failSave = false
        val recovered = runOp(owner) {
            coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 20L, "n_persisted", zeroWait, it)
        }
        assertEquals("left:android:20", recovered)
        assertEquals(2, drive.uploads)
    }

    @Test fun corruptedOrUnreadablePersistedStateFailsClosedWithoutTreatingAsEmpty() {
        val corruptRaw = "{broken"
        val corruptStore = FailingStage1StateStore(initial = corruptRaw)
        val corruptOwner = ManualStage1Owner()
        val corruptCoordinator = Stage1DriveCoordinator(corruptOwner, corruptStore)
        val drive = CoordinatorFakeDrive()
        val alice = DriveAccessTokenSource { "alice" }

        val corruptResult = runOp(corruptOwner) {
            corruptCoordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 10L, "n_corrupt", zeroWait, it)
        }
        assertEquals("corrupted_state", corruptResult)
        assertEquals(0, drive.uploads)
        assertEquals(0, drive.generateIdCalls)
        assertEquals(corruptRaw, corruptStore.stored)
        assertFalse(corruptCoordinator.busy)

        val unreadableStore = FailingStage1StateStore(failLoad = true)
        val unreadableOwner = ManualStage1Owner()
        val unreadableCoordinator = Stage1DriveCoordinator(unreadableOwner, unreadableStore)
        val unreadableResult = runOp(unreadableOwner) {
            unreadableCoordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 20L, "n_unread", zeroWait, it)
        }
        assertEquals("storage_failed", unreadableResult)
        assertEquals(0, drive.uploads)
        assertFalse(unreadableCoordinator.busy)
    }

    @Test fun timeoutDuringWriteHoldsBarrierRejectsNewRequestAndCommitsLateReply() {
        val owner = ManualStage1Owner()
        val coordinator = Stage1DriveCoordinator(owner, FailingStage1StateStore())
        val drive = CoordinatorFakeDrive()
        val alice = DriveAccessTokenSource { "alice" }

        assertEquals(
            "left:android:1",
            runOp(owner) { coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 1L, "n_init", zeroWait, it) },
        )
        val uploadsAfterInit = drive.uploads

        val op1 = mutableListOf<String>()
        val handle = coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 100L, "n_slow", zeroWait) { op1 += it }
        assertTrue(owner.stepOne()) // enter
        assertTrue(owner.stepOne()) // detached prepareNote (pre-POST)
        assertEquals(uploadsAfterInit, drive.uploads)

        handle.timeout()
        assertEquals(listOf("failed"), op1)
        assertTrue(coordinator.busy)

        val blocked = mutableListOf<String>()
        val allocsBeforeBlocked = drive.generateIdCalls
        coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 200L, "n_new", zeroWait) { blocked += it }
        assertEquals(listOf("busy"), blocked)
        assertEquals(allocsBeforeBlocked, drive.generateIdCalls)
        assertEquals(uploadsAfterInit, drive.uploads)

        owner.drain() // late POST completes and commits server truth
        assertEquals(listOf("failed"), op1)
        assertFalse(coordinator.busy)
        assertFalse(coordinator.hasPendingPublication("perm-1"))
        assertEquals(uploadsAfterInit + 1, drive.uploads)
        assertEquals(1, drive.filesFor("alice").count { it.name == "ax1p.stage1test.plain.n_slow" })

        val followUp = runOp(owner) {
            coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 200L, "n_new", zeroWait, it)
        }
        assertEquals("left:android:200", followUp)
        assertEquals(uploadsAfterInit + 2, drive.uploads)
    }

    @Test fun timeoutDuringWriteWithLostReplyPersistsPendingPublicationForRetry() {
        val owner = ManualStage1Owner()
        val store = FailingStage1StateStore()
        val coordinator = Stage1DriveCoordinator(owner, store)
        val drive = CoordinatorFakeDrive()
        val alice = DriveAccessTokenSource { "alice" }

        assertEquals(
            "left:android:1",
            runOp(owner) { coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 1L, "n_init", zeroWait, it) },
        )
        drive.losePostAndRead = true
        val uploadsBeforeLost = drive.uploads
        val op = mutableListOf<String>()
        val handle = coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 300L, "n_slow_lost", zeroWait) { op += it }
        assertTrue(owner.stepOne()) // enter
        assertTrue(owner.stepOne()) // detached prepareNote (pre-POST)
        assertEquals(uploadsBeforeLost, drive.uploads)

        handle.timeout()
        assertEquals(listOf("failed"), op)
        assertTrue(coordinator.busy)
        val blocked = mutableListOf<String>()
        coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 400L, "n_ignored", zeroWait) { blocked += it }
        assertEquals(listOf("busy"), blocked)

        owner.drain() // late lost-reply POST finishes on server
        assertEquals(listOf("failed"), op)
        assertFalse(coordinator.busy)
        assertTrue(coordinator.hasPendingPublication("perm-1"))
        assertTrue(store.stored.orEmpty().contains("n_slow_lost"))

        drive.losePostAndRead = false
        val resumed = runOp(owner) {
            coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 400L, "n_ignored", zeroWait, it)
        }
        assertEquals("left:android:300", resumed)
        assertFalse(coordinator.hasPendingPublication("perm-1"))
        assertEquals(uploadsBeforeLost + 1, drive.uploads)
        assertEquals(1, drive.filesFor("alice").count { it.name == "ax1p.stage1test.plain.n_slow_lost" })
    }

    @Test fun lateReplyAfterTimeoutKeepsPendingPublicationWhenItsEndCannotBeSaved() {
        val owner = ManualStage1Owner()
        val store = FailingStage1StateStore()
        val coordinator = Stage1DriveCoordinator(owner, store)
        val drive = CoordinatorFakeDrive()
        val alice = DriveAccessTokenSource { "alice" }

        assertEquals(
            "left:android:1",
            runOp(owner) { coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 1L, "n_init", zeroWait, it) },
        )
        val uploadsBefore = drive.uploads
        val op = mutableListOf<String>()
        val handle = coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 100L, "n_slow", zeroWait) { op += it }
        assertTrue(owner.stepOne()) // enter
        assertTrue(owner.stepOne()) // detached prepareNote (pre-POST)
        handle.timeout()
        store.failSave = true
        owner.drain() // the late POST is confirmed, and the disk refuses
        assertEquals(listOf("failed"), op)
        assertFalse(coordinator.busy)
        assertTrue(coordinator.hasPendingPublication("perm-1"))

        store.failSave = false
        val resumed = runOp(owner) {
            coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 200L, "n_new", zeroWait, it)
        }
        assertEquals("left:android:100", resumed)
        assertFalse(coordinator.hasPendingPublication("perm-1"))
        assertEquals(uploadsBefore + 1, drive.uploads)
    }

    @Test fun publicSwiftFacingMethodsReportFailuresWithoutThrowing() {
        val owner = ManualStage1Owner()
        val coordinator = Stage1DriveCoordinator(owner)
        owner.busy = true
        val results = mutableListOf<String>()
        coordinator.roundTrip("c", "perm-1", "tok", "note") { results += it }
        coordinator.leaveTestNote("c", "perm-1", "tok", "macos", 1L) { results += it }
        coordinator.readOtherTestNote("c", "perm-1", "tok", "macos") { results += it }
        coordinator.deleteTestNotes("c", "perm-1", "tok") { results += it }
        assertEquals(listOf("busy", "busy", "busy", "busy"), results)
    }

    private fun runOp(owner: ManualStage1Owner, start: ((String) -> Unit) -> Stage1OperationHandle): String {
        owner.lastTrace.clear()
        val out = mutableListOf<String>()
        val handle = start { out += it }
        owner.drain()
        handle.timeout()
        return out.single()
    }
}

internal class ManualStage1Owner : Stage1OwnerPort {
    override var busy: Boolean = false
    var failEnterReason: String? = null
    var closeOnEnter: Boolean = false
    var closeOnDetached: Boolean = false
    var silentEnter: Boolean = false
    private var delayedEnter: (() -> Unit)? = null
    val lastTrace = mutableListOf<String>()
    private val queue = ArrayDeque<() -> Unit>()

    override fun enter(work: () -> Unit, done: () -> Unit, failed: (String) -> Unit, closed: () -> Unit) {
        val run = {
            lastTrace += "enter"
            val failure = failEnterReason
            when {
                closeOnEnter -> closed()

                failure != null -> failed(failure)

                else -> {
                    work()
                    done()
                }
            }
        }
        if (silentEnter) {
            delayedEnter = run
        } else {
            queue.addLast(run)
        }
    }

    override fun detached(work: () -> Unit, commit: () -> Unit, deliver: () -> Unit, closed: () -> Unit) {
        queue.addLast {
            lastTrace += "detached"
            try {
                work()
            } finally {
                lastTrace += "commit"
                commit()
                if (closeOnDetached) {
                    closed()
                } else {
                    lastTrace += "deliver"
                    deliver()
                }
            }
        }
    }

    override fun recover(work: () -> Unit, done: () -> Unit) {
        queue.addLast {
            lastTrace += "recover"
            work()
            done()
        }
    }

    fun releaseSilentEnter() {
        delayedEnter?.let { queue.addLast(it) }
        delayedEnter = null
    }

    fun stepOne(): Boolean {
        val next = queue.removeFirstOrNull() ?: return false
        next()
        return true
    }

    fun drain() {
        while (queue.isNotEmpty()) queue.removeFirst().invoke()
    }
}

internal class FailingStage1StateStore(var initial: String? = null, var failLoad: Boolean = false, var failSave: Boolean = false) :
    Stage1StateStore {
    var stored: String? = initial

    override fun load(): Stage1StateLoad = if (failLoad) {
        Stage1StateLoad.failed()
    } else {
        stored?.let(Stage1StateLoad::loaded) ?: Stage1StateLoad.absent()
    }

    override fun save(serialized: String): Boolean {
        if (failSave) return false
        stored = serialized
        return true
    }

    override fun clear() {
        stored = null
    }
}

private class CoordinatorFakeDrive : DriveHttp {
    class Stored(val id: String, val name: String, val bytes: ByteArray) {
        fun meta() = """{"id":"$id","name":"$name","size":"${bytes.size}","trashed":false}"""
    }

    private val spaces = mutableMapOf<String, MutableList<Stored>>()
    private var nextId = 0
    var generateIdCalls = 0
    var uploads = 0
    var losePostAndRead = false

    fun filesFor(account: String) = spaces.getOrPut(account) { mutableListOf() }

    private fun json(body: String, status: Int = 200) = DriveResponse(status, body.encodeToByteArray())

    override fun execute(request: DriveRequest, bearer: String, maxBytes: Int): DriveResponse? {
        if (request.url == GOOGLE_TOKENINFO_ENDPOINT) return json("""{"aud":"c","scope":"$APP_DATA_SCOPE"}""")
        if (request.url == DRIVE_ABOUT_ENDPOINT) {
            val id = if (bearer == "alice") "perm-1" else "perm-2"
            return json("""{"user":{"permissionId":"$id"}}""")
        }
        val files = filesFor(bearer)
        val path = request.url.substringAfter("/drive/v3/")
        if (request.method == "POST") {
            uploads++
            val boundary = checkNotNull(request.contentType).substringAfter("multipart/related; boundary=")
            val raw = checkNotNull(request.body)
            val header = raw.decodeToString().substringBefore("application/octet-stream\r\n\r\n") + "application/octet-stream\r\n\r\n"
            val meta = header.substringAfter("\r\n\r\n").substringBefore("\r\n")
            val id = Regex(""""id":"([^"]+)"""").find(meta)?.groupValues?.get(1).orEmpty()
            val name = Regex(""""name":"([^"]+)"""").find(meta)?.groupValues?.get(1).orEmpty()
            assertTrue(name.startsWith("ax1p."))
            val end = raw.size - "\r\n--$boundary--\r\n".length
            files += Stored(id, name, raw.copyOfRange(header.length, end))
            return if (losePostAndRead) null else json("""{"id":"$id"}""")
        }
        if (request.method == "DELETE") {
            files.removeAll { it.id == path.removePrefix("files/") }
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
                val matched = if (exact.isEmpty()) files else files.filter { it.name == exact }
                json("""{"files":[${matched.joinToString(",") { it.meta() }}]}""")
            }

            "changes" -> {
                val entries = files.joinToString(",") { """{"removed":false,"fileId":"${it.id}","file":${it.meta()}}""" }
                json("""{"changes":[$entries],"newStartPageToken":"c/+=${files.size}"}""")
            }

            else -> {
                val id = path.removePrefix("files/")
                val file = files.firstOrNull { it.id == id } ?: return json("{}", 404)
                if (losePostAndRead) return null
                if (request.query["alt"] == "media") DriveResponse(200, file.bytes) else json(file.meta())
            }
        }
    }
}
