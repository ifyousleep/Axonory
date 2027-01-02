package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncDigest
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.TransportException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val STAGE1_MAGIC = "AXONORY-STAGE1-TEST"
private const val STAGE1_BODY = "synthetic-cross-device"

class Stage1TestNote(val platform: String, val timestamp: Long, val body: String)

fun encodeStage1TestNote(platform: String, timestamp: Long): ByteArray {
    val unsigned = unsignedStage1Note(platform, timestamp)
    return "$unsigned\nchecksum=${SyncDigest.of(unsigned.encodeToByteArray()).sha256}\n".encodeToByteArray()
}

fun decodeStage1TestNote(bytes: ByteArray): Stage1TestNote? {
    val text = bytes.decodeToString()
    val lines = text.trimEnd().lines()
    if (lines.size != 5 || lines[0] != STAGE1_MAGIC) return null
    val platform = lines[1].removePrefix("platform=").takeIf { lines[1].startsWith("platform=") } ?: return null
    val timestamp = lines[2].removePrefix("timestamp=").toLongOrNull() ?: return null
    val body = lines[3].removePrefix("body=").takeIf { lines[3].startsWith("body=") } ?: return null
    val checksum = lines[4].removePrefix("checksum=").takeIf { lines[4].startsWith("checksum=") } ?: return null
    val unsigned = unsignedStage1Note(platform, timestamp, body)
    if (SyncDigest.of(unsigned.encodeToByteArray()).sha256 != checksum) return null
    if (platform != "android" && platform != "macos") return null
    return Stage1TestNote(platform, timestamp, body)
}

/**
 * Cross-device Stage 1 helpers. Only synthetic `ax1p.` objects are written, listed or deleted.
 * Leave does not delete. Read picks the newest object from the other platform and checks the checksum.
 */
class DriveCrossDeviceNotes(
    binding: SyncBinding,
    http: DriveHttp,
    authorization: DriveAuthorization,
    waitMillis: (Long) -> Unit = ::blockingWait,
) {
    private val session = DriveSession(binding, http, authorization, waitMillis)
    private val prefix = "ax1p.${binding.vault}.${binding.incarnation}."

    fun leave(platform: String, timestamp: Long): DriveRoundTripResult = try {
        session.verifyGrant()
        val payload = encodeStage1TestNote(platform, timestamp)
        val name = prefix + opaqueId("xd")
        val physicalId = allocateId()
        session.send(buildUploadRequest(physicalId, name, payload), create = true)
        DriveRoundTripResult(DriveRoundTripStatus.OK, "$platform:$timestamp")
    } catch (error: TransportException) {
        failure(error)
    }

    fun readFromOther(localPlatform: String): DriveRoundTripResult = try {
        session.verifyGrant()
        val newest = listed()
            .mapNotNull { entry ->
                val bytes = unlessGone {
                    session.send(DriveRequest("$DRIVE_API/files/${entry.id}", mapOf("alt" to "media")), MAX_OBJECT)
                }
                bytes?.let(::decodeStage1TestNote)?.takeIf { it.platform != localPlatform }?.let { it to entry }
            }
            .maxByOrNull { it.first.timestamp }
            ?: return DriveRoundTripResult(DriveRoundTripStatus.FAILED, "none")
        DriveRoundTripResult(DriveRoundTripStatus.OK, "${newest.first.platform}:${newest.first.timestamp}")
    } catch (error: TransportException) {
        failure(error)
    }

    fun deleteAll(): DriveRoundTripResult = try {
        session.verifyGrant()
        val entries = listed()
        for (entry in entries) {
            unlessGone { session.send(DriveRequest("$DRIVE_API/files/${entry.id}", emptyMap(), method = "DELETE")) }
        }
        DriveRoundTripResult(DriveRoundTripStatus.OK, entries.size.toString())
    } catch (error: TransportException) {
        failure(error)
    }

    /**
     * Null when the object left the list in the meantime: the other device deleted it, or the reply to
     * our own delete was lost. A changed account also fails with RESET, so the grant is checked again.
     */
    private fun unlessGone(request: () -> ByteArray): ByteArray? = try {
        request()
    } catch (error: TransportException) {
        if (error.failure != SyncFailure.RESET) throw error
        session.verifyGrant()
        null
    }

    private fun allocateId(): String {
        val ids = session.send(
            DriveRequest(
                "$DRIVE_API/files/generateIds",
                mapOf("space" to APP_DATA_SPACE, "count" to "1", "fields" to "ids"),
            ),
        ).json()["ids"] as? JsonArray
        val id = (ids?.singleOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid()
        if (!opaque.matches(id)) invalid()
        return id
    }

    private fun listed(): List<ListedNote> {
        val found = mutableListOf<ListedNote>()
        var pageToken: String? = null
        val seen = mutableSetOf<String>()
        repeat(32) {
            val query = mutableMapOf(
                "spaces" to APP_DATA_SPACE,
                "pageSize" to "100",
                "fields" to "nextPageToken,files(id,name,trashed)",
                "q" to "trashed = false",
            )
            if (pageToken != null) query["pageToken"] = pageToken
            val page = session.send(DriveRequest("$DRIVE_API/files", query)).json()
            val files = page["files"] as? JsonArray ?: JsonArray(emptyList())
            for (item in files) {
                val obj = item as? JsonObject ?: continue
                val name = obj.string("name") ?: continue
                val id = obj.string("id") ?: continue
                if (name.startsWith(prefix) && opaque.matches(id)) found += ListedNote(id, name)
            }
            val next = (page["nextPageToken"] as? JsonPrimitive)?.takeIf { token -> token.isString }?.content
            if (next.isNullOrBlank()) return found
            if (!seen.add(next)) fail(SyncFailure.INCOMPLETE)
            pageToken = next
        }
        fail(SyncFailure.LIMIT)
    }

    private fun failure(error: TransportException): DriveRoundTripResult {
        val status = if (error.failure == SyncFailure.AUTHORIZATION) {
            DriveRoundTripStatus.AUTHORIZATION
        } else {
            DriveRoundTripStatus.FAILED
        }
        return DriveRoundTripResult(status, error.failure.name)
    }

    private class ListedNote(val id: String, val name: String)
}

private fun unsignedStage1Note(platform: String, timestamp: Long, body: String = STAGE1_BODY): String =
    """
    $STAGE1_MAGIC
    platform=$platform
    timestamp=$timestamp
    body=$body
    """.trimIndent()
