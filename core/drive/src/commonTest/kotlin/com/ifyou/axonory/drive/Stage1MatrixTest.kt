package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncKnownHistory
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

class Stage1MatrixTest {
    private val zeroWait = DriveWait { _, _ -> }
    private val bindingA = stage1Binding("perm-alice", "project")
    private val bindingB = stage1Binding("perm-bob", "project")

    @Test fun stage1NamespaceNeverReadsWritesOrDeletesAx1Objects() {
        val drive = FakeDrive().apply { pageSize = 2 }
        val secret1 = "encrypted-secret-1".encodeToByteArray()
        val secret2 = "encrypted-secret-2".encodeToByteArray()
        drive.seedFile("enc_same", "ax1.stage1test.plain.encrypted", secret1, account = "alice")
        drive.seedFile("enc_other", "ax1.othervault.epoch.secret", secret2, account = "alice")
        val ax1Ids = setOf("enc_same", "enc_other")
        val http = SpyMatrixHttp(drive, forbiddenIds = ax1Ids)
        val auth = DriveTokenAuthorization("project", "client", DriveAccessTokenSource { "alice" }, http)

        var snapshot = Stage1BindingSnapshot(bindingA)
        val init = Stage1SyntheticExchange.initializeStore(snapshot, http, auth, zeroWait)
        assertEquals(DriveRoundTripStatus.OK, init.result.status)
        snapshot = init.snapshot

        val left = Stage1SyntheticExchange.leaveNote(snapshot, "android", 100L, http, auth, zeroWait, logicalId = "note_a")
        assertEquals(DriveRoundTripStatus.OK, left.result.status)
        snapshot = left.snapshot

        val pulled = Stage1SyntheticExchange.syncPull(snapshot, http, auth, zeroWait)
        assertEquals(DriveRoundTripStatus.OK, pulled.result.status)
        assertEquals(setOf(STAGE1_GENESIS_ID, "note_a"), pulled.snapshot.applied.keys)
        snapshot = pulled.snapshot

        val readOther = Stage1SyntheticExchange.readOtherNote(snapshot, "macos", http, auth, zeroWait)
        assertEquals(DriveRoundTripStatus.OK, readOther.result.status)
        assertEquals("android:100", readOther.result.detail)

        val rt = Stage1SyntheticExchange.roundTrip(snapshot, "rt-payload".encodeToByteArray(), http, auth, zeroWait)
        assertEquals(DriveRoundTripStatus.OK, rt.result.status)

        val deleted = Stage1SyntheticExchange.deleteAll(snapshot, http, auth, zeroWait)
        assertEquals(DriveRoundTripStatus.OK, deleted.result.status)
        assertEquals("2", deleted.result.detail)

        // All ax1. files remain completely untouched byte-for-byte.
        val remaining = drive.files("alice")
        assertEquals(ax1Ids, remaining.map { it.id }.toSet())
        assertContentEquals(secret1, remaining.single { it.id == "enc_same" }.bytes)
        assertContentEquals(secret2, remaining.single { it.id == "enc_other" }.bytes)
        assertTrue(http.createdNames.isNotEmpty())
        assertTrue(http.createdNames.all { it.startsWith("ax1p.") })
    }

    @Test fun encryptedTransportIgnoresAx1pAndRejectsCrossNamespaceCheckpointsAndScans() {
        val drive = FakeDrive().apply { pageSize = 2 }
        drive.seedFile("plain_1", "ax1p.stage1test.plain.note1", "plain-bytes".encodeToByteArray(), account = "alice")
        drive.seedFile("enc_1", "ax1.stage1test.plain.enc1", "cipher-bytes".encodeToByteArray(), account = "alice")
        val http = SpyMatrixHttp(drive, forbiddenIds = setOf("plain_1"))
        val auth = DriveAuthorization { DriveGrant("project", "perm-alice", APP_DATA_SCOPE, "alice") }

        val encStaging = InMemoryDriveScanStaging()
        val encrypted = DriveTransport(bindingA, http, auth, encStaging, zeroWait, DriveObjectNamespace.ENCRYPTED)
        val encDone = drainScan(encrypted, null, SyncKnownHistory.empty(bindingA))
        val encApplied = encrypted.applyAndConfirm(encDone)
        assertEquals(listOf("enc1"), encApplied.map { it.id })

        val plainStaging = InMemoryDriveScanStaging()
        val plain = DriveTransport(bindingA, drive, auth, plainStaging, zeroWait, DriveObjectNamespace.STAGE1_PLAINTEXT)
        val plainDone = drainScan(plain, null, SyncKnownHistory.empty(bindingA))
        plain.applyAndConfirm(plainDone)

        // Cross-namespace checkpoints fail closed with RESET.
        assertEquals(
            SyncFailure.RESET,
            assertFailsWith<TransportException> { encrypted.scanStep(plainDone.checkpoint, SyncKnownHistory.empty(bindingA)) }.failure,
        )
        assertEquals(
            SyncFailure.RESET,
            assertFailsWith<TransportException> { plain.scanStep(encDone.checkpoint, SyncKnownHistory.empty(bindingA)) }.failure,
        )

        // Shared staging refuses to resume an active scan across namespaces.
        val shared = InMemoryDriveScanStaging()
        val plainPartial = DriveTransport(bindingA, drive, auth, shared, zeroWait, DriveObjectNamespace.STAGE1_PLAINTEXT)
        val first = plainPartial.scanStep(
            null,
            SyncKnownHistory.empty(bindingA),
            SyncScanBudget(maxObjects = 1, maxBytes = 64, maxPages = 1),
        )
        assertTrue(first is SyncScanStep.Portion)
        val encMismatch = DriveTransport(bindingA, drive, auth, shared, zeroWait, DriveObjectNamespace.ENCRYPTED)
        assertEquals(
            SyncFailure.RESET,
            assertFailsWith<TransportException> { encMismatch.scanStep(null, SyncKnownHistory.empty(bindingA)) }.failure,
        )
    }

    @Test fun matrixLostReplyVisibleListingReusesSamePreparedPublicationWithoutDuplicate() {
        val drive = FakeDrive()
        val http = SpyMatrixHttp(drive)
        val auth = DriveTokenAuthorization("project", "client", DriveAccessTokenSource { "alice" }, http)
        val ready = Stage1SyntheticExchange.initializeStore(Stage1BindingSnapshot(bindingA), http, auth, zeroWait).snapshot
        val uploadsBefore = drive.uploads
        http.loseNextPostAndRead = true

        val initial = Stage1SyntheticExchange.leaveNote(
            ready,
            platform = "android",
            timestamp = 1000L,
            http = http,
            authorization = auth,
            wait = zeroWait,
            logicalId = "note_lost",
        )
        assertEquals(DriveRoundTripStatus.FAILED, initial.result.status)
        assertEquals(SyncFailure.TRANSIENT, initial.failure)
        val retained = assertNotNull(initial.snapshot.pendingPublication)
        assertEquals("note_lost", retained.item.id)
        assertEquals(uploadsBefore + 1, drive.uploads)
        assertEquals(1, drive.files("alice").count { it.name == "ax1p.stage1test.plain.note_lost" })

        // Retry with a different timestamp and logicalId: must resume the SAME prepared publication.
        val retried = Stage1SyntheticExchange.leaveNote(
            initial.snapshot,
            platform = "android",
            timestamp = 9999L,
            http = http,
            authorization = auth,
            wait = zeroWait,
            logicalId = "note_should_not_be_used",
        )
        assertEquals(DriveRoundTripStatus.OK, retried.result.status)
        assertEquals("android:1000", retried.result.detail)
        assertEquals(null, retried.snapshot.pendingPublication)
        assertEquals(uploadsBefore + 1, drive.uploads)
        val file = drive.files("alice").single { it.name == "ax1p.stage1test.plain.note_lost" }
        assertEquals(retained.allocation, file.id)
        assertContentEquals(retained.item.bytes(), file.bytes)
    }

    @Test fun matrixLostReplyHiddenListing409VerifiesIdentityAndBytesWithoutDuplicate() {
        val drive = FakeDrive()
        val http = SpyMatrixHttp(drive)
        val auth = DriveTokenAuthorization("project", "client", DriveAccessTokenSource { "alice" }, http)
        val ready = Stage1SyntheticExchange.initializeStore(Stage1BindingSnapshot(bindingA), http, auth, zeroWait).snapshot
        http.loseNextPostAndRead = true

        val first = Stage1SyntheticExchange.leaveNote(
            ready,
            platform = "macos",
            timestamp = 2000L,
            http = http,
            authorization = auth,
            wait = zeroWait,
            logicalId = "note_hidden",
        )
        assertEquals(SyncFailure.TRANSIENT, first.failure)
        val retained = assertNotNull(first.snapshot.pendingPublication)
        assertEquals(1, drive.files("alice").count { it.name == "ax1p.stage1test.plain.note_hidden" })

        // Listing hides the committed object; retry POSTs the same allocation, receives 409, and verifies read-back.
        drive.hideListing = true
        val retried = Stage1SyntheticExchange.leaveNote(
            first.snapshot,
            platform = "macos",
            timestamp = 8888L,
            http = http,
            authorization = auth,
            wait = zeroWait,
            logicalId = "unused",
        )
        assertEquals(DriveRoundTripStatus.OK, retried.result.status)
        assertEquals("macos:2000", retried.result.detail)
        assertEquals(null, retried.snapshot.pendingPublication)
        val file = drive.files("alice").single { it.name == "ax1p.stage1test.plain.note_hidden" }
        assertEquals(retained.allocation, file.id)
        assertContentEquals(retained.item.bytes(), file.bytes)
    }

    @Test fun matrixLostReplyTamperedContentOrIdentityFailsClosedWithCollisionAndFreeze() {
        for (tamperName in listOf(false, true)) {
            val drive = FakeDrive()
            val http = SpyMatrixHttp(drive)
            val auth = DriveTokenAuthorization("project", "client", DriveAccessTokenSource { "alice" }, http)
            val ready = Stage1SyntheticExchange.initializeStore(Stage1BindingSnapshot(bindingA), http, auth, zeroWait).snapshot
            http.loseNextPostAndRead = true

            val first = Stage1SyntheticExchange.leaveNote(
                ready,
                platform = "android",
                timestamp = 3000L,
                http = http,
                authorization = auth,
                wait = zeroWait,
                logicalId = "note_tamper",
            )
            val retained = assertNotNull(first.snapshot.pendingPublication)
            val stored = drive.files("alice").single { it.name == "ax1p.stage1test.plain.note_tamper" }
            if (tamperName) {
                drive.hideListing = true
                drive.replaceFile(stored.id, "ax1p.stage1test.plain.other", stored.bytes, account = "alice")
            } else {
                drive.replaceFile(stored.id, stored.name, encodeStage1TestNote("macos", 9999L), account = "alice")
            }

            val retried = Stage1SyntheticExchange.leaveNote(first.snapshot, "android", 4000L, http, auth, zeroWait)
            assertEquals(DriveRoundTripStatus.FAILED, retried.result.status)
            assertEquals(SyncFailure.COLLISION, retried.failure)
            assertTrue(retried.snapshot.isPublicationFrozen)
            assertNotNull(retried.snapshot.pendingPublication)
            assertEquals(retained.allocation, retried.snapshot.pendingPublication.allocation)
        }
    }

    @Test fun matrixSimultaneousFirstCreationCoalescesGenesisAndKeepsBothNotes() {
        val drive = FakeDrive().apply { pageSize = 2 }
        val http = SpyMatrixHttp(drive)
        val auth = DriveTokenAuthorization("project", "client", DriveAccessTokenSource { "alice" }, http)

        // Both clients observe an empty store before either creates anything.
        val emptyA = Stage1SyntheticExchange.syncPull(Stage1BindingSnapshot(bindingA), http, auth, zeroWait).snapshot
        val emptyB = Stage1SyntheticExchange.syncPull(Stage1BindingSnapshot(bindingA), http, auth, zeroWait).snapshot
        assertFalse(emptyA.hasGenesis())
        assertFalse(emptyB.hasGenesis())

        // Hide listing so both concurrent initializations and note uploads race past visibility.
        drive.hideListing = true
        val initA = Stage1SyntheticExchange.initializeStore(emptyA, http, auth, zeroWait)
        val initB = Stage1SyntheticExchange.initializeStore(emptyB, http, auth, zeroWait)
        assertEquals(DriveRoundTripStatus.OK, initA.result.status)
        assertEquals(DriveRoundTripStatus.OK, initB.result.status)
        assertEquals(2, drive.files("alice").count { it.name == "ax1p.stage1test.plain.$STAGE1_GENESIS_ID" })

        val noteA = Stage1SyntheticExchange.leaveNote(initA.snapshot, "android", 10L, http, auth, zeroWait, logicalId = "note_android")
        val noteB = Stage1SyntheticExchange.leaveNote(initB.snapshot, "macos", 20L, http, auth, zeroWait, logicalId = "note_macos")
        assertEquals(DriveRoundTripStatus.OK, noteA.result.status)
        assertEquals(DriveRoundTripStatus.OK, noteB.result.status)
        // Create receipts never advance the read checkpoint.
        assertEquals(emptyA.checkpoint, noteA.snapshot.checkpoint)
        assertEquals(emptyB.checkpoint, noteB.snapshot.checkpoint)

        drive.hideListing = false
        val syncA = Stage1SyntheticExchange.syncPull(noteA.snapshot, http, auth, zeroWait)
        val syncB = Stage1SyntheticExchange.syncPull(noteB.snapshot, http, auth, zeroWait)
        assertEquals(DriveRoundTripStatus.OK, syncA.result.status)
        assertEquals(DriveRoundTripStatus.OK, syncB.result.status)
        assertEquals(setOf(STAGE1_GENESIS_ID, "note_android", "note_macos"), syncA.snapshot.applied.keys)
        assertEquals(setOf(STAGE1_GENESIS_ID, "note_android", "note_macos"), syncB.snapshot.applied.keys)
        assertTrue(syncA.snapshot.hasGenesis())
        assertTrue(syncB.snapshot.hasGenesis())

        // Cross-device read sees the other platform's note on both sides.
        assertEquals("macos:20", Stage1SyntheticExchange.readOtherNote(syncA.snapshot, "android", http, auth, zeroWait).result.detail)
        assertEquals("android:10", Stage1SyntheticExchange.readOtherNote(syncB.snapshot, "macos", http, auth, zeroWait).result.detail)

        // Subsequent incremental sync yields zero new changes.
        val incA = Stage1SyntheticExchange.syncPull(syncA.snapshot, http, auth, zeroWait)
        assertEquals(DriveRoundTripStatus.OK, incA.result.status)
        assertEquals("3", incA.result.detail)
    }

    @Test fun matrixSimultaneousFirstCreationVisibleListingAvoidsDuplicateGenesis() {
        val drive = FakeDrive()
        val http = SpyMatrixHttp(drive)
        val auth = DriveTokenAuthorization("project", "client", DriveAccessTokenSource { "alice" }, http)

        val emptyA = Stage1SyntheticExchange.syncPull(Stage1BindingSnapshot(bindingA), http, auth, zeroWait).snapshot
        val emptyB = Stage1SyntheticExchange.syncPull(Stage1BindingSnapshot(bindingA), http, auth, zeroWait).snapshot

        val initA = Stage1SyntheticExchange.initializeStore(emptyA, http, auth, zeroWait)
        assertEquals(DriveRoundTripStatus.OK, initA.result.status)
        val uploadsAfterA = drive.uploads

        val initB = Stage1SyntheticExchange.initializeStore(emptyB, http, auth, zeroWait)
        assertEquals(DriveRoundTripStatus.OK, initB.result.status)
        assertEquals(uploadsAfterA, drive.uploads)
        assertEquals(1, drive.files("alice").count { it.name == "ax1p.stage1test.plain.$STAGE1_GENESIS_ID" })
    }

    @Test fun matrixDivergentGenesisFailsClosedWithCollisionAndFreeze() {
        val drive = FakeDrive()
        val http = SpyMatrixHttp(drive)
        val auth = DriveTokenAuthorization("project", "client", DriveAccessTokenSource { "alice" }, http)

        drive.seedFile("g1", "ax1p.stage1test.plain.$STAGE1_GENESIS_ID", encodeStage1Genesis(bindingA), account = "alice")
        drive.seedFile("g2", "ax1p.stage1test.plain.$STAGE1_GENESIS_ID", "divergent-genesis".encodeToByteArray(), account = "alice")

        val outcome = Stage1SyntheticExchange.initializeStore(Stage1BindingSnapshot(bindingA), http, auth, zeroWait)
        assertEquals(DriveRoundTripStatus.FAILED, outcome.result.status)
        assertEquals(SyncFailure.COLLISION, outcome.failure)
        assertTrue(outcome.snapshot.isPublicationFrozen)
    }

    @Test fun matrixRealLeaveNoteSimultaneousFirstCreationCoalescesGenesisAndKeepsBothNotes() {
        val drive = FakeDrive().apply { pageSize = 2 }
        val http = SpyMatrixHttp(drive)
        val auth = DriveTokenAuthorization("project", "client", DriveAccessTokenSource { "alice" }, http)

        // Both clients observe the genuinely empty store (checkpoint c/+=0) before either publishes.
        val emptyA = Stage1SyntheticExchange.syncPull(Stage1BindingSnapshot(bindingA), http, auth, zeroWait).snapshot
        val emptyB = Stage1SyntheticExchange.syncPull(Stage1BindingSnapshot(bindingA), http, auth, zeroWait).snapshot
        // Hide listing after both initial scans so both concurrent leaveNote calls race past visibility.
        drive.hideListing = true
        val noteA = Stage1SyntheticExchange.leaveNote(
            emptyA,
            platform = "android",
            timestamp = 11L,
            http = http,
            authorization = auth,
            wait = zeroWait,
            logicalId = "real_android",
        )
        val noteB = Stage1SyntheticExchange.leaveNote(
            emptyB,
            platform = "macos",
            timestamp = 22L,
            http = http,
            authorization = auth,
            wait = zeroWait,
            logicalId = "real_macos",
        )
        assertEquals(DriveRoundTripStatus.OK, noteA.result.status)
        assertEquals(DriveRoundTripStatus.OK, noteB.result.status)
        assertEquals(2, drive.files("alice").count { it.name == "ax1p.stage1test.plain.$STAGE1_GENESIS_ID" })

        drive.hideListing = false
        val syncA = Stage1SyntheticExchange.syncPull(noteA.snapshot, http, auth, zeroWait)
        val syncB = Stage1SyntheticExchange.syncPull(noteB.snapshot, http, auth, zeroWait)
        assertEquals(setOf(STAGE1_GENESIS_ID, "real_android", "real_macos"), syncA.snapshot.applied.keys)
        assertEquals(setOf(STAGE1_GENESIS_ID, "real_android", "real_macos"), syncB.snapshot.applied.keys)
        assertEquals("macos:22", Stage1SyntheticExchange.readOtherNote(syncA.snapshot, "android", http, auth, zeroWait).result.detail)
        assertEquals("android:11", Stage1SyntheticExchange.readOtherNote(syncB.snapshot, "macos", http, auth, zeroWait).result.detail)
    }

    @Test fun matrixPersistedRegistryStateRecoversAcrossRestartAndRejectsCorruption() {
        val drive = FakeDrive()
        val http = SpyMatrixHttp(drive)
        val auth = DriveTokenAuthorization("project", "client", DriveAccessTokenSource { "alice" }, http)
        val ready = Stage1SyntheticExchange.initializeStore(Stage1BindingSnapshot(bindingA), http, auth, zeroWait).snapshot
        val uploadsBefore = drive.uploads

        var savedJson = ""
        val firstRegistry = Stage1ExchangeRegistry()
        firstRegistry.commit(ready)
        http.loseNextPostAndRead = true
        val start = assertNotNull(firstRegistry.begin(bindingA))
        val lost = Stage1SyntheticExchange.leaveNote(
            start,
            platform = "android",
            timestamp = 555L,
            http = http,
            authorization = auth,
            wait = zeroWait,
            logicalId = "note_restart",
            onPrepared = { prepared -> savedJson = firstRegistry.saveSnapshot(prepared) },
        )
        assertEquals(SyncFailure.TRANSIENT, lost.failure)
        val retained = assertNotNull(lost.snapshot.pendingPublication)
        assertTrue(savedJson.isNotBlank())

        // Simulate process death: brand-new registry loads only the serialized JSON.
        val restarted = Stage1ExchangeRegistry()
        assertEquals(Stage1RegistryLoadResult.OK, restarted.loadIfNeeded { savedJson })
        assertTrue(restarted.hasPendingPublication(bindingA))
        assertFalse(restarted.hasPendingPublication(bindingB))
        val allocsBeforeResume = http.generateIdCalls
        val resumed = Stage1SyntheticExchange.leaveNote(
            assertNotNull(restarted.begin(bindingA)),
            platform = "android",
            timestamp = 999L,
            http = http,
            authorization = auth,
            wait = zeroWait,
            logicalId = "note_unused",
        )
        restarted.commit(resumed.snapshot)
        assertEquals(DriveRoundTripStatus.OK, resumed.result.status)
        assertEquals("android:555", resumed.result.detail)
        assertEquals(allocsBeforeResume, http.generateIdCalls)
        assertEquals(uploadsBefore + 1, drive.uploads)
        assertEquals(retained.allocation, drive.files("alice").single { it.name == "ax1p.stage1test.plain.note_restart" }.id)

        // Strict fail-closed decoding rejects corrupt/out-of-scope payloads and blocks registry begin().
        assertEquals(null, decodeStage1RegistryState("not-json"))
        assertEquals(null, decodeStage1RegistryState("""{"v":2,"entries":[]}"""))
        assertEquals(
            null,
            decodeStage1RegistryState("""{"v":1,"entries":[{"provider":"p","account":"a","vault":"real","incarnation":"plain"}]}"""),
        )
        val badHex = """{"v":1,"entries":[{"provider":"p","account":"a","vault":"stage1test","incarnation":"plain",""" +
            """"pending":{"id":"x","allocation":"f1","bytesHex":"zz"}}]}"""
        assertEquals(null, decodeStage1RegistryState(badHex))

        val corruptRegistry = Stage1ExchangeRegistry()
        assertEquals(Stage1RegistryLoadResult.CORRUPTED, corruptRegistry.loadPersisted("{not-json"))
        assertTrue(corruptRegistry.isCorrupted)
        assertEquals(null, corruptRegistry.begin(bindingA))
    }

    @Test fun matrixAuthExpiryBeforeUploadResumesSameAccountAndIsolatesOtherAccount() {
        runAuthExpiryScenario(commitBefore401 = false)
    }

    @Test fun matrixAuthExpiryAfterCommitResumesWithoutSecondUploadAndIsolatesOtherAccount() {
        runAuthExpiryScenario(commitBefore401 = true)
    }

    private fun runAuthExpiryScenario(commitBefore401: Boolean) {
        val drive = FakeDrive()
        val http = SpyMatrixHttp(drive)
        val registry = Stage1ExchangeRegistry()
        var aliceToken: String? = "alice"
        val aliceAuth = DriveTokenAuthorization("project", "client", DriveAccessTokenSource { aliceToken }, http)
        val bobAuth = DriveTokenAuthorization("project", "client", DriveAccessTokenSource { "bob" }, http)

        val ready = Stage1SyntheticExchange.initializeStore(Stage1BindingSnapshot(bindingA), http, aliceAuth, zeroWait).snapshot
        registry.commit(ready)
        if (commitBefore401) {
            http.onPostAfterCommit = { http.expiredTokens += "alice" }
            http.loseNextPostReply = true
        } else {
            http.onPostBeforeCommit = { http.expiredTokens += "alice" }
        }

        val startA = assertNotNull(registry.begin(bindingA))
        val expiredOutcome = Stage1SyntheticExchange.leaveNote(
            startA,
            platform = "android",
            timestamp = 1000L,
            http = http,
            authorization = aliceAuth,
            wait = zeroWait,
            logicalId = "note_auth_1",
        )
        registry.commit(expiredOutcome.snapshot)

        assertEquals(DriveRoundTripStatus.AUTHORIZATION, expiredOutcome.result.status)
        assertEquals(SyncFailure.AUTHORIZATION, expiredOutcome.failure)
        assertTrue(expiredOutcome.snapshot.isPublicationFrozen)
        assertTrue(registry.hasPendingPublication(bindingA))
        val retained = assertNotNull(expiredOutcome.snapshot.pendingPublication)
        assertEquals("note_auth_1", retained.item.id)
        val expectedAliceCount = 1 + if (commitBefore401) 1 else 0
        assertEquals(expectedAliceCount, drive.files("alice").size)
        val uploadsAfterExpiry = drive.uploads

        verifyBobCannotPickUpAlicePending(registry, drive, http, bobAuth, retained)
        val idAllocsBeforeResume = http.generateIdCalls
        aliceToken = "alice-fresh"
        verifyAliceResumesPending(registry, drive, http, aliceAuth, retained, idAllocsBeforeResume, uploadsAfterExpiry, commitBefore401)
    }

    private fun verifyBobCannotPickUpAlicePending(
        registry: Stage1ExchangeRegistry,
        drive: FakeDrive,
        http: SpyMatrixHttp,
        bobAuth: DriveAuthorization,
        retained: com.ifyou.axonory.sync.Publication,
    ) {
        assertFalse(registry.hasPendingPublication(bindingB))
        val startB = assertNotNull(registry.begin(bindingB))
        val bobLeave = Stage1SyntheticExchange.leaveNote(
            startB,
            platform = "android",
            timestamp = 2000L,
            http = http,
            authorization = bobAuth,
            wait = zeroWait,
            logicalId = "note_bob",
        )
        val bobSync = Stage1SyntheticExchange.syncPull(bobLeave.snapshot, http, bobAuth, zeroWait)
        registry.commit(bobSync.snapshot)
        assertEquals(DriveRoundTripStatus.OK, bobLeave.result.status)
        assertEquals(setOf(STAGE1_GENESIS_ID, "note_bob"), bobSync.snapshot.applied.keys)
        assertEquals(
            setOf("ax1p.stage1test.plain.$STAGE1_GENESIS_ID", "ax1p.stage1test.plain.note_bob"),
            drive.files("bob").map { it.name }.toSet(),
        )
        assertTrue(registry.hasPendingPublication(bindingA))

        // Direct attempt to publish alice's retained Publication through bob's transport fails closed with RESET.
        val bobTransport = DriveTransport(
            bindingB,
            http,
            bobAuth,
            InMemoryDriveScanStaging(),
            zeroWait,
            DriveObjectNamespace.STAGE1_PLAINTEXT,
        )
        assertEquals(SyncFailure.RESET, assertFailsWith<TransportException> { bobTransport.publish(retained) }.failure)
    }

    private fun verifyAliceResumesPending(
        registry: Stage1ExchangeRegistry,
        drive: FakeDrive,
        http: SpyMatrixHttp,
        aliceAuth: DriveAuthorization,
        retained: com.ifyou.axonory.sync.Publication,
        idAllocsBeforeResume: Int,
        uploadsAfterExpiry: Int,
        commitBefore401: Boolean,
    ) {
        val resumeA = assertNotNull(registry.begin(bindingA))
        val resumed = Stage1SyntheticExchange.leaveNote(
            resumeA,
            platform = "android",
            timestamp = 3000L,
            http = http,
            authorization = aliceAuth,
            wait = zeroWait,
            logicalId = "note_unused",
        )
        registry.commit(resumed.snapshot)

        assertEquals(DriveRoundTripStatus.OK, resumed.result.status)
        assertEquals("android:1000", resumed.result.detail)
        assertFalse(registry.hasPendingPublication(bindingA))
        assertEquals(idAllocsBeforeResume, http.generateIdCalls)
        val aliceFile = drive.files("alice").single { it.name == "ax1p.stage1test.plain.note_auth_1" }
        assertEquals(retained.allocation, aliceFile.id)
        val expectedExtraAliceUploads = if (commitBefore401) 0 else 1
        // Bob uploaded genesis + note_bob (2 uploads).
        assertEquals(uploadsAfterExpiry + 2 + expectedExtraAliceUploads, drive.uploads)

        // A second device (macOS) signed into account A reads the note intact.
        val macRead = Stage1SyntheticExchange.readOtherNote(Stage1BindingSnapshot(bindingA), "macos", http, aliceAuth, zeroWait)
        assertEquals(DriveRoundTripStatus.OK, macRead.result.status)
        assertEquals("android:1000", macRead.result.detail)
    }

    private fun drainScan(
        transport: DriveTransport,
        after: com.ifyou.axonory.sync.SyncCheckpoint?,
        known: SyncKnownHistory,
    ): SyncScanStep.Complete {
        while (true) {
            val step = transport.scanStep(after, known)
            if (step is SyncScanStep.Complete) return step
        }
    }
}

private class SpyMatrixHttp(private val drive: FakeDrive, private val forbiddenIds: Set<String> = emptySet()) : DriveHttp {
    val expiredTokens = mutableSetOf<String>()
    val createdNames = mutableListOf<String>()
    var generateIdCalls = 0
    var loseNextPostAndRead = false
    var loseNextPostReply = false
    private var failReadCount = 0
    var onPostBeforeCommit: (() -> Unit)? = null
    var onPostAfterCommit: (() -> Unit)? = null

    override fun execute(request: DriveRequest, bearer: String, maxBytes: Int): DriveResponse? {
        if (bearer in expiredTokens) return reply("""{"error":"invalid_token"}""", 401)
        handleAuthEndpoint(request, bearer)?.let { return it }
        val mappedBearer = if (bearer == "alice-fresh") "alice" else bearer
        val path = request.url.substringAfter("/drive/v3/")
        if (request.method == "POST") return handlePost(request, bearer, mappedBearer, maxBytes)
        return handleGetOrDelete(request, path, mappedBearer, maxBytes)
    }

    private fun handleAuthEndpoint(request: DriveRequest, bearer: String): DriveResponse? = when (request.url) {
        GOOGLE_TOKENINFO_ENDPOINT -> reply("""{"aud":"client","scope":"$APP_DATA_SCOPE"}""")

        DRIVE_ABOUT_ENDPOINT -> {
            val perm = if (bearer == "bob") "perm-bob" else "perm-alice"
            reply("""{"user":{"permissionId":"$perm"}}""")
        }

        else -> null
    }

    private fun handleGetOrDelete(request: DriveRequest, path: String, mappedBearer: String, maxBytes: Int): DriveResponse? {
        if (request.method == "GET" && path == "files/generateIds") {
            generateIdCalls++
        } else if (path.startsWith("files/")) {
            val id = path.removePrefix("files/")
            if (id in forbiddenIds) error("must not access forbidden object $id")
            if (request.method == "GET" && failReadCount > 0) {
                failReadCount--
                return null
            }
        }
        return drive.execute(request, mappedBearer, maxBytes)
    }

    private fun handlePost(request: DriveRequest, bearer: String, mappedBearer: String, maxBytes: Int): DriveResponse? {
        val raw = checkNotNull(request.body).decodeToString()
        val name = Regex(""""name":"([^"]+)"""").find(raw)?.groupValues?.get(1).orEmpty()
        assertTrue(name.startsWith("ax1p."), "unexpected upload name: $name")
        createdNames += name
        onPostBeforeCommit?.also { onPostBeforeCommit = null }?.invoke()
        if (bearer in expiredTokens) return reply("""{"error":"invalid_token"}""", 401)
        val response = drive.execute(request, mappedBearer, maxBytes)
        onPostAfterCommit?.also { onPostAfterCommit = null }?.invoke()
        if (loseNextPostAndRead) {
            loseNextPostAndRead = false
            failReadCount = 3
            return null
        }
        if (loseNextPostReply) {
            loseNextPostReply = false
            return null
        }
        return response
    }
}
