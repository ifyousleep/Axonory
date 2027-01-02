package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.TransportException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class DriveRoundTripStatus { OK, AUTHORIZATION, FAILED }

class DriveRoundTripResult(val status: DriveRoundTripStatus, val detail: String = "")

/**
 * Uploads one unencrypted Stage 1 test object to appDataFolder and reads the same bytes back.
 * Names use the `ax1p.` prefix. This does not open or write a vault.
 * The uploaded object is deleted afterwards, including after a failed read-back.
 */
class DriveNoteRoundTrip(
    binding: SyncBinding,
    http: DriveHttp,
    authorization: DriveAuthorization,
    waitMillis: (Long) -> Unit = ::blockingWait,
) {
    private val session = DriveSession(binding, http, authorization, waitMillis)
    private val prefix = "ax1p.${binding.vault}.${binding.incarnation}."

    fun run(note: ByteArray): DriveRoundTripResult {
        var physicalId: String? = null
        return try {
            session.verifyGrant()
            val logicalId = opaqueId("rt")
            val name = prefix + logicalId
            physicalId = allocateId()
            session.send(buildUploadRequest(physicalId, name, note), create = true)
            val read = downloadNamed(name) ?: return DriveRoundTripResult(DriveRoundTripStatus.FAILED, "missing")
            if (!read.contentEquals(note)) {
                DriveRoundTripResult(DriveRoundTripStatus.FAILED, "mismatch")
            } else {
                DriveRoundTripResult(DriveRoundTripStatus.OK, logicalId)
            }
        } catch (error: TransportException) {
            val status = if (error.failure == SyncFailure.AUTHORIZATION) {
                DriveRoundTripStatus.AUTHORIZATION
            } else {
                DriveRoundTripStatus.FAILED
            }
            DriveRoundTripResult(status, error.failure.name)
        } finally {
            physicalId?.let(::deleteQuietly)
        }
    }

    private fun allocateId(): String {
        val ids = session.send(
            DriveRequest(
                "$DRIVE_API/files/generateIds",
                mapOf(
                    "space" to APP_DATA_SPACE,
                    "count" to "1",
                    "fields" to "ids",
                ),
            ),
        )
            .json()["ids"] as? JsonArray
        val id = (ids?.singleOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid()
        if (!opaque.matches(id)) invalid()
        return id
    }

    private fun downloadNamed(name: String): ByteArray? {
        val page = session.send(
            DriveRequest(
                "$DRIVE_API/files",
                mapOf(
                    "q" to "trashed = false and name = '$name'",
                    "spaces" to APP_DATA_SPACE,
                    "pageSize" to "10",
                    "fields" to "files(id,name,size,trashed)",
                ),
            ),
        ).json()
        val files = page["files"] as? JsonArray ?: return null
        val match = files.mapNotNull { it as? JsonObject }.firstOrNull { it.string("name") == name } ?: return null
        val id = match.string("id") ?: return null
        return session.send(DriveRequest("$DRIVE_API/files/$id", mapOf("alt" to "media")), MAX_OBJECT)
    }

    private fun deleteQuietly(id: String) {
        try {
            session.send(DriveRequest("$DRIVE_API/files/$id", emptyMap(), method = "DELETE"))
        } catch (_: TransportException) {
            // Cleanup is best effort. The round-trip result stays the original outcome.
        }
    }
}
