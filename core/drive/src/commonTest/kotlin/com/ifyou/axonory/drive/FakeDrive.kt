package com.ifyou.axonory.drive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal fun reply(json: String, status: Int = 200) = DriveResponse(status, json.encodeToByteArray())

/** Physical files, one entry per page, independent feeds per grant. Only the server interprets tokens. */
internal class FakeDrive : DriveHttp {
    class File(val id: String, val name: String, val bytes: ByteArray) {
        fun metadata() = """{"id":"$id","name":"$name","size":"${bytes.size}","trashed":false}"""
    }

    private val spaces = mutableMapOf<String, MutableList<File>>()
    private var allocated = 0
    var lostReply = false
    var interrupt = false
    var uploads = 0
    var afterStart: (() -> Unit)? = null
    var hideListing = false

    fun files(account: String = "alice") = spaces.getOrPut(account) { mutableListOf() }

    override fun execute(request: DriveRequest, bearer: String, maxBytes: Int): DriveResponse? {
        val files = files(bearer)
        val query = request.query
        val path = request.url.substringAfter("/drive/v3/")
        if (request.method == "POST") return create(request, files)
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
                val file = files.find { path == "files/${it.id}" } ?: return reply("{}", 404)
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
        val exact = query["q"]?.substringAfter("name = '", "")?.dropLast(1).orEmpty()
        val candidates = files.filter { changes || (!hideListing && (exact.isEmpty() || it.name == exact)) }
        val index = token?.substringAfter("=")?.toInt() ?: 0
        val entry = candidates.getOrNull(index)?.let {
            if (changes) """{"removed":false,"fileId":"${it.id}","file":${it.metadata()}}""" else it.metadata()
        }.orEmpty()
        val next = when {
            index + 1 < candidates.size -> ""","nextPageToken":"${path.first()}/+=${index + 1}""""
            changes -> ""","newStartPageToken":"c/+=${files.size}""""
            else -> ""
        }
        return reply("""{"$path":[$entry]$next}""")
    }

    private fun create(request: DriveRequest, files: MutableList<File>): DriveResponse? {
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
        if (files.any { it.id == id }) return reply("{}", 409)
        if (interrupt) return null
        val end = bytes.size - "\r\n--$boundary--\r\n".length
        files += File(id, metadata.getValue("name").jsonPrimitive.content, bytes.copyOfRange(header.length, end))
        return if (lostReply) null else reply("""{"id":"$id"}""")
    }
}
