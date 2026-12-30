package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.ResumableSyncTransport
import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncCancellation
import com.ifyou.axonory.sync.SyncCheckpoint
import com.ifyou.axonory.sync.SyncDependencyExtractor
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncKnownHistory
import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.SyncScanBudget
import com.ifyou.axonory.sync.SyncScanStep
import com.ifyou.axonory.sync.TransportException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DriveResumableScanTest {
    private val binding = SyncBinding("project", "alice", "v", "epoch")
    private val prefix = "ax1.${binding.vault}.${binding.incarnation}."
    private val waits = mutableListOf<Long>()

    private fun client(
        server: FakeDrive,
        staging: DriveScanStaging,
        scope: SyncBinding = binding,
        http: DriveHttp = server,
        auth: DriveAuthorization = DriveAuthorization { DriveGrant(scope.provider, scope.account, APP_DATA_SCOPE, scope.account) },
    ): ResumableSyncTransport = DriveTransport(scope, http, auth, staging) { waits += it }

    private fun failure(expected: SyncFailure, block: () -> Unit) {
        assertEquals(expected, assertFailsWith<TransportException>(block = block).failure)
    }

    private fun runToCompletion(
        server: FakeDrive,
        staging: FakeDurableStaging,
        after: SyncCheckpoint? = null,
        scope: SyncBinding = binding,
        known: SyncKnownHistory = SyncKnownHistory.empty(scope),
        budget: SyncScanBudget = SyncScanBudget(maxObjects = 32, maxBytes = 256 * 1024, maxPages = 4),
        dependencies: SyncDependencyExtractor = SyncDependencyExtractor.NONE,
        restartEveryStep: Boolean = false,
    ): Triple<SyncScanStep.Complete, FakeDurableStaging, Int> {
        var currentStaging = staging
        var portions = 0
        while (true) {
            currentStaging.stagedObjectReads = 0
            currentStaging.stagedObjectReadBytes = 0L
            val transport = client(server, currentStaging, scope = scope)
            when (val step = transport.scanStep(after, known, budget, dependencies)) {
                is SyncScanStep.Portion -> {
                    assertTrue(step.progress.objectsInStep <= budget.maxObjects)
                    assertTrue(step.progress.bytesInStep <= budget.maxBytes)
                    assertTrue(step.progress.pagesInStep <= budget.maxPages)
                    assertTrue(currentStaging.stagedObjectReads <= budget.maxObjects)
                    assertTrue(currentStaging.stagedObjectReadBytes <= budget.maxBytes.toLong())
                    assertTrue(transport.isPublicationFrozen)
                    portions++
                    if (restartEveryStep) currentStaging = currentStaging.restart()
                }

                is SyncScanStep.Complete -> {
                    assertTrue(step.progress.objectsInStep <= budget.maxObjects)
                    assertTrue(step.progress.bytesInStep <= budget.maxBytes)
                    assertTrue(step.progress.pagesInStep <= budget.maxPages)
                    assertTrue(currentStaging.stagedObjectReads <= budget.maxObjects)
                    assertTrue(currentStaging.stagedObjectReadBytes <= budget.maxBytes.toLong())
                    return Triple(step, currentStaging, portions)
                }
            }
        }
    }

    private fun drainAll(
        transport: ResumableSyncTransport,
        scanId: String,
        budget: SyncScanBudget = SyncScanBudget(maxObjects = 32, maxBytes = 256 * 1024, maxPages = 4),
    ): Map<String, SyncObject> {
        val result = mutableMapOf<String, SyncObject>()
        var cursor: String? = null
        while (true) {
            val batch = transport.readStagedBatch(scanId, cursor, budget)
            if (batch.isEmpty()) break
            assertTrue(batch.size <= budget.maxObjects)
            assertTrue(batch.sumOf { it.size.toLong() } <= budget.maxBytes.toLong())
            for (item in batch) {
                if (cursor != null) assertTrue(item.id > cursor)
                cursor = item.id
                result[item.id] = item
            }
        }
        return result
    }

    private fun payload(tag: String, size: Int = 64): ByteArray = ByteArray(size) { i ->
        ((tag.hashCode() + i * 31) and 0xff).toByte()
    }

    private fun seedTasksWithVersionsAndBlobs(server: FakeDrive): Map<String, ByteArray> {
        val expected = mutableMapOf<String, ByteArray>()
        var phys = 0
        for (task in 0 until 56) {
            for (version in 0 until 9) {
                val id = "task_${task}_v$version"
                val bytes = (if (version == 8) "TOMBSTONE:$task" else "LIVE:$task:$version").encodeToByteArray()
                expected[id] = bytes
                server.seedFile("p${++phys}", prefix + id, bytes)
            }
        }
        for (extra in 0 until 11) {
            val id = "extra_$extra"
            val bytes = "EXTRA:$extra".encodeToByteArray()
            expected[id] = bytes
            server.seedFile("p${++phys}", prefix + id, bytes)
        }
        for (blob in 0 until 20) {
            val id = "blob_$blob"
            val bytes = payload(id, 512)
            expected[id] = bytes
            server.seedFile("p${++phys}", prefix + id, bytes)
        }
        return expected
    }

    @Test fun scans515PlusObjectsPreservingVersionsTombstonesAndBlobs() {
        val server = FakeDrive().apply { pageSize = 40 }
        val expected = seedTasksWithVersionsAndBlobs(server)
        assertEquals(535, server.files().size)
        val deps = SyncDependencyExtractor.named("tasks_v1") { item ->
            if (item.id.startsWith("task_") && item.id.endsWith("_v8")) {
                val task = item.id.substringAfter("task_").substringBefore("_v")
                setOf("task_${task}_v7", "blob_${task.toInt() % 20}")
            } else {
                emptySet()
            }
        }
        val staging = FakeDurableStaging()
        // Legacy single-shot read still enforces its original 512-object cap.
        failure(SyncFailure.LIMIT) { client(server, FakeDurableStaging()).read(null, emptyList()) }
        val (done, afterScan, portions) = runToCompletion(server, staging, dependencies = deps, restartEveryStep = true)
        assertTrue(portions >= 16)
        val drained = drainAll(client(server, afterScan), done.scanId)
        assertEquals(expected.keys, drained.keys)
        expected.forEach { (id, bytes) -> assertContentEquals(bytes, drained.getValue(id).bytes()) }
        val reader = client(server, afterScan)
        reader.acknowledgeScan(done.scanId, done.checkpoint)
        assertFalse(reader.isPublicationFrozen)
        assertEquals(0, afterScan.activeBlockCount(binding))
    }

    @Test fun scansSeveralThousandPhysicalObjectsAndDetectsRenameIncrementally() {
        val server = FakeDrive().apply { pageSize = 100 }
        repeat(2500) { i -> server.seedFile("f$i", "${prefix}obj_$i", payload("obj_$i", 32)) }
        val budget = SyncScanBudget(maxObjects = 250, maxBytes = 256 * 1024, maxPages = 4)
        val (done, afterFull, _) = runToCompletion(server, FakeDurableStaging(), budget = budget)
        assertTrue(done.checkpoint.token.length < 256)
        client(server, afterFull).acknowledgeScan(done.scanId, done.checkpoint)
        val restarted = afterFull.restart()
        repeat(100) { i -> server.seedFile("n$i", "${prefix}new_$i", payload("new_$i", 32)) }
        val (inc, afterInc, _) = runToCompletion(server, restarted, after = done.checkpoint, budget = budget)
        assertEquals(100, drainAll(client(server, afterInc), inc.scanId, budget).size)
        client(server, afterInc).acknowledgeScan(inc.scanId, inc.checkpoint)
        val confirmedBeforeRename = afterInc.confirmedState(binding).checkpoint
        server.replaceFile("f0", "${prefix}renamed_0", payload("obj_0", 32))
        val afterRename = afterInc.restart()
        val renameHttp = DriveHttp { request, token, limit ->
            if (request.url.endsWith("/changes")) {
                val moved = FakeDrive.File("f0", "${prefix}renamed_0", payload("obj_0", 32))
                reply("""{"changes":[{"removed":false,"fileId":"f0","file":${moved.metadata()}}],"newStartPageToken":"must-not"}""")
            } else {
                server.execute(request, token, limit)
            }
        }
        val reader = client(server, afterRename, http = renameHttp)
        failure(SyncFailure.RESET) { reader.scanStep(inc.checkpoint, SyncKnownHistory.empty(binding), budget) }
        assertEquals(confirmedBeforeRename, afterRename.confirmedState(binding).checkpoint)
        assertTrue(reader.isPublicationFrozen)
    }

    @Test fun scansMoreThan32MiBTotalWhileStrictlyBoundingEachPortion() {
        val server = FakeDrive().apply { pageSize = 50 }
        val objectSize = 60 * 1024
        repeat(600) { i -> server.seedFile("m$i", "${prefix}blob_$i", payload("blob_$i", objectSize)) }
        val totalExpected = 600L * objectSize
        assertTrue(totalExpected > 32L * 1024 * 1024)
        val budget = SyncScanBudget(maxObjects = 32, maxBytes = 2 * 1024 * 1024, maxPages = 4)
        val staging = FakeDurableStaging()
        val (done, afterScan, portions) = runToCompletion(server, staging, budget = budget)
        assertTrue(portions >= 18)
        assertEquals(totalExpected, done.progress.totalBytes)
        val drained = drainAll(client(server, afterScan), done.scanId, budget)
        assertEquals(600, drained.size)
        assertContentEquals(payload("blob_599", objectSize), drained.getValue("blob_599").bytes())
        client(server, afterScan).acknowledgeScan(done.scanId, done.checkpoint)
        // A single object exceeding budget.maxBytes fails closed instead of exceeding the portion budget.
        val oversized = FakeDrive().apply { seedFile("big", "${prefix}big", ByteArray(4096)) }
        val smallStaging = FakeDurableStaging()
        failure(SyncFailure.LIMIT) {
            client(oversized, smallStaging).scanStep(null, SyncKnownHistory.empty(binding), SyncScanBudget(10, 1024, 2))
        }
        assertTrue(client(oversized, smallStaging).isPublicationFrozen)
    }

    @Test fun drainsManyPagesAndEmptyPagesWithContinuationAcrossRestarts() {
        val server = FakeDrive().apply { pageSize = 1 }
        repeat(150) { i -> server.seedFile("p$i", "${prefix}item_$i", byteArrayOf(i.toByte())) }
        var emptyFilesLeft = 12
        var emptyChangesLeft = 13
        val emptyHttp = DriveHttp { request, token, limit ->
            when {
                request.url.endsWith("/files") && request.query["pageToken"] == "empty-f-0" && emptyFilesLeft > 0 -> {
                    val idx = 12 - emptyFilesLeft--
                    val next = if (emptyFilesLeft > 0) "empty-f-${idx + 1}" else "f/+=1"
                    reply("""{"files":[],"nextPageToken":"$next"}""")
                }

                request.url.endsWith("/files") && request.query["pageToken"]?.startsWith("empty-f-") == true -> {
                    val idx = request.query.getValue("pageToken").removePrefix("empty-f-").toInt()
                    emptyFilesLeft = (12 - idx - 1).coerceAtLeast(0)
                    val next = if (emptyFilesLeft > 0) "empty-f-${idx + 1}" else "f/+=1"
                    reply("""{"files":[],"nextPageToken":"$next"}""")
                }

                request.url.endsWith("/files") && request.query["pageToken"] == null -> {
                    val first = server.files().first().metadata()
                    reply("""{"files":[$first],"nextPageToken":"empty-f-0"}""")
                }

                request.url.endsWith("/changes") && request.query["pageToken"]?.startsWith("empty-c-") == true -> {
                    val idx = request.query.getValue("pageToken").removePrefix("empty-c-").toInt()
                    emptyChangesLeft = (13 - idx - 1).coerceAtLeast(0)
                    if (emptyChangesLeft > 0) {
                        reply("""{"changes":[],"nextPageToken":"empty-c-${idx + 1}"}""")
                    } else {
                        reply("""{"changes":[],"newStartPageToken":"c/+=${server.files().size}"}""")
                    }
                }

                request.url.endsWith("/changes") && emptyChangesLeft > 0 -> {
                    reply("""{"changes":[],"nextPageToken":"empty-c-0"}""")
                }

                else -> server.execute(request, token, limit)
            }
        }
        var staging = FakeDurableStaging()
        val budget = SyncScanBudget(maxObjects = 20, maxBytes = 64 * 1024, maxPages = 4)
        var done: SyncScanStep.Complete? = null
        while (done == null) {
            val step = client(server, staging, http = emptyHttp).scanStep(null, SyncKnownHistory.empty(binding), budget)
            assertTrue(step.progress.pagesInStep <= budget.maxPages)
            if (step is SyncScanStep.Complete) {
                done = step
            } else {
                assertNull(staging.confirmedState(binding).checkpoint)
                staging = staging.restart()
            }
        }
        assertTrue(done.progress.totalPages >= 175)
        assertEquals(150, drainAll(client(server, staging, http = emptyHttp), done.scanId, budget).size)
        client(server, staging, http = emptyHttp).acknowledgeScan(done.scanId, done.checkpoint)
        assertNotNull(staging.confirmedState(binding).checkpoint)
    }

    @Test fun detectsMultiHopRepeatedPageTokenAcrossRestart() {
        val server = FakeDrive()
        val cycleHttp = DriveHttp { request, token, limit ->
            if (!request.url.endsWith("/files")) {
                server.execute(request, token, limit)
            } else {
                when (request.query["pageToken"]) {
                    null -> reply("""{"files":[],"nextPageToken":"p1"}""")
                    "p1" -> reply("""{"files":[],"nextPageToken":"p2"}""")
                    else -> reply("""{"files":[],"nextPageToken":"p1"}""")
                }
            }
        }
        val budget = SyncScanBudget(maxObjects = 4, maxBytes = 4096, maxPages = 1)
        var staging = FakeDurableStaging()
        assertTrue(
            client(server, staging, http = cycleHttp).scanStep(null, SyncKnownHistory.empty(binding), budget) is SyncScanStep.Portion,
        )
        staging = staging.restart()
        assertTrue(
            client(server, staging, http = cycleHttp).scanStep(null, SyncKnownHistory.empty(binding), budget) is SyncScanStep.Portion,
        )
        staging = staging.restart()
        failure(SyncFailure.INCOMPLETE) {
            client(server, staging, http = cycleHttp).scanStep(null, SyncKnownHistory.empty(binding), budget)
        }
        assertTrue(client(server, staging.restart(), http = cycleHttp).isPublicationFrozen)
    }

    @Test fun handlesDuplicateLogicalIdsAcrossDifferentPortionsAndRestarts() {
        val server = FakeDrive().apply { pageSize = 25 }
        val sharedBytes = payload("shared", 64)
        repeat(200) { i ->
            val (id, bytes) = when (i) {
                0, 199 -> "shared" to sharedBytes
                else -> "item_$i" to payload("item_$i", 32)
            }
            server.seedFile("d$i", prefix + id, bytes)
        }
        val budget = SyncScanBudget(maxObjects = 30, maxBytes = 64 * 1024, maxPages = 2)
        val (done, afterCoalesce, _) = runToCompletion(server, FakeDurableStaging(), budget = budget, restartEveryStep = true)
        assertEquals(199, drainAll(client(server, afterCoalesce), done.scanId, budget).size)
        client(server, afterCoalesce).acknowledgeScan(done.scanId, done.checkpoint)
        val baseCp = afterCoalesce.confirmedState(binding).checkpoint
        // Divergent bytes across separate portions fail with COLLISION and freeze publication.
        val badServer = FakeDrive().apply { pageSize = 25 }
        repeat(200) { i ->
            val (id, bytes) = when (i) {
                0 -> "dup" to byteArrayOf(1)
                199 -> "dup" to byteArrayOf(2)
                else -> "other_$i" to byteArrayOf(i.toByte())
            }
            badServer.seedFile("x$i", prefix + id, bytes)
        }
        val conflictStaging = afterCoalesce.restart()
        failure(SyncFailure.COLLISION) { runToCompletion(badServer, conflictStaging, budget = budget, restartEveryStep = true) }
        assertEquals(baseCp, conflictStaging.confirmedState(binding).checkpoint)
        assertTrue(client(badServer, conflictStaging.restart()).isPublicationFrozen)
        // Incremental duplicate against known history: same bytes coalesce, divergent bytes collide.
        val known = SyncKnownHistory.of(binding, listOf(SyncObject(binding, "shared", sharedBytes)))
        server.seedFile("dup_same", "${prefix}shared", sharedBytes)
        val (incOk, afterIncOk, _) = runToCompletion(
            server,
            afterCoalesce.restart(),
            after = done.checkpoint,
            known = known,
            budget = budget,
        )
        client(server, afterIncOk).acknowledgeScan(incOk.scanId, incOk.checkpoint)
        val preConflictCp = afterIncOk.confirmedState(binding).checkpoint
        server.seedFile("dup_diff", "${prefix}shared", byteArrayOf(9, 9))
        failure(SyncFailure.COLLISION) {
            runToCompletion(server, afterIncOk, after = incOk.checkpoint, known = known, budget = budget)
        }
        assertEquals(preConflictCp, afterIncOk.confirmedState(binding).checkpoint)
        assertTrue(client(server, afterIncOk.restart()).isPublicationFrozen)
    }

    @Test fun catchesChangesArrivingBetweenInventoryAndCatchUpAndRejectsMutations() {
        val server = FakeDrive().apply { pageSize = 10 }
        repeat(15) { i -> server.seedFile("s$i", "${prefix}seed_$i", payload("seed_$i", 32)) }
        server.afterStart = {
            server.seedFile("mid_visible", "${prefix}mid_visible", payload("mid_visible", 32))
        }
        val (done, afterOk, _) = runToCompletion(server, FakeDurableStaging())
        val objects = drainAll(client(server, afterOk), done.scanId)
        assertEquals(16, objects.size)
        assertTrue("mid_visible" in objects)
        client(server, afterOk).acknowledgeScan(done.scanId, done.checkpoint)
        // Hidden from files.list during inventory, still caught in catch-up.
        val hidden = FakeDrive().apply {
            pageSize = 10
            hideListing = true
            afterStart = { seedFile("during", "${prefix}during", payload("during", 32)) }
        }
        val (hiddenDone, hiddenStaging, _) = runToCompletion(hidden, FakeDurableStaging())
        assertEquals(setOf("during"), drainAll(client(hidden, hiddenStaging), hiddenDone.scanId).keys)
        // In-place overwrite between inventory and catch-up -> COLLISION.
        val overwrite = FakeDrive().apply {
            pageSize = 10
            seedFile("f1", "${prefix}one", byteArrayOf(1))
        }
        val ovStaging = FakeDurableStaging()
        var ovDone = false
        val ovHttp = DriveHttp { request, token, limit ->
            if (request.url.endsWith("/changes") && !ovDone) {
                ovDone = true
                overwrite.replaceFile("f1", "${prefix}one", byteArrayOf(2))
                val changed = FakeDrive.File("f1", "${prefix}one", byteArrayOf(2))
                reply("""{"changes":[{"removed":false,"fileId":"f1","file":${changed.metadata()}}],"newStartPageToken":"c/+=2"}""")
            } else {
                overwrite.execute(request, token, limit)
            }
        }
        failure(SyncFailure.COLLISION) {
            client(overwrite, ovStaging, http = ovHttp).scanStep(null, SyncKnownHistory.empty(binding), SyncScanBudget(10, 4096, 4))
        }
        assertTrue(client(overwrite, ovStaging).isPublicationFrozen)
        for (mutation in listOf("rename", "trash", "remove")) {
            assertCatchUpMutationResets(mutation)
        }
    }

    private fun assertCatchUpMutationResets(mutation: String) {
        val mutServer = FakeDrive().apply { seedFile("f1", "${prefix}one", byteArrayOf(1)) }
        val mutStaging = FakeDurableStaging()
        val mutHttp = DriveHttp { request, token, limit ->
            if (request.url.endsWith("/changes")) {
                val targetName = if (mutation == "rename") "${prefix}two" else "${prefix}one"
                val file = FakeDrive.File("f1", targetName, byteArrayOf(1), trashed = mutation == "trash")
                val entry = if (mutation == "remove") {
                    """{"removed":true}"""
                } else {
                    """{"removed":false,"fileId":"f1","file":${file.metadata()}}"""
                }
                reply("""{"changes":[$entry],"newStartPageToken":"c/+=2"}""")
            } else {
                mutServer.execute(request, token, limit)
            }
        }
        failure(SyncFailure.RESET) {
            client(mutServer, mutStaging, http = mutHttp).scanStep(null, SyncKnownHistory.empty(binding), SyncScanBudget(10, 4096, 4))
        }
        assertNull(mutStaging.confirmedState(binding).checkpoint)
        assertTrue(client(mutServer, mutStaging).isPublicationFrozen)
    }

    @Test fun resumesSafelyAcrossRestartsCancellationTransientFailuresAndCrashBoundaries() {
        val server = FakeDrive().apply { pageSize = 3 }
        repeat(12) { i -> server.seedFile("r$i", "${prefix}rec_$i", payload("rec_$i", 32)) }
        var staging = FakeDurableStaging()
        // 1. Cancel after the first object, keep active scan in staging.
        var checks = 0
        val cancelAtFirst = SyncCancellation { ++checks >= 8 }
        failure(SyncFailure.CANCELLED) {
            client(
                server,
                staging,
            ).scanStep(null, SyncKnownHistory.empty(binding), SyncScanBudget(4, 4096, 2), cancellation = cancelAtFirst)
        }
        assertNotNull(staging.loadScan(binding))
        // 2. Restart and survive transient timeout (null), 429, and 503 keeping continuation.
        staging = staging.restart()
        for (transient in listOf(null, DriveResponse(429, byteArrayOf(), 100), reply("{}", 503))) {
            val flaky = DriveHttp { request, token, limit ->
                if ("alt" in request.query) transient else server.execute(request, token, limit)
            }
            failure(SyncFailure.TRANSIENT) {
                client(server, staging, http = flaky).scanStep(null, SyncKnownHistory.empty(binding), SyncScanBudget(4, 4096, 2))
            }
            assertNotNull(staging.loadScan(binding))
        }
        // 3. Simulate crash right after putStagedObject before saveScan, then restart and replay idempotently.
        staging = staging.restart()
        staging.crashAfterPutObject = 1
        assertFailsWith<IllegalStateException> {
            client(server, staging).scanStep(null, SyncKnownHistory.empty(binding), SyncScanBudget(4, 4096, 2))
        }
        staging = staging.restart()
        // 4. Finish scanning with restarts at every boundary including READY_TO_COMMIT before acknowledgeScan.
        val (done, readyStaging, _) = runToCompletion(server, staging, budget = SyncScanBudget(3, 4096, 1), restartEveryStep = true)
        val replayed = client(server, readyStaging.restart()).scanStep(null, SyncKnownHistory.empty(binding))
        assertTrue(replayed is SyncScanStep.Complete)
        assertEquals(done.scanId, replayed.scanId)
        assertEquals(done.checkpoint, replayed.checkpoint)
        assertEquals(0, replayed.progress.pagesInStep)
        assertEquals(done.progress.totalObjects, replayed.progress.totalObjects)
        assertEquals(done.progress.totalBytes, replayed.progress.totalBytes)
        assertEquals(done.progress.totalPages, replayed.progress.totalPages)
        // 5. Simulate crash during commitScan: confirmed checkpoint stays null, retry succeeds cleanly.
        val crashCommit = readyStaging.restart().apply { crashOnCommitScan = true }
        assertFailsWith<IllegalStateException> { client(server, crashCommit).acknowledgeScan(done.scanId, done.checkpoint) }
        assertNull(crashCommit.confirmedState(binding).checkpoint)
        val committed = crashCommit.restart()
        assertEquals(12, drainAll(client(server, committed), done.scanId).size)
        client(server, committed).acknowledgeScan(done.scanId, done.checkpoint)
        assertEquals(done.checkpoint, committed.confirmedState(binding).checkpoint)
        // 6. Corrupt active scan block fails closed with RESET, freezes publication, preserves confirmed checkpoint.
        val prevCp = committed.confirmedState(binding).checkpoint
        committed.corruptActiveScan(binding)
        failure(SyncFailure.RESET) { client(server, committed).scanStep(prevCp, SyncKnownHistory.empty(binding)) }
        assertEquals(prevCp, committed.confirmedState(binding).checkpoint)
        assertTrue(client(server, committed).isPublicationFrozen)
    }

    @Test fun freezesPublicationOnAccessLossHistoryResetAndMissingDependenciesUntilFullRecovery() {
        val server = FakeDrive().apply {
            pageSize = 5
            seedFile("f1", "${prefix}one", byteArrayOf(1))
            seedFile("f2", "${prefix}two", byteArrayOf(2))
        }
        val (base, staging, _) = runToCompletion(server, FakeDurableStaging())
        client(server, staging).acknowledgeScan(base.scanId, base.checkpoint)
        val known = SyncKnownHistory.of(
            binding,
            listOf(SyncObject(binding, "one", byteArrayOf(1)), SyncObject(binding, "two", byteArrayOf(2))),
        )
        val cases = listOf(
            "403" to SyncFailure.ACCESS,
            "401" to SyncFailure.AUTHORIZATION,
            "410" to SyncFailure.RESET,
            "404" to SyncFailure.RESET,
            "incomplete" to SyncFailure.INCOMPLETE,
            "loop" to SyncFailure.INCOMPLETE,
            "switch" to SyncFailure.RESET,
        )
        for ((kind, expected) in cases) {
            assertFreezeAndFullRecovery(server, staging.restart(), base.checkpoint, known, kind, expected)
        }
        // Missing known logical ID and missing dependency fail closed with INCOMPLETE.
        val missingKnown = SyncKnownHistory.of(binding, listOf(SyncObject(binding, "absent", byteArrayOf(9))))
        val mkStaging = staging.restart()
        failure(SyncFailure.INCOMPLETE) { runToCompletion(server, mkStaging, known = missingKnown) }
        assertTrue(client(server, mkStaging).isPublicationFrozen)
        val depStaging = staging.restart()
        val missingDep = SyncDependencyExtractor { if (it.id == "one") setOf("missing_parent") else emptySet() }
        failure(SyncFailure.INCOMPLETE) { runToCompletion(server, depStaging, dependencies = missingDep) }
        assertTrue(client(server, depStaging).isPublicationFrozen)
    }

    private fun assertFreezeAndFullRecovery(
        server: FakeDrive,
        s: FakeDurableStaging,
        baseCheckpoint: SyncCheckpoint,
        known: SyncKnownHistory,
        kind: String,
        expected: SyncFailure,
    ) {
        val account = if (kind == "switch") "bob" else "alice"
        val auth = DriveAuthorization { DriveGrant("project", account, APP_DATA_SCOPE, account) }
        val http = failureHttpFor(server, kind)
        val targetAfter = if (kind == "410") baseCheckpoint else null
        failure(expected) { client(server, s, http = http, auth = auth).scanStep(targetAfter, known) }
        val restarted = client(server, s.restart())
        assertTrue(restarted.isPublicationFrozen)
        assertEquals(baseCheckpoint, s.confirmedState(binding).checkpoint)
        failure(expected) { restarted.prepare(SyncObject(binding, "x", byteArrayOf(3))) }
        failure(SyncFailure.RESET) { restarted.scanStep(baseCheckpoint, known) }
        // Full recovery unfreezes publication once history is verified complete.
        val (recovered, afterRec, _) = runToCompletion(server, s.restart(), known = known)
        client(server, afterRec).acknowledgeScan(recovered.scanId, recovered.checkpoint)
        assertFalse(client(server, afterRec).isPublicationFrozen)
    }

    private fun failureHttpFor(server: FakeDrive, kind: String): DriveHttp = DriveHttp { request, token, limit ->
        when (kind) {
            "403" -> reply("""{"error":{"errors":[{"reason":"insufficientPermissions"}]}}""", 403)

            "401" -> reply("{}", 401)

            "410" -> reply("{}", 410)

            "404" -> if ("alt" in request.query) reply("{}", 404) else server.execute(request, token, limit)

            "incomplete" -> if (request.url.endsWith("/files")) {
                reply("""{"files":[],"incompleteSearch":true}""")
            } else {
                server.execute(request, token, limit)
            }

            "loop" -> if (request.url.endsWith("/files")) {
                reply("""{"files":[],"nextPageToken":"same"}""")
            } else {
                server.execute(request, token, limit)
            }

            else -> server.execute(request, token, limit)
        }
    }

    @Test fun isolatesAccountsProvidersVaultsAndIncarnationsInSharedStaging() {
        val server = FakeDrive().apply { pageSize = 2 }
        val shared = FakeDurableStaging()
        val others = listOf(
            binding.copy(provider = "other_project"),
            binding.copy(account = "bob"),
            binding.copy(vault = "other_vault"),
            binding.copy(incarnation = "fork"),
        )
        server.seedFile("a1", "${prefix}one", byteArrayOf(1), account = "alice")
        val (aliceDone, _, _) = runToCompletion(server, shared, budget = SyncScanBudget(1, 1024, 1))
        for (other in others) {
            val otherPrefix = "ax1.${other.vault}.${other.incarnation}."
            val otherServer = FakeDrive().apply { seedFile("o1", "${otherPrefix}one", byteArrayOf(9), account = other.account) }
            val otherClient = client(otherServer, shared, scope = other)
            failure(SyncFailure.RESET) { otherClient.scanStep(aliceDone.checkpoint, SyncKnownHistory.empty(other)) }
            failure(SyncFailure.RESET) { otherClient.scanStep(null, SyncKnownHistory.empty(binding)) }
            failure(SyncFailure.RESET) { otherClient.acknowledgeScan(aliceDone.scanId, aliceDone.checkpoint) }
            failure(SyncFailure.INCOMPLETE) { otherClient.readStagedBatch(aliceDone.scanId) }
            assertFalse(otherClient.isPublicationFrozen)
            val (done, _, _) = runToCompletion(otherServer, shared, scope = other)
            otherClient.acknowledgeScan(done.scanId, done.checkpoint)
            assertFalse(otherClient.isPublicationFrozen)
        }
        // Alice's pending scan stayed completely intact and isolated.
        assertTrue(client(server, shared).isPublicationFrozen)
        client(server, shared).acknowledgeScan(aliceDone.scanId, aliceDone.checkpoint)
        assertFalse(client(server, shared).isPublicationFrozen)
    }

    @Test fun neverAcceptsPartialResultsAndReplaysWithoutLossOrDoubleApplication() {
        val server = FakeDrive().apply { pageSize = 2 }
        // Child appears in portion 1 referencing parent in portion 3 and blob in portion 4.
        server.seedFile("p1", "${prefix}child", byteArrayOf(3))
        server.seedFile("p2", "${prefix}n1", byteArrayOf(11))
        server.seedFile("p3", "${prefix}n2", byteArrayOf(12))
        server.seedFile("p4", "${prefix}parent", byteArrayOf(2))
        server.seedFile("p5", "${prefix}n3", byteArrayOf(13))
        server.seedFile("p6", "${prefix}blob_1", byteArrayOf(99))
        val deps = SyncDependencyExtractor.named("chain_v1") {
            when (it.id) {
                "child" -> setOf("parent", "blob_1")
                "parent" -> setOf("blob_1")
                else -> emptySet()
            }
        }
        var staging = FakeDurableStaging()
        val budget = SyncScanBudget(maxObjects = 2, maxBytes = 1024, maxPages = 1)
        val first = client(server, staging).scanStep(null, SyncKnownHistory.empty(binding), budget, deps)
        assertTrue(first is SyncScanStep.Portion)
        assertEquals(2, first.progress.pendingDependencies)
        // Partial staged reads and early acknowledgement must fail closed.
        failure(SyncFailure.INCOMPLETE) { client(server, staging).readStagedBatch(first.scanId) }
        failure(SyncFailure.INCOMPLETE) { client(server, staging).acknowledgeScan(first.scanId, SyncCheckpoint(binding, "early")) }
        assertNull(staging.confirmedState(binding).checkpoint)
        val (done, readyStaging, _) = runToCompletion(
            server,
            staging.restart(),
            budget = budget,
            dependencies = deps,
            restartEveryStep = true,
        )
        assertEquals(0, done.progress.pendingDependencies)
        // Apply first batch, simulate crash before acknowledgeScan, then restart and replay idempotently.
        val applied = mutableMapOf<String, ByteArray>()
        var applyOps = 0
        fun applyBatch(items: List<SyncObject>) {
            for (item in items) {
                if (item.id !in applied) {
                    applied[item.id] = item.bytes()
                    applyOps++
                }
            }
        }
        val firstBatch = client(server, readyStaging).readStagedBatch(done.scanId, null, budget)
        applyBatch(firstBatch)
        assertEquals(2, applyOps)
        assertNull(readyStaging.confirmedState(binding).checkpoint)
        staging = readyStaging.restart()
        val replayed = drainAll(client(server, staging), done.scanId, budget)
        applyBatch(replayed.values.toList())
        client(server, staging).acknowledgeScan(done.scanId, done.checkpoint)
        assertEquals(6, applied.size)
        assertEquals(6, applyOps)
        assertEquals(done.checkpoint, staging.confirmedState(binding).checkpoint)
        assertEquals(0, staging.activeBlockCount(binding))
    }
}
