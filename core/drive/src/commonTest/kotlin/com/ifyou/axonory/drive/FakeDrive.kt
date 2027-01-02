package com.ifyou.axonory.drive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal fun reply(json: String, status: Int = 200) = DriveResponse(status, json.encodeToByteArray())

/** Physical files, configurable page size, independent feeds per grant. Only the server interprets tokens. */
internal class FakeDrive : DriveHttp {
    class File(val id: String, val name: String, val bytes: ByteArray, val trashed: Boolean = false) {
        fun metadata() = """{"id":"$id","name":"$name","size":"${bytes.size}","trashed":$trashed}"""
    }

    private class Space {
        val files = mutableListOf<File>()
        val byId = mutableMapOf<String, File>()

        fun add(file: File) {
            files += file
            byId[file.id] = file
        }

        fun find(id: String): File? {
            if (byId.size != files.size) {
                byId.clear()
                files.forEach { byId[it.id] = it }
            }
            return byId[id]
        }

        fun replace(id: String, replacement: File) {
            val index = files.indexOfFirst { it.id == id }
            if (index >= 0) {
                files[index] = replacement
                byId[id] = replacement
            }
        }

        fun remove(id: String) {
            val index = files.indexOfFirst { it.id == id }
            if (index >= 0) {
                files.removeAt(index)
                byId.remove(id)
            }
        }
    }

    private val spaces = mutableMapOf<String, Space>()
    private var allocated = 0
    var pageSize: Int = 1
    var lostReply = false
    var interrupt = false
    var uploads = 0
    var afterStart: (() -> Unit)? = null
    var hideListing = false
    var interceptor: ((DriveRequest, String) -> DriveResponse?)? = null

    private fun space(account: String) = spaces.getOrPut(account) { Space() }

    fun files(account: String = "alice"): MutableList<File> = space(account).files

    fun seedFile(id: String, name: String, bytes: ByteArray, account: String = "alice", trashed: Boolean = false) {
        space(account).add(File(id, name, bytes, trashed))
    }

    fun replaceFile(id: String, name: String, bytes: ByteArray, account: String = "alice", trashed: Boolean = false) {
        space(account).replace(id, File(id, name, bytes, trashed))
    }

    fun removeFile(id: String, account: String = "alice") {
        space(account).remove(id)
    }

    override fun execute(request: DriveRequest, bearer: String, maxBytes: Int): DriveResponse? {
        interceptor?.invoke(request, bearer)?.let { return it }
        val space = space(bearer)
        val files = space.files
        val query = request.query
        val path = request.url.substringAfter("/drive/v3/")
        if (request.method == "POST") return create(request, space)
        if (request.method == "DELETE") {
            val id = path.removePrefix("files/")
            space.remove(id)
            return DriveResponse(204, ByteArray(0))
        }
        assertTrue(request.url.startsWith("https://www.googleapis.com/drive/v3/"))
        return when (path) {
            "files/generateIds" -> {
                assertEquals("appDataFolder", query["space"])
                reply("""{"ids":["f${++allocated}"]}""")
            }

            "changes/startPageToken" -> {
                val start = files.size
                afterStart?.also { afterStart = null }?.invoke()
                reply("""{"startPageToken":"c/+=$start"}""")
            }

            "files", "changes" -> list(path, query, files)

            else -> {
                val id = path.removePrefix("files/")
                val file = space.find(id) ?: return reply("{}", 404)
                if (query["alt"] == "media") DriveResponse(200, file.bytes) else reply(file.metadata())
            }
        }
    }

    private fun list(path: String, query: Map<String, String>, files: List<File>): DriveResponse {
        assertEquals("appDataFolder", query["spaces"])
        val changes = path == "changes"
        val token = query["pageToken"]
        if (changes) {
            assertEquals("true", query["includeRemoved"])
            if (token?.startsWith("c/+=") != true) return reply("{}", 410)
        }
        val q = query["q"].orEmpty()
        val exact = if ("name = '" in q) q.substringAfter("name = '").dropLast(1) else ""
        val candidates = when {
            changes -> files
            hideListing -> emptyList()
            exact.isEmpty() -> files.filterNot(File::trashed)
            else -> files.filter { !it.trashed && it.name == exact }
        }
        val index = token?.substringAfter("=")?.toInt() ?: 0
        val count = pageSize.coerceAtLeast(1)
        val end = (index + count).coerceAtMost(candidates.size)
        val slice = if (index < candidates.size) candidates.subList(index, end) else emptyList()
        val entries = slice.joinToString(",") { file ->
            if (changes) """{"removed":false,"fileId":"${file.id}","file":${file.metadata()}}""" else file.metadata()
        }
        val next = when {
            end < candidates.size -> ""","nextPageToken":"${path.first()}/+=$end""""
            changes -> ""","newStartPageToken":"c/+=${files.size}""""
            else -> ""
        }
        return reply("""{"$path":[$entries]$next}""")
    }

    private fun create(request: DriveRequest, space: Space): DriveResponse? {
        uploads++
        assertEquals("https://www.googleapis.com/upload/drive/v3/files", request.url)
        assertEquals("multipart", request.query["uploadType"])
        val boundary = checkNotNull(request.contentType).substringAfter("multipart/related; boundary=")
        val bytes = checkNotNull(request.body)
        val header = bytes.decodeToString().substringBefore("application/octet-stream\r\n\r\n") + "application/octet-stream\r\n\r\n"
        assertTrue(header.startsWith("--$boundary\r\n"))
        val metadata = Json.parseToJsonElement(header.substringAfter("\r\n\r\n").substringBefore("\r\n")).jsonObject
        assertEquals("""["appDataFolder"]""", metadata.getValue("parents").toString())
        val id = metadata.getValue("id").jsonPrimitive.content
        if (space.find(id) != null) return reply("{}", 409)
        if (interrupt) return null
        val end = bytes.size - "\r\n--$boundary--\r\n".length
        space.add(File(id, metadata.getValue("name").jsonPrimitive.content, bytes.copyOfRange(header.length, end)))
        return if (lostReply) null else reply("""{"id":"$id"}""")
    }
}
