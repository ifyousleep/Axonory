package com.ifyou.axonory

import com.ifyou.axonory.drive.APP_DATA_SCOPE
import com.ifyou.axonory.drive.DRIVE_ABOUT_ENDPOINT
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveHttp
import com.ifyou.axonory.drive.DriveRequest
import com.ifyou.axonory.drive.DriveResponse
import com.ifyou.axonory.drive.DriveWait
import com.ifyou.axonory.drive.GOOGLE_TOKENINFO_ENDPOINT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Stage1DriveCoordinatorTest {
    private val zeroWait = DriveWait { _, _ -> }

    @Test fun executesAllFiveOperationsThroughOwnerPhases() {
        val owner = ManualStage1Owner()
        val coordinator = Stage1DriveCoordinator(owner)
        val drive = CoordinatorFakeDrive()
        val tokens = DriveAccessTokenSource { "alice" }

        assertEquals("ok", runOp(owner) { coordinator.roundTripWithTokens(drive, "c", "perm-1", tokens, "hello", zeroWait, it) })
        assertTrue(drive.filesFor("alice").isEmpty())

        assertEquals(
            "left:android:100",
            runOp(owner) { coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", tokens, "android", 100L, "n1", zeroWait, it) },
        )
        assertEquals(1, drive.filesFor("alice").size)
        assertEquals("synced:1", runOp(owner) { coordinator.syncPullWithTokens(drive, "c", "perm-1", tokens, zeroWait, it) })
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
        assertEquals("deleted:1", runOp(owner) { coordinator.deleteTestNotesWithTokens(drive, "c", "perm-1", tokens, zeroWait, it) })
        assertTrue(drive.filesFor("alice").isEmpty())
        assertEquals(listOf("enter", "detached", "commit"), owner.lastTrace)
    }

    @Test fun refusesWhenOwnerBusyOverlappingOrDraftFailsOrSignedOut() {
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

        owner.failEnter = true
        val draftResults = mutableListOf<String>()
        coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", tokens, "android", 10L, wait = zeroWait) { draftResults += it }
        owner.drain()
        assertEquals(listOf("draft_failed"), draftResults)
        assertFalse(coordinator.busy)
        owner.failEnter = false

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

    @Test fun retainsPendingPublicationAcrossLostReplyAndIsolatesAccounts() {
        val owner = ManualStage1Owner()
        val coordinator = Stage1DriveCoordinator(owner)
        val drive = CoordinatorFakeDrive()
        val alice = DriveAccessTokenSource { "alice" }
        val bob = DriveAccessTokenSource { "bob" }

        drive.losePostAndRead = true
        val first =
            runOp(owner) { coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 100L, "n_lost", zeroWait, it) }
        assertEquals("TRANSIENT", first)
        assertTrue(coordinator.hasPendingPublication("perm-1"))
        assertFalse(coordinator.hasPendingPublication("perm-2"))
        assertEquals(1, drive.uploads)

        drive.losePostAndRead = false
        val bobResult =
            runOp(owner) { coordinator.leaveTestNoteWithTokens(drive, "c", "perm-2", bob, "macos", 200L, "n_bob", zeroWait, it) }
        assertEquals("left:macos:200", bobResult)
        assertTrue(coordinator.hasPendingPublication("perm-1"))
        assertEquals(1, drive.filesFor("bob").size)
        assertEquals(2, drive.uploads)

        val retried = runOp(owner) {
            coordinator.leaveTestNoteWithTokens(drive, "c", "perm-1", alice, "android", 999L, "n_new", zeroWait, it)
        }
        assertEquals("left:android:100", retried)
        assertFalse(coordinator.hasPendingPublication("perm-1"))
        assertEquals(2, drive.uploads)
        assertEquals(1, drive.filesFor("alice").size)
    }

    @Test fun handlesThrownExceptionAndAuthFailureGracefully() {
        val owner = ManualStage1Owner()
        val coordinator = Stage1DriveCoordinator(owner)
        val exploding = DriveHttp { _, _, _ -> error("boom") }
        val result = runOp(owner) {
            coordinator.roundTripWithTokens(exploding, "c", "perm-1", DriveAccessTokenSource { "alice" }, "note", zeroWait, it)
        }
        assertEquals("failed", result)
        assertFalse(coordinator.busy)

        val rejected = DriveHttp { request, _, _ ->
            if (request.url == GOOGLE_TOKENINFO_ENDPOINT) {
                DriveResponse(401, "{}".encodeToByteArray())
            } else {
                DriveResponse(401, "{}".encodeToByteArray())
            }
        }
        val authResult = runOp(owner) {
            coordinator.deleteTestNotesWithTokens(rejected, "c", "perm-1", DriveAccessTokenSource { "alice" }, zeroWait, it)
        }
        assertEquals("authorization", authResult)
        assertFalse(coordinator.busy)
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

    private fun runOp(owner: ManualStage1Owner, start: ((String) -> Unit) -> Unit): String {
        owner.lastTrace.clear()
        val out = mutableListOf<String>()
        start { out += it }
        owner.drain()
        return out.single()
    }
}

private class ManualStage1Owner : Stage1OwnerPort {
    override var busy: Boolean = false
    var failEnter: Boolean = false
    val lastTrace = mutableListOf<String>()
    private val queue = ArrayDeque<() -> Unit>()

    override fun enter(work: () -> Unit, done: () -> Unit, failed: () -> Unit) {
        queue.addLast {
            lastTrace += "enter"
            if (failEnter) {
                failed()
            } else {
                work()
                done()
            }
        }
    }

    override fun detached(work: () -> Unit, done: () -> Unit) {
        queue.addLast {
            lastTrace += "detached"
            work()
            done()
        }
    }

    override fun commit(work: () -> Unit, done: () -> Unit) {
        queue.addLast {
            lastTrace += "commit"
            work()
            done()
        }
    }

    fun drain() {
        while (queue.isNotEmpty()) queue.removeFirst().invoke()
    }
}

private class CoordinatorFakeDrive : DriveHttp {
    class Stored(val id: String, val name: String, val bytes: ByteArray) {
        fun meta() = """{"id":"$id","name":"$name","size":"${bytes.size}","trashed":false}"""
    }

    private val spaces = mutableMapOf<String, MutableList<Stored>>()
    private var nextId = 0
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
            "files/generateIds" -> json("""{"ids":["f${++nextId}"]}""")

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
