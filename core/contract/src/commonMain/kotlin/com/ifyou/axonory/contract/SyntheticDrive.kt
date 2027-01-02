package com.ifyou.axonory.contract

import com.ifyou.axonory.drive.APP_DATA_SCOPE
import com.ifyou.axonory.drive.DRIVE_ABOUT_ENDPOINT
import com.ifyou.axonory.drive.DriveHttp
import com.ifyou.axonory.drive.DriveRequest
import com.ifyou.axonory.drive.DriveResponse
import com.ifyou.axonory.drive.GOOGLE_TOKENINFO_ENDPOINT
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
enum class SyntheticFault { LOST_REQUEST, LOST_REPLY }

/** Drive with one folder per account and the faults that a network has. Only names that start with [prefix] may be uploaded. */
@HiddenFromObjC
class SyntheticDrive(private val prefix: String) : DriveHttp {
    class Stored(val id: String, val name: String, val bytes: ByteArray) {
        fun meta() = """{"id":"$id","name":"$name","size":"${bytes.size}","trashed":false}"""
    }

    private val spaces = mutableMapOf<String, MutableList<Stored>>()
    private var nextId = 0
    val expiredTokens = mutableSetOf<String>()
    val forbiddenIds = mutableSetOf<String>()
    val createdNames = mutableListOf<String>()
    var uploads = 0
    var generateIdCalls = 0
    var hideListing = false
    var loseNextPostAndRead = false
    private var failReadCount = 0
    var requests = 0

    /** Asked before every request. */
    var fault: ((DriveRequest) -> SyntheticFault?)? = null

    var onPostBeforeCommit: (() -> Unit)? = null

    fun filesFor(account: String) = spaces.getOrPut(account) { mutableListOf() }

    fun seed(id: String, name: String, bytes: ByteArray, account: String) {
        filesFor(account) += Stored(id, name, bytes.copyOf())
    }

    private fun json(body: String, status: Int = 200) = DriveResponse(status, body.encodeToByteArray())

    override fun execute(request: DriveRequest, bearer: String, maxBytes: Int): DriveResponse? {
        requests++
        val fault = fault?.invoke(request)
        if (fault == SyntheticFault.LOST_REQUEST) return null
        val reply = answer(request, bearer)
        return if (fault == SyntheticFault.LOST_REPLY) null else reply
    }

    private fun answer(request: DriveRequest, bearer: String): DriveResponse? {
        if (bearer in expiredTokens) return json("""{"error":"invalid_token"}""", 401)
        if (request.url == GOOGLE_TOKENINFO_ENDPOINT) return json("""{"aud":"client","scope":"$APP_DATA_SCOPE"}""")
        if (request.url == DRIVE_ABOUT_ENDPOINT) {
            val perm = if (bearer == "bob") "perm-2" else "perm-1"
            return json("""{"user":{"permissionId":"$perm"}}""")
        }
        val mapped = if (bearer == "alice-fresh") "alice" else bearer
        val files = filesFor(mapped)
        val path = request.url.substringAfter("/drive/v3/")
        if (request.method == "POST") {
            return handleUpload(request, bearer, files)
        }
        if (request.method == "DELETE") {
            val id = path.removePrefix("files/")
            if (id in forbiddenIds) error("must not delete forbidden object $id")
            files.removeAll { it.id == id }
            return DriveResponse(204, ByteArray(0))
        }
        return when (path) {
            "files/generateIds" -> {
                generateIdCalls++
                json("""{"ids":["f${++nextId}"]}""")
            }

            "changes/startPageToken" -> json("""{"startPageToken":"c/+=${files.size}"}""")

            "files" -> {
                val q = request.query["q"].orEmpty()
                val exact = if ("name = '" in q) q.substringAfter("name = '").dropLast(1) else ""
                val matched = when {
                    hideListing -> emptyList()
                    exact.isEmpty() -> files
                    else -> files.filter { it.name == exact }
                }
                json("""{"files":[${matched.joinToString(",") { it.meta() }}]}""")
            }

            "changes" -> {
                val entries = files.joinToString(",") { """{"removed":false,"fileId":"${it.id}","file":${it.meta()}}""" }
                json("""{"changes":[$entries],"newStartPageToken":"c/+=${files.size}"}""")
            }

            else -> handleRead(request, path, files)
        }
    }

    private fun handleUpload(request: DriveRequest, bearer: String, files: MutableList<Stored>): DriveResponse? {
        val boundary = checkNotNull(request.contentType).substringAfter("multipart/related; boundary=")
        val raw = checkNotNull(request.body)
        val header = raw.decodeToString().substringBefore("application/octet-stream\r\n\r\n") + "application/octet-stream\r\n\r\n"
        val id = Regex(""""id":"([^"]+)"""").find(header)?.groupValues?.get(1).orEmpty()
        val name = Regex(""""name":"([^"]+)"""").find(header)?.groupValues?.get(1).orEmpty()
        check(name.startsWith(prefix)) { "unexpected upload name: $name" }
        createdNames += name
        onPostBeforeCommit?.also { onPostBeforeCommit = null }?.invoke()
        if (bearer in expiredTokens) return json("""{"error":"invalid_token"}""", 401)
        uploads++
        if (files.any { it.id == id }) return json("{}", 409)
        val end = raw.size - "\r\n--$boundary--\r\n".length
        files += Stored(id, name, raw.copyOfRange(header.length, end))
        if (loseNextPostAndRead) {
            loseNextPostAndRead = false
            failReadCount = 3
            return null
        }
        return json("""{"id":"$id"}""")
    }

    private fun handleRead(request: DriveRequest, path: String, files: List<Stored>): DriveResponse? {
        val id = path.removePrefix("files/")
        if (id in forbiddenIds) error("must not read forbidden object $id")
        if (failReadCount > 0) {
            failReadCount--
            return null
        }
        val file = files.firstOrNull { it.id == id } ?: return json("{}", 404)
        return if (request.query["alt"] == "media") DriveResponse(200, file.bytes) else json(file.meta())
    }
}
