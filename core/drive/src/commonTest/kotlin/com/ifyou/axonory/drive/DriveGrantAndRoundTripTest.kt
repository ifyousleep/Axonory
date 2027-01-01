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
        val stored = drive.files("alice").single()
        assertEquals(true, stored.name.startsWith("ax1p.stage1test.plain."))
        assertEquals(false, stored.name.startsWith("ax1."))
    }
}

private class GrantHttp(private val drive: FakeDrive = FakeDrive()) : DriveHttp {
    var scope: String = APP_DATA_SCOPE

    override fun execute(request: DriveRequest, bearer: String, maxBytes: Int): DriveResponse? {
        if (request.url == GOOGLE_TOKENINFO_ENDPOINT) {
            return reply("""{"aud":"android-client","scope":"$scope"}""")
        }
        if (request.url == DRIVE_ABOUT_ENDPOINT) {
            return reply("""{"user":{"permissionId":"perm-1"}}""")
        }
        return drive.execute(request, bearer, maxBytes)
    }
}
