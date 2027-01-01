package com.ifyou.axonory.drive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Manual Drive smoke test. Disabled unless AXONORY_DRIVE_LIVE=1 and AXONORY_DRIVE_TOKEN are set.
 * Never runs on CI even if those variables are present. Uses drive.appdata / appDataFolder only.
 */
class DriveLiveHttpTest {
    @Test fun listsAppDataFolderWhenExplicitlyEnabled() {
        if (!liveDriveEnabled()) return
        val token = System.getenv("AXONORY_DRIVE_TOKEN").orEmpty()
        KtorDriveHttp().use { http ->
            val listed = http.execute(
                DriveRequest(
                    "$DRIVE_API/files",
                    mapOf(
                        "spaces" to APP_DATA_SPACE,
                        "pageSize" to "1",
                        "fields" to "files(id,name)",
                    ),
                ),
                token,
                MAX_METADATA_BYTES,
            )
            assertNotNull(listed)
            assertEquals(200, listed.status)
            val generated = http.execute(
                DriveRequest(
                    "$DRIVE_API/files/generateIds",
                    mapOf("space" to APP_DATA_SPACE, "count" to "1", "fields" to "ids"),
                ),
                token,
                MAX_METADATA_BYTES,
            )
            assertNotNull(generated)
            assertEquals(200, generated.status)
            assertTrue(generated.body.decodeToString().contains("ids"))
        }
    }

    @Test fun roundTripsOneTestNoteWhenExplicitlyEnabled() {
        if (!liveDriveEnabled()) return
        val token = System.getenv("AXONORY_DRIVE_TOKEN").orEmpty()
        val clientId = System.getenv("AXONORY_DRIVE_CLIENT_ID").orEmpty().ifBlank { DEFAULT_ANDROID_OAUTH_CLIENT_ID }
        KtorDriveHttp().use { http ->
            val auth = DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, DriveAccessTokenSource { token }, http)
            val grant = auth.grant(false)
            assertNotNull(grant)
            val binding = com.ifyou.axonory.sync.SyncBinding(AXONORY_GOOGLE_PROJECT, grant.account, "stage1test", "plain")
            val result = DriveNoteRoundTrip(binding, http, auth).run("axonory-live-round-trip".encodeToByteArray())
            assertEquals(DriveRoundTripStatus.OK, result.status)
        }
    }
}

private fun liveDriveEnabled(): Boolean {
    if (!System.getenv("CI").isNullOrBlank()) return false
    if (System.getenv("AXONORY_DRIVE_LIVE") != "1") return false
    return !System.getenv("AXONORY_DRIVE_TOKEN").isNullOrBlank()
}
