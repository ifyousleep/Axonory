package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.Publication
import com.ifyou.axonory.sync.SyncBatch
import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncCheckpoint
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.SyncTransport
import com.ifyou.axonory.sync.TransportException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.native.HiddenFromObjC
import kotlin.random.Random

private const val API = "https://www.googleapis.com/drive/v3"
private const val SPACE = "appDataFolder"
private const val MAX_OBJECT = 5 * 1024 * 1024
private const val FILE_FIELDS = "id,name,size,trashed"
private val opaque = Regex("[A-Za-z0-9_-]{1,128}")

/** Experimental small-object transport. Names are discovery hints, never authenticated identities. */
@HiddenFromObjC
class DriveTransport(override val binding: SyncBinding, http: DriveHttp, authorization: DriveAuthorization, waitMillis: (Long) -> Unit) :
    SyncTransport {
    private val session = DriveSession(binding, http, authorization, waitMillis)
    private val prefix = "ax1.${binding.vault}.${binding.incarnation}."

    init {
        require(opaque.matches(binding.vault) && opaque.matches(binding.incarnation))
    }

    private fun validate(item: SyncObject) {
        if (item.binding != binding) fail(SyncFailure.RESET)
        if (!opaque.matches(item.id)) invalid()
        if (item.size > MAX_OBJECT) fail(SyncFailure.LIMIT)
    }

    override fun prepare(item: SyncObject): Publication {
        validate(item)
        val query = mapOf("space" to SPACE, "count" to "1", "fields" to "ids")
        val ids = session.send(DriveRequest("$API/files/generateIds", query)).json()["ids"] as? JsonArray
        val id = (ids?.singleOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid()
        if (!opaque.matches(id)) invalid()
        return Publication(item, id)
    }

    override fun publish(publication: Publication) {
        val item = publication.item
        validate(item)
        val id = publication.allocation
        if (!opaque.matches(id)) invalid()
        val name = prefix + item.id
        // Search all copies, including those from independent allocations. Names are not unique.
        val copies = Scan().inventory(name)
        if (copies.any { !it.matches(item) }) fail(SyncFailure.COLLISION)
        if (copies.isNotEmpty()) return
        try {
            session.send(upload(id, name, item.bytes()), create = true)
        } catch (error: TransportException) {
            if (error.failure != SyncFailure.UNKNOWN_PUBLICATION) throw error
        }
        // A 409 or lost response might refer to a different object. Verify both name and bytes.
        val metadata = try {
            session.send(DriveRequest("$API/files/$id", mapOf("fields" to FILE_FIELDS))).json()
        } catch (error: TransportException) {
            if (error.failure == SyncFailure.RESET) fail(SyncFailure.UNKNOWN_PUBLICATION)
            throw error
        }
        if (metadata.string("id") != id || metadata.string("name") != name) fail(SyncFailure.COLLISION)
        if (!download(metadata).matches(item)) fail(SyncFailure.COLLISION)
    }

    override fun read(after: SyncCheckpoint?, known: Collection<SyncObject>): SyncBatch {
        if (after != null && (after.binding != binding || after.token.isBlank())) fail(SyncFailure.RESET)
        known.forEach(::validate)
        val scan = Scan()
        val start = after?.let(scan::resume) ?: session.send(
            DriveRequest("$API/changes/startPageToken", mapOf("fields" to "startPageToken")),
        ).json().string("startPageToken") ?: invalid()
        if (after == null) scan.inventory()
        val end = scan.catchUp(start)
        for (item in known) {
            val found = scan.objects[item.id]
            if (found == null && after == null) fail(SyncFailure.INCOMPLETE)
            if (found != null && !found.matches(item)) fail(SyncFailure.COLLISION)
        }
        return SyncBatch(scan.objects.values.toList(), scan.checkpoint(end))
    }

    private fun download(file: JsonObject): SyncObject {
        if (file.flag("trashed")) fail(SyncFailure.RESET)
        val id = file.string("id")?.takeIf(opaque::matches) ?: invalid()
        val key = file.string("name")?.removePrefix(prefix)?.takeIf(opaque::matches) ?: invalid()
        val size = file.string("size")?.toLongOrNull() ?: invalid()
        if (size !in 0L..MAX_OBJECT.toLong()) fail(SyncFailure.LIMIT)
        val bytes = session.send(DriveRequest("$API/files/$id", mapOf("alt" to "media")), MAX_OBJECT)
        if (bytes.size.toLong() != size) fail(SyncFailure.INCOMPLETE)
        return SyncObject(binding, key, bytes)
    }

    private inner class Scan {
        val objects = mutableMapOf<String, SyncObject>()
        private var remaining = 32 * 1024 * 1024
        private var downloads = 0
        private val names = mutableMapOf<String, String>()

        // Carry physical identities across clients and empty pages. A bare feed token cannot prove prior membership.
        fun resume(after: SyncCheckpoint): String {
            val state = try {
                after.token.encodeToByteArray().json()
            } catch (_: TransportException) {
                fail(SyncFailure.RESET)
            }
            val files = state["files"] as? JsonObject ?: fail(SyncFailure.RESET)
            for (id in files.keys) {
                val name = files.string(id) ?: fail(SyncFailure.RESET)
                if (!opaque.matches(id) || !name.startsWith(prefix)) fail(SyncFailure.RESET)
                names[id] = name
            }
            return state.string("cursor") ?: fail(SyncFailure.RESET)
        }

        fun checkpoint(cursor: String): SyncCheckpoint {
            val scoped = names.filterValues { it.startsWith(prefix) }
            if (scoped.size > 512) fail(SyncFailure.LIMIT)
            val files = JsonObject(scoped.mapValues { JsonPrimitive(it.value) })
            val state = JsonObject(mapOf("cursor" to JsonPrimitive(cursor), "files" to files))
            return SyncCheckpoint(binding, state.toString())
        }

        private fun stage(file: JsonObject, exact: String? = null, change: Boolean = false) {
            val id = file.string("id") ?: invalid()
            val name = file.string("name") ?: invalid()
            if (exact != null && exact != name) invalid()
            // Check before filtering. The feed exposes only the current name, never the old one.
            val previous = names.put(id, name)
            if (previous != null && previous != name) fail(SyncFailure.RESET)
            if (!name.startsWith(prefix)) {
                if (change && previous == null) fail(SyncFailure.RESET)
                return
            }
            if (++downloads > 512) fail(SyncFailure.LIMIT)
            val item = download(file)
            remaining -= item.size
            if (remaining < 0) fail(SyncFailure.LIMIT)
            if (!objects.getOrPut(item.id) { item }.matches(item)) fail(SyncFailure.COLLISION)
        }

        fun inventory(exact: String? = null): Collection<SyncObject> {
            val query = if (exact == null) "trashed = false" else "trashed = false and name = '$exact'"
            pages("files", mapOf("q" to query, "fields" to "nextPageToken,incompleteSearch,files($FILE_FIELDS)"), null) {
                stage(it, exact)
            }
            return objects.values
        }

        fun catchUp(start: String): String {
            val fields = "nextPageToken,newStartPageToken,changes(removed,fileId,file($FILE_FIELDS))"
            return pages("changes", mapOf("fields" to fields, "includeRemoved" to "true"), start) {
                if (it.flag("removed")) fail(SyncFailure.RESET)
                val file = it["file"] as? JsonObject ?: invalid()
                if (file.string("id") != it.string("fileId")) invalid()
                stage(file, change = true)
            }.string("newStartPageToken") ?: fail(SyncFailure.INCOMPLETE)
        }

        private fun pages(path: String, options: Map<String, String>, start: String?, consume: (JsonObject) -> Unit): JsonObject {
            val seen = mutableSetOf<String>()
            val query = options.toMutableMap()
            query["spaces"] = SPACE
            query["pageSize"] = "100"
            var token = start
            repeat(128) { _ ->
                token?.let {
                    if (!seen.add(it)) fail(SyncFailure.INCOMPLETE)
                    query["pageToken"] = it
                }
                val page = session.send(DriveRequest("$API/$path", query.toMap())).json()
                if (page.flag("incompleteSearch")) fail(SyncFailure.INCOMPLETE)
                val entries = page[path] as? JsonArray ?: fail(SyncFailure.INCOMPLETE)
                entries.forEach { consume(it as? JsonObject ?: invalid()) }
                token = page.string("nextPageToken") ?: return page
                if ("newStartPageToken" in page) invalid()
            }
            fail(SyncFailure.LIMIT)
        }
    }
}

private fun upload(id: String, name: String, bytes: ByteArray): DriveRequest {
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
