package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncCheckpoint
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.SyncTransport
import com.ifyou.axonory.sync.TransportException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DriveTransportTest {
    private val server = FakeDrive()
    private val binding = SyncBinding("project", "alice", "v", "epoch")
    private val waits = mutableListOf<Long>()
    private val binary = ByteArray(256) { it.toByte() }

    private fun client(
        scope: SyncBinding = binding,
        http: DriveHttp = server,
        auth: DriveAuthorization = DriveAuthorization { DriveGrant(scope.provider, scope.account, APP_DATA_SCOPE, scope.account) },
    ): SyncTransport = DriveTransport(scope, http, auth) { waits += it }

    private fun SyncTransport.send(id: String, bytes: ByteArray = binary) = publish(prepare(SyncObject(binding, id, bytes)))

    private fun failure(expected: SyncFailure, block: () -> Unit) {
        assertEquals(expected, assertFailsWith<TransportException>(block = block).failure)
    }

    @Test fun twoClientsAndConcurrentSiblingsSurvivePagedCatchUp() {
        val a = client()
        val b = client()
        a.send("seed")
        val initial = b.read(null, emptyList())
        assertContentEquals(binary, initial.objects.single().bytes())
        b.send("left")
        a.send("right")
        val both = b.read(initial.checkpoint, initial.objects)
        assertEquals(setOf("left", "right"), both.objects.map { it.id }.toSet())
        assertTrue(a.read(both.checkpoint, both.objects).objects.isEmpty())
        assertEquals(3, a.read(null, initial.objects).objects.size)
        server.hideListing = true
        server.afterStart = { b.send("during") }
        val caught = a.read(null, emptyList())
        assertEquals("during", caught.objects.single().id)
        failure(SyncFailure.INCOMPLETE) { a.read(null, initial.objects) }
    }

    private fun changedName(name: String): DriveHttp = DriveHttp { request, token, limit ->
        if (request.url.endsWith("/changes")) {
            val original = server.files().single()
            val file = FakeDrive.File(original.id, name, original.bytes)
            val change = """{"removed":false,"fileId":"${file.id}","file":${file.metadata()}}"""
            reply("""{"changes":[$change],"newStartPageToken":"must-not-advance"}""")
        } else {
            server.execute(request, token, limit)
        }
    }

    @Test fun inventoryCannotSurviveARenameOutsideTheVaultDuringCatchUp() {
        client().send("one")
        val reader = client(http = changedName("ax1.other.epoch.one"))
        failure(SyncFailure.RESET) { reader.read(null, emptyList()) }
    }

    @Test fun onePhysicalFileCannotBecomeTwoLogicalObjectsDuringCatchUp() {
        client().send("one")
        val reader = client(http = changedName("ax1.v.epoch.two"))
        failure(SyncFailure.RESET) { reader.read(null, emptyList()) }
    }

    @Test fun incrementalReadOnAnotherClientDetectsRenameAndCanReplayOriginalCheckpoint() {
        client().send("one")
        val before = client().read(null, emptyList())
        val next = client().read(before.checkpoint, before.objects)
        for (name in listOf("ax1.other.epoch.one", "ax1.v.epoch.two")) {
            val reader = client(http = changedName(name))
            failure(SyncFailure.RESET) { reader.read(next.checkpoint, before.objects) }
        }
        assertTrue(client().read(next.checkpoint, before.objects).objects.isEmpty())
    }

    @Test fun foreignChangeWithoutPriorMembershipRequiresInventory() {
        val before = client().read(null, emptyList())
        client().send("one")
        val reader = client(http = changedName("ax1.other.epoch.one"))
        failure(SyncFailure.RESET) { reader.read(before.checkpoint, before.objects) }
    }

    @Test fun foreignAccountAndIncarnationCannotResumeOrPublish() {
        val a = client()
        a.send("one")
        val initial = a.read(null, emptyList())
        for (other in listOf(binding.copy(account = "bob"), binding.copy(vault = "w"), binding.copy(incarnation = "fork"))) {
            val b = client(other)
            assertTrue(b.read(null, emptyList()).objects.isEmpty())
            failure(SyncFailure.RESET) { b.read(initial.checkpoint, emptyList()) }
            failure(SyncFailure.RESET) { b.publish(a.prepare(initial.objects.single())) }
            b.send("one", byteArrayOf(1))
        }
        assertEquals(1, server.files("bob").size)
        assertContentEquals(binary, a.read(null, emptyList()).objects.single().bytes())
    }

    @Test fun interruptedCreateLostResponseAndInvisibleCopyReuseOneAllocation() {
        val a = client()
        val input = binary.copyOf()
        val publication = a.prepare(SyncObject(binding, "one", input))
        input.fill(0)
        server.interrupt = true
        failure(SyncFailure.UNKNOWN_PUBLICATION) { a.publish(publication) }
        assertTrue(server.files().isEmpty())
        server.interrupt = false
        server.lostReply = true
        client().publish(publication)
        server.hideListing = true
        a.publish(publication) // 409 followed by exact read-back
        server.hideListing = false
        a.send("one")
        assertEquals(3, server.uploads)
        assertContentEquals(binary, server.files().single().bytes)
    }

    @Test fun identicalPhysicalCopiesCoalesceButDivergenceStopsIncrementalAndFullReads() {
        val a = client()
        server.hideListing = true
        a.send("one")
        client().send("one")
        server.hideListing = false
        val before = a.read(null, emptyList())
        assertEquals(2, server.files().size)
        assertEquals(1, before.objects.size)
        failure(SyncFailure.COLLISION) { a.send("one", byteArrayOf(0)) }
        server.hideListing = true
        client().send("one", byteArrayOf(0))
        server.hideListing = false
        failure(SyncFailure.COLLISION) { a.read(before.checkpoint, before.objects) }
        failure(SyncFailure.COLLISION) { a.read(null, emptyList()) }
        failure(SyncFailure.COLLISION) { a.send("one") }
    }

    @Test fun incompleteOrExpiredPagesDoNotExposeAPrefixAndCanRestart() {
        val a = client()
        a.send("one")
        a.send("two")
        val before = a.read(null, emptyList())
        failure(SyncFailure.RESET) { a.read(SyncCheckpoint(binding, "legacy-token"), before.objects) }
        val expired = client(http = DriveHttp { _, _, _ -> reply("{}", 410) })
        failure(SyncFailure.RESET) { expired.read(before.checkpoint, before.objects) }
        for ((response, reason) in listOf(
            reply("""{"files":[],"incompleteSearch":true}""") to SyncFailure.INCOMPLETE,
            reply("""{"files":[],"nextPageToken":"f/+=1"}""") to SyncFailure.INCOMPLETE,
            reply("{}", 400) to SyncFailure.RESET,
            reply("bad") to SyncFailure.INVALID_DATA,
            null to SyncFailure.TRANSIENT,
        )) {
            val broken = client(
                http = DriveHttp { request, token, limit ->
                    if (request.query["pageToken"] == "f/+=1") response else server.execute(request, token, limit)
                },
            )
            failure(reason) { broken.read(null, before.objects) }
            assertEquals(2, a.read(null, before.objects).objects.size)
        }
        server.files().clear()
        failure(SyncFailure.INCOMPLETE) { a.read(null, before.objects) }
    }

    @Test fun emptyPageContinuesButRemovalMissingMediaOrTruncationCannotAdvance() {
        val after = client().read(null, emptyList()).checkpoint
        val responses = mutableListOf(
            reply("""{"changes":[],"nextPageToken":"next"}"""),
            reply("""{"changes":[{"removed":true}],"newStartPageToken":"end"}"""),
        )
        val feed = client(http = DriveHttp { _, _, _ -> responses.removeAt(0) })
        failure(SyncFailure.RESET) { feed.read(after, emptyList()) }
        assertTrue(responses.isEmpty())
        client().send("one")
        for ((status, reason) in listOf(404 to SyncFailure.RESET, 200 to SyncFailure.INCOMPLETE)) {
            val broken = client(
                http = DriveHttp { request, token, limit ->
                    if ("alt" in request.query) reply("", status) else server.execute(request, token, limit)
                },
            )
            failure(reason) { broken.read(null, emptyList()) }
        }
    }

    @Test fun refreshIsBoundedAndRechecksTheAccountAndGrantBeforeRetry() {
        var requests = 0
        val denied = DriveHttp { _, _, _ ->
            requests++
            reply("{}", 401)
        }
        failure(SyncFailure.AUTHORIZATION) { client(http = denied).read(null, emptyList()) }
        assertEquals(2, requests)
        val changed = client(
            http = denied,
            auth = DriveAuthorization {
                DriveGrant("project", if (it) "bob" else "alice", APP_DATA_SCOPE, "grant")
            },
        )
        failure(SyncFailure.RESET) { changed.read(null, emptyList()) }
        val wrong = client(http = denied, auth = DriveAuthorization { DriveGrant("project", "alice", "drive.file", "grant") })
        failure(SyncFailure.AUTHORIZATION) { wrong.read(null, emptyList()) }
        assertEquals(3, requests)
    }

    @Test fun retriesAnExplicitUploadThrottleButNeverChangesTheAllocation() {
        var uploads = 0
        val throttled = client(
            http = DriveHttp { request, token, limit ->
                if (request.method == "POST" && uploads++ == 0) {
                    DriveResponse(429, byteArrayOf(), 2000)
                } else {
                    server.execute(request, token, limit)
                }
            },
        )
        val publication = throttled.prepare(SyncObject(binding, "one", binary))
        throttled.publish(publication)
        assertEquals(2, uploads)
        assertEquals(listOf(2000L), waits)
        assertEquals(publication.allocation, server.files().single().id)
    }

    @Test fun invalidNamesAndOversizedObjectsNeverReachTheNetwork() {
        val offline = client(http = DriveHttp { _, _, _ -> error("unexpected request") })
        failure(SyncFailure.INVALID_DATA) { offline.send("folder/note.md") }
        failure(SyncFailure.LIMIT) { offline.send("large", ByteArray(5 * 1024 * 1024 + 1)) }
    }

    @Test fun successfulRefreshAndTemporaryDisconnectRecoverWithTheOriginalCheckpoint() {
        val before = client().read(null, emptyList())
        client().send("one")
        var refreshes = 0
        var online = false
        val b = client(
            http = DriveHttp { request, token, limit ->
                when {
                    token == "expired" -> reply("{}", 401)

                    !online -> {
                        online = true
                        null
                    }

                    else -> server.execute(request, token, limit)
                }
            },
            auth = DriveAuthorization {
                if (it) refreshes++
                DriveGrant("project", "alice", APP_DATA_SCOPE, if (refreshes == 0) "expired" else "alice")
            },
        )
        assertEquals("one", b.read(before.checkpoint, before.objects).objects.single().id)
        assertEquals(1, refreshes)
        assertEquals(1, waits.size)
    }

    @Test fun retryAfterRateLimitAndNetworkRecoveryAreBounded() {
        fun forbidden(reason: String) = reply("""{"error":{"errors":[{"reason":"$reason"}]}}""", 403)
        val queue = mutableListOf(DriveResponse(429, byteArrayOf(), 3000), forbidden("userRateLimitExceeded"))
        val recovered = client(
            http = DriveHttp { request, token, limit ->
                if (queue.isEmpty()) server.execute(request, token, limit) else queue.removeAt(0)
            },
        )
        assertTrue(recovered.read(null, emptyList()).objects.isEmpty())
        assertEquals(3000L, waits.first())
        assertEquals(2, waits.size)
        for ((response, reason) in listOf(
            forbidden("storageQuotaExceeded") to SyncFailure.QUOTA,
            forbidden("insufficientPermissions") to SyncFailure.ACCESS,
            reply("{}", 503) to SyncFailure.TRANSIENT,
        )) {
            val broken = client(http = DriveHttp { _, _, _ -> response })
            failure(reason) { broken.read(null, emptyList()) }
        }
        assertEquals(4, waits.size)
    }

    @Test fun http507ClassifiesAsQuotaWithoutRetryingAsTransient() {
        var calls = 0
        val full = client(
            http = DriveHttp { _, _, _ ->
                calls++
                reply("{}", 507)
            },
        )
        failure(SyncFailure.QUOTA) { full.read(null, emptyList()) }
        assertEquals(1, calls)
        assertTrue(waits.isEmpty())
    }
}
