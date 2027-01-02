package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.TransportException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class DriveGrantAndRoundTripTest {
    @Test fun verifiedGrantUsesPermissionIdAndRejectsExtraScopes() {
        val http = GrantHttp()
        val auth = DriveTokenAuthorization("project", "android-client", DriveAccessTokenSource { "token" }, http)
        val grant = assertNotNull(auth.grant(false))
        assertEquals("perm-1", grant.account)
        assertEquals(APP_DATA_SCOPE, grant.scope)
        http.scope = "$APP_DATA_SCOPE https://www.googleapis.com/auth/drive"
        assertNull(auth.grant(true))
    }

    @Test fun roundTripUploadsAx1pAndReadsTheSameBytes() {
        val drive = FakeDrive()
        val http = GrantHttp(drive)
        val auth = DriveTokenAuthorization("project", "android-client", DriveAccessTokenSource { "alice" }, http)
        val note = "stage-1 test note".encodeToByteArray()
        val result = DriveNoteRoundTrip(binding, http, auth).run(note)
        assertEquals(DriveRoundTripStatus.OK, result.status)
        assertEquals(emptyList(), drive.files("alice"))
    }

    @Test fun roundTripDeletesTheTestObjectAfterAFailedReadBack() {
        val drive = FakeDrive()
        val http = GrantHttp(drive)
        val auth = DriveTokenAuthorization("project", "android-client", DriveAccessTokenSource { "alice" }, http)
        drive.interceptor = { request, _ ->
            if (request.query["alt"] == "media") reply("{}", 404) else null
        }
        val result = DriveNoteRoundTrip(binding, http, auth).run("stage-1 test note".encodeToByteArray())
        assertEquals(DriveRoundTripStatus.FAILED, result.status)
        assertEquals(emptyList(), drive.files("alice"))
    }

    @Test fun expiredAccessTokenRefreshesAndRetriesTheGrant() {
        val http = GrantHttp()
        var token = "expired"
        val tokens = DriveAccessTokenSource { refresh ->
            if (refresh) {
                token = "alice"
            }
            token
        }
        http.expired = "expired"
        val auth = DriveTokenAuthorization("project", "android-client", tokens, http)
        val result = DriveNoteRoundTrip(binding, http, auth).run("stage-1 test note".encodeToByteArray())
        assertEquals(DriveRoundTripStatus.OK, result.status)
        assertEquals("alice", token)
    }

    @Test fun leaveReadAndDeleteCrossDeviceTestNotes() {
        val drive = FakeDrive()
        val http = GrantHttp(drive)
        val auth = DriveTokenAuthorization("project", "android-client", DriveAccessTokenSource { "alice" }, http)
        val notes = DriveCrossDeviceNotes(binding, http, auth)
        assertEquals(DriveRoundTripStatus.OK, notes.leave("android", 10).status)
        assertEquals(DriveRoundTripStatus.OK, notes.leave("macos", 20).status)
        assertEquals(DriveRoundTripStatus.OK, notes.leave("android", 30).status)
        assertEquals(3, drive.files("alice").size)
        val fromMac = notes.readFromOther("android")
        assertEquals(DriveRoundTripStatus.OK, fromMac.status)
        assertEquals("macos:20", fromMac.detail)
        val fromAndroid = notes.readFromOther("macos")
        assertEquals("android:30", fromAndroid.detail)
        val deleted = notes.deleteAll()
        assertEquals(DriveRoundTripStatus.OK, deleted.status)
        assertEquals("3", deleted.detail)
        assertEquals(emptyList(), drive.files("alice"))
    }

    @Test fun stage1PayloadRejectsTampering() {
        val encoded = encodeStage1TestNote("android", 42)
        val decoded = decodeStage1TestNote(encoded)
        assertEquals("android", decoded?.platform)
        assertEquals(42, decoded?.timestamp)
        val tampered = encoded.decodeToString().replace("android", "macos").encodeToByteArray()
        assertEquals(null, decodeStage1TestNote(tampered))
    }

    @Test fun networkFailureDuringGrantIsTransientAndDoesNotAskForANewToken() {
        val http = GrantHttp()
        http.offline = true
        var refreshes = 0
        val tokens = DriveAccessTokenSource { refresh ->
            if (refresh) refreshes++
            "alice"
        }
        val auth = DriveTokenAuthorization("project", "android-client", tokens, http)
        assertEquals(SyncFailure.TRANSIENT, assertFailsWith<TransportException> { auth.grant(false) }.failure)
        assertEquals(0, refreshes)

        val result = DriveNoteRoundTrip(binding, http, auth).run(byteArrayOf(1))
        assertEquals(DriveRoundTripStatus.FAILED, result.status)
        assertEquals("", verifiedDriveAccount(http, "android-client", "alice"))
    }

    @Test fun serverErrorDuringGrantIsTransientButARejectedTokenIsNot() {
        val http = GrantHttp()
        val auth = DriveTokenAuthorization("project", "android-client", DriveAccessTokenSource { "alice" }, http)
        http.grantStatus = 503
        assertEquals(SyncFailure.TRANSIENT, assertFailsWith<TransportException> { auth.grant(false) }.failure)
        http.grantStatus = 400
        assertNull(auth.grant(false))
    }

    @Test fun aVerifiedTokenIsInspectedOnceUntilItChanges() {
        val http = GrantHttp()
        var token = "alice"
        val auth = DriveTokenAuthorization("project", "android-client", DriveAccessTokenSource { token }, http)
        repeat(3) { assertNotNull(auth.grant(false)) }
        assertEquals(1, http.inspections)
        token = "bob"
        assertEquals("bob", auth.grant(false)?.token)
        assertEquals(2, http.inspections)
        assertNotNull(auth.grant(true))
        assertEquals(3, http.inspections)
    }

    @Test fun onlyHttp200ConfirmsARevoke() {
        assertEquals(DriveRevokeResult.REVOKED, classifyRevokeResponse(reply("{}")))
        for (status in listOf(202, 204, 302, 400)) assertEquals(DriveRevokeResult.FAILED, classifyRevokeResponse(reply("{}", status)))
    }

    @Test fun retryWaitsForRetryAfter() {
        val drive = FakeDrive()
        var refused = false
        drive.interceptor = { request, _ ->
            if (!refused && request.url.endsWith("/files/generateIds")) {
                refused = true
                DriveResponse(429, ByteArray(0), retryAfterMillis = 7_000)
            } else {
                null
            }
        }
        val waits = mutableListOf<Long>()
        val notes = DriveCrossDeviceNotes(binding, GrantHttp(drive), aliceIn(drive)) { waits += it }
        assertEquals(DriveRoundTripStatus.OK, notes.leave("android", 10).status)
        assertEquals(listOf(7_000L), waits)
    }

    @Test fun stage1WaitsForRealByDefault() {
        val started = TimeSource.Monotonic.markNow()
        blockingWait(50)
        assertTrue(started.elapsedNow().inWholeMilliseconds >= 50)
    }

    @Test fun objectsThatDisappearDoNotStopReadingOrDeletingTheRest() {
        val drive = FakeDrive()
        val notes = DriveCrossDeviceNotes(binding, GrantHttp(drive), aliceIn(drive))
        notes.leave("macos", 10)
        notes.leave("macos", 20)
        val gone = drive.files("alice").last().id
        drive.interceptor = { request, _ ->
            if (request.url.endsWith("/files/$gone")) {
                drive.removeFile(gone)
                reply("{}", 404)
            } else {
                null
            }
        }
        assertEquals("macos:10", notes.readFromOther("android").detail)

        notes.leave("macos", 30)
        val lost = drive.files("alice").first().id
        drive.interceptor = { request, _ ->
            if (request.method == "DELETE" && request.url.endsWith("/files/$lost")) {
                drive.removeFile(lost)
                reply("{}", 404)
            } else {
                null
            }
        }
        assertEquals(DriveRoundTripStatus.OK, notes.deleteAll().status)
        assertEquals(emptyList(), drive.files("alice"))
    }
}

private val binding = SyncBinding("project", "perm-1", "stage1test", "plain")

private fun aliceIn(drive: FakeDrive) =
    DriveTokenAuthorization("project", "android-client", DriveAccessTokenSource { "alice" }, GrantHttp(drive))

private class GrantHttp(private val drive: FakeDrive = FakeDrive()) : DriveHttp {
    var scope: String = APP_DATA_SCOPE
    var expired: String? = null
    var offline: Boolean = false
    var grantStatus: Int = 200
    var inspections = 0

    override fun execute(request: DriveRequest, bearer: String, maxBytes: Int): DriveResponse? {
        if (offline) return null
        if (bearer == expired) return reply("""{"error":"invalid_token"}""", 401)
        if (request.url == GOOGLE_TOKENINFO_ENDPOINT) {
            inspections++
            if (grantStatus != 200) return reply("{}", grantStatus)
            return reply("""{"aud":"android-client","scope":"$scope"}""")
        }
        if (request.url == DRIVE_ABOUT_ENDPOINT) {
            return reply("""{"user":{"permissionId":"perm-1"}}""")
        }
        return drive.execute(request, bearer, maxBytes)
    }
}
