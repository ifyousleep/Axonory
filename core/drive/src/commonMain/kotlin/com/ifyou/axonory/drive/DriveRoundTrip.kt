package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.TransportException

enum class DriveRoundTripStatus { OK, AUTHORIZATION, FAILED }

class DriveRoundTripResult(val status: DriveRoundTripStatus, val detail: String = "")

/**
 * Uploads one unencrypted Stage 1 test object to appDataFolder via [DriveTransport] in the
 * isolated [DriveObjectNamespace.STAGE1_PLAINTEXT] (`ax1p.`) namespace and verifies exact read-back.
 * This does not open or write a vault. The uploaded object is deleted afterwards, including on failure.
 */
class DriveNoteRoundTrip(
    private val binding: SyncBinding,
    http: DriveHttp,
    authorization: DriveAuthorization,
    wait: DriveWait = blockingWait,
) {
    private val session = DriveSession(binding, http, authorization, wait)
    private val transport = DriveTransport(
        binding = binding,
        http = http,
        authorization = authorization,
        wait = wait,
        namespace = DriveObjectNamespace.STAGE1_PLAINTEXT,
    )

    fun run(note: ByteArray): DriveRoundTripResult {
        var physicalId: String? = null
        return try {
            val logicalId = opaqueId("rt")
            val publication = transport.prepare(SyncObject(binding, logicalId, note))
            physicalId = publication.allocation
            transport.publish(publication)
            DriveRoundTripResult(DriveRoundTripStatus.OK, logicalId)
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

    private fun deleteQuietly(id: String) {
        try {
            session.send(DriveRequest("$DRIVE_API/files/$id", emptyMap(), method = "DELETE"))
        } catch (_: TransportException) {
            // Cleanup is best effort. The round-trip result stays the original outcome.
        }
    }
}
