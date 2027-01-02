package com.ifyou.axonory.contract

import com.ifyou.axonory.Stage1DriveCoordinator
import com.ifyou.axonory.Stage1OwnerPort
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
 * platform's existing single [Writer] without touching real vault files or blocking typing during I/O.
 */
object Stage1OwnerContract {
    private val zeroWait = DriveWait { _, _ -> }

    @Throws(IllegalStateException::class)
    fun verify(open: () -> Stage1OwnerBench) {
        for ((name, scenario) in scenarios) {
            ContractRun(open(), name).scenario()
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
            bench.network()
            settle()
            same("left:android:100", result, "Stage 1 result")
            same("альфа", file(), "real vault file must stay untouched")
            same("правка 2", draft(), "typing during detached I/O must be kept")
            same(1, drive.uploads, "upload count")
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
            same(1, drive.uploads, "only first upload runs")
        },
        "lost reply retries same prepared publication through writer without duplicate" to {
            val drive = ContractFakeDrive().apply { loseNextPostAndRead = true }
            val coordinator = Stage1DriveCoordinator(bench.owner)
            var first: String? = null
            coordinator.leaveTestNoteWithTokens(
                drive,
                "client",
                "perm-1",
                DriveAccessTokenSource { "alice" },
                "android",
                100L,
                "n_lost",
                zeroWait,
            ) { first = it }
            settle()
            same("TRANSIENT", first, "lost reply result")
            check(coordinator.hasPendingPublication("perm-1")) { "pending publication must be retained" }
            same(1, drive.filesFor("alice").size, "committed file count")

            var retry: String? = null
            coordinator.leaveTestNoteWithTokens(
                drive,
                "client",
                "perm-1",
                DriveAccessTokenSource { "alice" },
                "android",
                999L,
                "n_other",
                zeroWait,
            ) { retry = it }
            settle()
            same("left:android:100", retry, "retry must resume original publication")
            check(!coordinator.hasPendingPublication("perm-1")) { "pending publication must clear after verify" }
            same(1, drive.uploads, "retry must not upload a second copy")
            same(1, drive.filesFor("alice").size, "single file on server")
            same("ax1p.stage1test.plain.n_lost", drive.filesFor("alice").single().name, "exact object identity")
        },
        "auth expiry resumes for same account and isolates other account through writer" to {
            val drive = ContractFakeDrive()
            val coordinator = Stage1DriveCoordinator(bench.owner)
            var aliceToken = "alice"
            drive.onPostBeforeCommit = { drive.expiredTokens += "alice" }
            var expired: String? = null
            coordinator.leaveTestNoteWithTokens(
                drive,
                "client",
                "perm-1",
                DriveAccessTokenSource { aliceToken },
                "android",
                100L,
                "n_auth",
                zeroWait,
            ) { expired = it }
            settle()
            same("authorization", expired, "expired grant result")
            check(coordinator.hasPendingPublication("perm-1")) { "alice pending publication retained" }
            same(0, drive.filesFor("alice").size, "alice upload did not commit")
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
            same(listOf("ax1p.stage1test.plain.n_bob"), drive.filesFor("bob").map { it.name }, "bob only writes bob note")
            check(coordinator.hasPendingPublication("perm-1")) { "alice pending publication stays intact" }

            aliceToken = "alice-fresh"
            var resumed: String? = null
            coordinator.leaveTestNoteWithTokens(
                drive,
                "client",
                "perm-1",
                DriveAccessTokenSource { aliceToken },
                "android",
                999L,
                "n_unused",
                zeroWait,
            ) { resumed = it }
            settle()
            same("left:android:100", resumed, "alice resumes exact original publication")
            check(!coordinator.hasPendingPublication("perm-1")) { "pending publication cleared" }
            same(allocs + 1, drive.generateIdCalls, "only bob allocated a new ID")
            same(listOf("ax1p.stage1test.plain.n_auth"), drive.filesFor("alice").map { it.name }, "alice object name")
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
            same("deleted:1", deleted, "delete only ax1p objects")
            same(listOf("enc_1"), drive.filesFor("alice").map { it.id }, "ax1 object must remain")
            check(drive.filesFor("alice").single().bytes.contentEquals(secret)) { "ax1 bytes must stay intact" }
            check(drive.createdNames.isNotEmpty() && drive.createdNames.all { it.startsWith("ax1p.") }) {
                "all uploads must use ax1p."
            }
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

    private class ContractRun(val bench: Stage1OwnerBench, private val name: String) {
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

        fun settle() = repeat(8) {
            bench.work()
            bench.show()
            bench.network()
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
                val matched = if (exact.isEmpty()) files else files.filter { it.name == exact }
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
