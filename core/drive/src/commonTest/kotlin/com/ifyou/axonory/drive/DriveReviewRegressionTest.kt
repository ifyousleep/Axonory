package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.Publication
import com.ifyou.axonory.sync.ResumableSyncTransport
import com.ifyou.axonory.sync.SyncBinding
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
import kotlin.test.assertTrue

class DriveReviewRegressionTest {
    private val binding = SyncBinding("project", "alice", "v", "epoch")
    private val prefix = "ax1.${binding.vault}.${binding.incarnation}."
    private val waits = mutableListOf<Long>()

    private fun client(server: FakeDrive, staging: DriveScanStaging, http: DriveHttp = server): ResumableSyncTransport = DriveTransport(
        binding = binding,
        http = http,
        authorization = DriveAuthorization { DriveGrant(binding.provider, binding.account, APP_DATA_SCOPE, binding.account) },
        staging = staging,
        wait = { millis, _ -> waits += millis },
    )

    private fun failure(expected: SyncFailure, block: () -> Unit) {
        assertEquals(expected, assertFailsWith<TransportException>(block = block).failure)
    }

    private fun runToCompletion(
        server: FakeDrive,
        staging: FakeDurableStaging,
        after: SyncCheckpoint? = null,
        known: SyncKnownHistory = SyncKnownHistory.empty(binding),
        budget: SyncScanBudget = SyncScanBudget(maxObjects = 8, maxBytes = 64 * 1024, maxPages = 4),
        dependencies: SyncDependencyExtractor = SyncDependencyExtractor.NONE,
    ): Pair<SyncScanStep.Complete, FakeDurableStaging> {
        var current = staging
        while (true) {
            val step = client(server, current).scanStep(after, known, budget, dependencies)
            if (step is SyncScanStep.Complete) return step to current
            current = current.restart()
        }
    }

    private fun seed(server: FakeDrive, id: String, content: String, physicalId: String = "p_$id") {
        server.seedFile(physicalId, prefix + id, content.encodeToByteArray())
    }

    @Test fun confirmedPhysicalCatalogSurvivesRestart() {
        val server = FakeDrive().apply { pageSize = 10 }
        seed(server, "old", "payload", physicalId = "physical")
        val known = SyncKnownHistory.of(binding, listOf(SyncObject(binding, "old", "payload".encodeToByteArray())))
        val (done, staging) = runToCompletion(server, FakeDurableStaging())
        client(server, staging).applyAndConfirm(done)
        val afterAck = staging.restart()
        assertEquals(done.checkpoint, afterAck.confirmedState(binding).checkpoint)
        assertFalse(client(server, afterAck).isPublicationFrozen)
        // Confirming catalog integrity: renaming "physical" -> "new" is still caught on the next resumable scan.
        val renameHttp = DriveHttp { request, token, limit ->
            if (request.url.endsWith("/changes")) {
                val moved = FakeDrive.File("physical", "${prefix}new", "payload".encodeToByteArray())
                reply("""{"changes":[{"removed":false,"fileId":"physical","file":${moved.metadata()}}],"newStartPageToken":"c/+=2"}""")
            } else {
                server.execute(request, token, limit)
            }
        }
        failure(SyncFailure.RESET) {
            client(server, afterAck, http = renameHttp).scanStep(done.checkpoint, known)
        }
        assertEquals(done.checkpoint, afterAck.confirmedState(binding).checkpoint)
        assertTrue(client(server, afterAck.restart()).isPublicationFrozen)
    }

    @Test fun rejectsChangedKnownHistoryAfterRestartInsteadOfReturningComplete() {
        val server = FakeDrive().apply { pageSize = 1 }
        seed(server, "one", "A")
        seed(server, "two", "T")
        val budget = SyncScanBudget(maxObjects = 1, maxBytes = 1024, maxPages = 1)
        val staging = FakeDurableStaging()
        val first = client(server, staging).scanStep(null, SyncKnownHistory.empty(binding), budget)
        assertTrue(first is SyncScanStep.Portion)
        val changedKnown = SyncKnownHistory.of(binding, listOf(SyncObject(binding, "one", "B".encodeToByteArray())))
        val restarted = staging.restart()
        failure(SyncFailure.COLLISION) { client(server, restarted).scanStep(null, changedKnown, budget) }
        assertTrue(client(server, restarted.restart()).isPublicationFrozen)
        // Incremental scan also pins known context: colliding staged entry -> COLLISION; non-colliding change -> RESET.
        val (base, baseStaging) = runToCompletion(server, FakeDurableStaging())
        client(server, baseStaging).applyAndConfirm(base)
        seed(server, "inc_one", "A")
        val incKnownA = SyncKnownHistory.of(binding, listOf(SyncObject(binding, "inc_one", "A".encodeToByteArray())))
        val incKnownB = SyncKnownHistory.of(binding, listOf(SyncObject(binding, "inc_one", "B".encodeToByteArray())))
        val incStaging = baseStaging.restart()
        assertTrue(client(server, incStaging).scanStep(base.checkpoint, incKnownA, budget) is SyncScanStep.Portion)
        failure(SyncFailure.COLLISION) { client(server, incStaging.restart()).scanStep(base.checkpoint, incKnownB, budget) }
        val otherStaging = baseStaging.restart()
        val extraKnown = SyncKnownHistory.of(binding, listOf(SyncObject(binding, "other", "Z".encodeToByteArray())))
        assertTrue(client(server, otherStaging).scanStep(base.checkpoint, incKnownA, budget) is SyncScanStep.Portion)
        val afterRestart = otherStaging.restart()
        failure(SyncFailure.RESET) { client(server, afterRestart).scanStep(base.checkpoint, extraKnown, budget) }
        assertEquals(base.checkpoint, afterRestart.confirmedState(binding).checkpoint)
        assertTrue(client(server, afterRestart.restart()).isPublicationFrozen)
    }

    @Test fun rejectsStricterDependencyRulesAfterRestartForAlreadyStagedObject() {
        val server = FakeDrive().apply { pageSize = 1 }
        seed(server, "one", "A")
        seed(server, "two", "T")
        val budget = SyncScanBudget(maxObjects = 1, maxBytes = 1024, maxPages = 1)
        val strictDeps = SyncDependencyExtractor { if (it.id == "one") setOf("missing_parent") else emptySet() }
        // Full scan: portion 1 stages "one" with empty deps; after restart stricter deps must fail INCOMPLETE.
        val fullStaging = FakeDurableStaging()
        assertTrue(client(server, fullStaging).scanStep(null, SyncKnownHistory.empty(binding), budget) is SyncScanStep.Portion)
        val resumedFull = fullStaging.restart()
        failure(SyncFailure.INCOMPLETE) { runToCompletion(server, resumedFull, budget = budget, dependencies = strictDeps) }
        assertTrue(client(server, resumedFull.restart()).isPublicationFrozen)
        // Incremental scan with stricter deps after restart -> INCOMPLETE.
        val (base, baseStaging) = runToCompletion(server, FakeDurableStaging())
        client(server, baseStaging).applyAndConfirm(base)
        seed(server, "one_inc", "X")
        val strictInc = SyncDependencyExtractor { if (it.id == "one_inc") setOf("missing_parent") else emptySet() }
        val incStaging = baseStaging.restart()
        assertTrue(client(server, incStaging).scanStep(base.checkpoint, SyncKnownHistory.empty(binding), budget) is SyncScanStep.Portion)
        val resumedInc = incStaging.restart()
        failure(SyncFailure.INCOMPLETE) {
            runToCompletion(server, resumedInc, after = base.checkpoint, budget = budget, dependencies = strictInc)
        }
        assertEquals(base.checkpoint, resumedInc.confirmedState(binding).checkpoint)
        assertTrue(client(server, resumedInc.restart()).isPublicationFrozen)
        // READY_TO_COMMIT replay after restart with stricter deps must re-verify and fail INCOMPLETE.
        val (ready, readyStaging) = runToCompletion(server, FakeDurableStaging(), budget = budget)
        val replayed = readyStaging.restart()
        failure(SyncFailure.INCOMPLETE) {
            client(server, replayed).scanStep(null, SyncKnownHistory.empty(binding), budget, strictDeps)
        }
        assertTrue(client(server, replayed.restart()).isPublicationFrozen)
        assertNotNull(ready.scanId)
    }

    @Test fun publishCollisionDurablyFreezesPublicationAcrossRestartUntilVerifiedFullScan() {
        val server = FakeDrive().apply { pageSize = 10 }
        seed(server, "one", "A")
        val (base, staging) = runToCompletion(server, FakeDurableStaging())
        client(server, staging).applyAndConfirm(base)
        val pubClient = client(server, staging)
        val divergent = pubClient.prepare(SyncObject(binding, "one", "B".encodeToByteArray()))
        failure(SyncFailure.COLLISION) { pubClient.publish(divergent) }
        assertTrue(pubClient.isPublicationFrozen)
        // Freeze survives restart and blocks publishing an unrelated logical ID without touching uploads.
        val uploadsBefore = server.uploads
        val restarted = staging.restart()
        val afterRestart = client(server, restarted)
        assertTrue(afterRestart.isPublicationFrozen)
        failure(SyncFailure.COLLISION) { afterRestart.prepare(SyncObject(binding, "two", "C".encodeToByteArray())) }
        failure(SyncFailure.COLLISION) { afterRestart.publish(pubClient.prepareOrNull("two", "C")) }
        assertEquals(uploadsBefore, server.uploads)
        assertEquals(base.checkpoint, restarted.confirmedState(binding).checkpoint)
        // Only a verified full scan + acknowledge unfreezes publication.
        val (recovered, afterFull) = runToCompletion(server, restarted)
        client(server, afterFull).applyAndConfirm(recovered)
        val unfrozen = client(server, afterFull.restart())
        assertFalse(unfrozen.isPublicationFrozen)
        unfrozen.publish(unfrozen.prepare(SyncObject(binding, "two", "C".encodeToByteArray())))
        assertEquals(uploadsBefore + 1, server.uploads)
    }

    private fun ResumableSyncTransport.prepareOrNull(id: String, text: String) =
        Publication(SyncObject(binding, id, text.encodeToByteArray()), "alloc_two")

    @Test fun readStagedBatchFailsClosedWhenStagedBodyCorruptedWithSameLength() {
        val server = FakeDrive().apply { pageSize = 10 }
        seed(server, "seed", "SEED_DATA")
        val (base, baseStaging) = runToCompletion(server, FakeDurableStaging())
        client(server, baseStaging).applyAndConfirm(base)
        seed(server, "target", "ABCDEFGH")
        val (done, readyStaging) = runToCompletion(server, baseStaging.restart())
        // Overwrite staged_body with exact same byte length (8 bytes), leaving staged_digest untouched.
        readyStaging.corruptStagedBody(binding, done.scanId, "target", "ABCDEFGX".encodeToByteArray())
        val restarted = readyStaging.restart()
        val reader = client(server, restarted)
        failure(SyncFailure.INVALID_DATA) { reader.readStagedBatch(done.scanId) }
        assertEquals(base.checkpoint, restarted.confirmedState(binding).checkpoint)
        assertEquals(prefix + "seed", restarted.confirmedPhysicalName(binding, "p_seed"))
        assertTrue(client(server, restarted.restart()).isPublicationFrozen)
        failure(SyncFailure.INCOMPLETE) { reader.acknowledgeScan(done.scanId, done.checkpoint, SyncKnownHistory.empty(binding)) }
        // Sanity check: uncorrupted object bytes on server were never altered.
        assertContentEquals("ABCDEFGH".encodeToByteArray(), server.files().first { it.id == "p_target" }.bytes)
    }

    private fun advanceUntilMidVerifying(
        server: FakeDrive,
        staging: FakeDurableStaging,
        budget: SyncScanBudget,
        deps: SyncDependencyExtractor,
    ): FakeDurableStaging {
        var current = staging
        repeat(20) {
            val step = client(server, current).scanStep(null, SyncKnownHistory.empty(binding), budget, deps)
            assertTrue(step is SyncScanStep.Portion)
            val active = current.loadScan(binding)
            if (active?.phase == DriveScanPhase.VERIFYING && active.verifyAfterLogicalId == "one") return current
            current = current.restart()
        }
        error("did not reach mid-VERIFYING after one")
    }

    @Test fun rejectsStricterDependencyRulesMidVerifyingAfterRestartWithoutLooping() {
        val server = FakeDrive().apply { pageSize = 1 }
        seed(server, "seed", "S")
        val (base, baseStaging) = runToCompletion(server, FakeDurableStaging())
        client(server, baseStaging).applyAndConfirm(base)
        seed(server, "one", "A")
        seed(server, "two", "T")
        val budget = SyncScanBudget(maxObjects = 1, maxBytes = 1024, maxPages = 1)
        val emptyDeps = SyncDependencyExtractor { emptySet() }
        val strictDeps = SyncDependencyExtractor { if (it.id == "one") setOf("missing_parent") else emptySet() }
        // Anonymous extractor -> restart mid-VERIFYING -> stricter extractor must re-verify "one" and fail INCOMPLETE.
        val midAnon = advanceUntilMidVerifying(server, baseStaging.restart(), budget, emptyDeps).restart()
        failure(SyncFailure.INCOMPLETE) { client(server, midAnon).scanStep(null, SyncKnownHistory.empty(binding), budget, strictDeps) }
        assertEquals(base.checkpoint, midAnon.confirmedState(binding).checkpoint)
        assertTrue(client(server, midAnon.restart()).isPublicationFrozen)
        // Named NONE extractor -> restart mid-VERIFYING -> stricter extractor must also fail INCOMPLETE.
        val midNone = advanceUntilMidVerifying(server, baseStaging.restart(), budget, SyncDependencyExtractor.NONE).restart()
        failure(SyncFailure.INCOMPLETE) { client(server, midNone).scanStep(null, SyncKnownHistory.empty(binding), budget, strictDeps) }
        assertEquals(base.checkpoint, midNone.confirmedState(binding).checkpoint)
        assertTrue(client(server, midNone.restart()).isPublicationFrozen)
        // Repeated restarts mid-VERIFYING with unpinned anonymous extractor terminate cleanly with RESET instead of looping.
        val looping = advanceUntilMidVerifying(server, baseStaging.restart(), budget, emptyDeps).restart()
        assertTrue(
            client(server, looping).scanStep(null, SyncKnownHistory.empty(binding), budget, emptyDeps) is SyncScanStep.Portion,
        )
        val secondRestart = looping.restart()
        failure(SyncFailure.RESET) { client(server, secondRestart).scanStep(null, SyncKnownHistory.empty(binding), budget, emptyDeps) }
        assertTrue(client(server, secondRestart.restart()).isPublicationFrozen)
        // Named durable extractor resumes cleanly across restarts on every portion.
        val namedDeps = SyncDependencyExtractor.named("valid_v1") { emptySet() }
        val (ok, okStaging) = runToCompletion(server, baseStaging.restart(), budget = budget, dependencies = namedDeps)
        assertEquals("valid_v1", okStaging.loadScan(binding)?.verifyContextId)
        client(server, okStaging).applyAndConfirm(ok)
        assertFalse(client(server, okStaging.restart()).isPublicationFrozen)
    }

    @Test fun missingStagedIndexEntryCannotShrinkRecoveryProof() {
        val server = FakeDrive()
        seed(server, "one", "A")
        val staging = FakeDurableStaging()
        staging.setFreezeReason(binding, SyncFailure.RESET)
        val (done, ready) = runToCompletion(server, staging)
        ready.removeStagedDigest(binding, done.scanId, "one")
        val restarted = ready.restart()
        val reader = client(server, restarted)
        val empty = SyncKnownHistory.empty(binding)
        failure(SyncFailure.INCOMPLETE) { reader.acknowledgeScan(done.scanId, done.checkpoint, empty) }
        failure(SyncFailure.INCOMPLETE) {
            reader.scanStep(null, empty, dependencies = SyncDependencyExtractor { emptySet() })
        }
        assertTrue(reader.isPublicationFrozen)
        assertEquals(null, restarted.confirmedState(binding).checkpoint)
    }

    @Test fun resetRequiresEveryRecoveredObjectBeforeUnfreezing() {
        val server = FakeDrive()
        seed(server, "old", "A")
        val (base, staging) = runToCompletion(server, FakeDurableStaging())
        client(server, staging).applyAndConfirm(base)
        val old = SyncObject(binding, "old", "A".encodeToByteArray())
        val known = SyncKnownHistory.of(binding, listOf(old))
        val reader = client(server, staging)
        failure(SyncFailure.RESET) { reader.scanStep(SyncCheckpoint(binding, """{"cursor":"x","files":{}}"""), known) }
        seed(server, "later", "L")
        val (done, ready) = runToCompletion(server, staging.restart(), known = known)
        val missing = client(server, ready)
        failure(SyncFailure.INCOMPLETE) { missing.acknowledgeScan(done.scanId, done.checkpoint, known) }
        val restarted = ready.restart()
        val retry = client(server, restarted)
        val wrong = SyncObject(binding, "later", "X".encodeToByteArray())
        failure(SyncFailure.COLLISION) {
            retry.acknowledgeScan(done.scanId, done.checkpoint, SyncKnownHistory.of(binding, listOf(old, wrong)))
        }
        failure(SyncFailure.INCOMPLETE) { retry.acknowledgeScan(done.scanId, base.checkpoint, known) }
        assertEquals(base.checkpoint, restarted.confirmedState(binding).checkpoint)
        assertTrue(retry.isPublicationFrozen)
        failure(SyncFailure.RESET) { retry.prepare(old) }
        val later = SyncObject(binding, "later", "L".encodeToByteArray())
        val applied = SyncKnownHistory.of(binding, listOf(old, later))
        retry.acknowledgeScan(done.scanId, done.checkpoint, applied)
        assertFalse(client(server, restarted.restart()).isPublicationFrozen)
        assertEquals(done.checkpoint, restarted.confirmedState(binding).checkpoint)
    }
}
