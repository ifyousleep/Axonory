package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncCheckpoint
import com.ifyou.axonory.sync.SyncDigest
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncKnownHistory
import com.ifyou.axonory.sync.TransportException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random

internal const val DRIVE_API = "https://www.googleapis.com/drive/v3"
internal const val APP_DATA_SPACE = "appDataFolder"
internal const val MAX_OBJECT = 5 * 1024 * 1024
internal const val MAX_METADATA_BYTES = 256 * 1024
internal const val FILE_FIELDS = "id,name,size,trashed"
internal val opaque = Regex("[A-Za-z0-9_-]{1,128}")

internal data class ParsedCheckpoint(val cursor: String, val catalogGeneration: String)

internal data class ParsedDrivePage(val entries: List<DrivePendingEntry>, val nextPageToken: String?, val newStartPageToken: String?)

internal fun parseCheckpoint(
    binding: SyncBinding,
    after: SyncCheckpoint,
    expectedNamespace: DriveObjectNamespace = DriveObjectNamespace.ENCRYPTED,
): ParsedCheckpoint {
    if (after.binding != binding || after.token.isBlank()) fail(SyncFailure.RESET)
    val state = try {
        after.token.encodeToByteArray().json()
    } catch (_: TransportException) {
        fail(SyncFailure.RESET)
    }
    if (state["v"] != JsonPrimitive(2)) fail(SyncFailure.RESET)
    val ns = state.string("ns") ?: DriveObjectNamespace.ENCRYPTED.prefix
    if (ns != expectedNamespace.prefix) fail(SyncFailure.RESET)
    val cursor = state.string("cursor") ?: fail(SyncFailure.RESET)
    val catalog = state.string("catalog")?.takeIf(opaque::matches) ?: fail(SyncFailure.RESET)
    return ParsedCheckpoint(cursor, catalogGeneration = catalog)
}

internal fun encodeV2Checkpoint(
    binding: SyncBinding,
    cursor: String,
    catalogGeneration: String,
    namespace: DriveObjectNamespace = DriveObjectNamespace.ENCRYPTED,
): SyncCheckpoint {
    if (!opaque.matches(catalogGeneration)) invalid()
    val fields = buildMap<String, JsonPrimitive> {
        put("v", JsonPrimitive(2))
        put("cursor", JsonPrimitive(cursor))
        put("catalog", JsonPrimitive(catalogGeneration))
        if (namespace != DriveObjectNamespace.ENCRYPTED) {
            put("ns", JsonPrimitive(namespace.prefix))
        }
    }
    return SyncCheckpoint(binding, JsonObject(fields).toString())
}

internal fun parseInventoryPage(page: JsonObject, exactName: String? = null): ParsedDrivePage {
    if (page.flag("incompleteSearch")) fail(SyncFailure.INCOMPLETE)
    if ("newStartPageToken" in page) invalid()
    val raw = page["files"] as? JsonArray ?: fail(SyncFailure.INCOMPLETE)
    val entries = raw.map { element ->
        val file = element as? JsonObject ?: invalid()
        val id = file.string("id") ?: invalid()
        val name = file.string("name") ?: invalid()
        if (exactName != null && exactName != name) invalid()
        DrivePendingEntry(id, name, file.string("size")?.toLongOrNull(), file.flag("trashed"), isChange = false)
    }
    return ParsedDrivePage(entries, page.string("nextPageToken"), newStartPageToken = null)
}

internal fun parseChangesPage(page: JsonObject): ParsedDrivePage {
    if (page.flag("incompleteSearch")) fail(SyncFailure.INCOMPLETE)
    val raw = page["changes"] as? JsonArray ?: fail(SyncFailure.INCOMPLETE)
    val next = page.string("nextPageToken")
    val end = page.string("newStartPageToken")
    if (next != null && end != null) invalid()
    if (next == null && end == null) fail(SyncFailure.INCOMPLETE)
    val entries = raw.map { element ->
        val change = element as? JsonObject ?: invalid()
        if (change.flag("removed")) fail(SyncFailure.RESET)
        val file = change["file"] as? JsonObject ?: invalid()
        val id = file.string("id") ?: invalid()
        if (id != change.string("fileId")) invalid()
        val name = file.string("name") ?: invalid()
        DrivePendingEntry(id, name, file.string("size")?.toLongOrNull(), file.flag("trashed"), isChange = true)
    }
    return ParsedDrivePage(entries, next, end)
}

internal fun buildUploadRequest(id: String, name: String, bytes: ByteArray): DriveRequest {
    // All interpolated identifiers are restricted to the opaque alphabet and dots.
    val metadata = """{"id":"$id","name":"$name","parents":["appDataFolder"],"mimeType":"application/octet-stream"}"""
    val boundary = "axonory-${Random.nextLong()}-${Random.nextLong()}"
    val header = listOf(
        "--$boundary",
        "Content-Type: application/json; charset=UTF-8",
        "",
        metadata,
        "--$boundary",
        "Content-Type: application/octet-stream",
        "",
        "",
    ).joinToString("\r\n")
    return DriveRequest(
        "https://www.googleapis.com/upload/drive/v3/files",
        mapOf("uploadType" to "multipart", "fields" to "id"),
        header.encodeToByteArray() + bytes + "\r\n--$boundary--\r\n".encodeToByteArray(),
        "multipart/related; boundary=$boundary",
    )
}

internal fun opaqueId(prefix: String): String {
    val high = Random.nextLong().toULong().toString(16)
    val low = Random.nextLong().toULong().toString(16)
    return "${prefix}_${high}_$low"
}

/** Order-independent, O(1)-RAM multiset fingerprint over opaque logical IDs and digests. */
internal fun computeKnownFingerprint(binding: SyncBinding, known: SyncKnownHistory): String {
    if (known.binding != binding) fail(SyncFailure.RESET)
    val acc = IntArray(8)
    var count = 0
    known.forEachId { id ->
        if (!opaque.matches(id)) invalid()
        val digest = known.digestOf(id) ?: fail(SyncFailure.INCOMPLETE)
        val entryHex = SyncDigest.of("$id:${digest.size}:${digest.sha256}".encodeToByteArray()).sha256
        for (word in 0 until acc.size) {
            val start = word * 8
            acc[word] += entryHex.substring(start, start + 8).hexToInt()
        }
        count++
    }
    return "$count:" + acc.joinToString("") { it.toHexString() }
}
