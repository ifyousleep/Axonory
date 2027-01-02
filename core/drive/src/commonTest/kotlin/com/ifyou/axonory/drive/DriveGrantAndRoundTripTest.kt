package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncBinding
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DriveGrantAndRoundTripTest {
    @Test fun verifiedGrantUsesPermissionIdAndRejectsExtraScopes() {
        val http = GrantHttp()
        val auth = DriveTokenAuthorization("project", "android-client", DriveAccessTokenSource { "token" }, http)
        val grant = assertNotNull(auth.grant(false))
        assertEquals("perm-1", grant.account)
        assertEquals(APP_DATA_SCOPE, grant.scope)
        http.scope = "$APP_DATA_SCOPE https://www.googleapis.com/auth/drive"
        assertNull(auth.grant(false))
    }

    @Test fun roundTripUploadsAx1pAndReadsTheSameBytes() {
        val drive = FakeDrive()
        val http = GrantHttp(drive)
        val auth = DriveTokenAuthorization("project", "android-client", DriveAccessTokenSource { "alice" }, http)
        val binding = SyncBinding("project", "perm-1", "stage1test", "plain")
        val note = "stage-1 test note".encodeToByteArray()
        val result = DriveNoteRoundTrip(binding, http, auth).run(note)
        assertEquals(DriveRoundTripStatus.OK, result.status)
        assertEquals(emptyList(), drive.files("alice"))
    }

    @Test fun roundTripDeletesTheTestObjectAfterAFailedReadBack() {
        val drive = FakeDrive()
        val http = GrantHttp(drive)
        val auth = DriveTokenAuthorization("project", "android-client", DriveAccessTokenSource { "alice" }, http)
        val binding = SyncBinding("project", "perm-1", "stage1test", "plain")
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
        val binding = SyncBinding("project", "perm-1", "stage1test", "plain")
        val result = DriveNoteRoundTrip(binding, http, auth).run("stage-1 test note".encodeToByteArray())
        assertEquals(DriveRoundTripStatus.OK, result.status)
        assertEquals("alice", token)
    }

    @Test fun leaveReadAndDeleteCrossDeviceTestNotes() {
        val drive = FakeDrive()
        val http = GrantHttp(drive)
        val auth = DriveTokenAuthorization("project", "android-client", DriveAccessTokenSource { "alice" }, http)
        val binding = SyncBinding("project", "perm-1", "stage1test", "plain")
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

    @Test fun networkFailureDuringGrantDoesNotLookLikeARevokedRefresh() {
        val http = GrantHttp()
        http.offline = true
        val auth = DriveTokenAuthorization("project", "android-client", DriveAccessTokenSource { "alice" }, http)
        assertNull(auth.grant(false))
    }
}

private class GrantHttp(private val drive: FakeDrive = FakeDrive()) : DriveHttp {
    var scope: String = APP_DATA_SCOPE
    var expired: String? = null
    var offline: Boolean = false

    override fun execute(request: DriveRequest, bearer: String, maxBytes: Int): DriveResponse? {
        if (offline) return null
        if (bearer == expired) return reply("""{"error":"invalid_token"}""", 401)
        if (request.url == GOOGLE_TOKENINFO_ENDPOINT) {
            return reply("""{"aud":"android-client","scope":"$scope"}""")
        }
        if (request.url == DRIVE_ABOUT_ENDPOINT) {
            return reply("""{"user":{"permissionId":"perm-1"}}""")
        }
        return drive.execute(request, bearer, maxBytes)
    }
}
