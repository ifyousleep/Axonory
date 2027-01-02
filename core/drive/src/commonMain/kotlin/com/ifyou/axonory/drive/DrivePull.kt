package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncCheckpoint
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncKnownHistory
import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.SyncScanBudget
import com.ifyou.axonory.sync.SyncScanStep
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class DrivePull(val applied: Map<String, SyncObject>, val checkpoint: SyncCheckpoint)

/** Runs a scan to its end and adds its objects to [applied], which holds every object in memory. */
internal fun DriveTransport.pull(
    after: SyncCheckpoint?,
    known: SyncKnownHistory,
    applied: Map<String, SyncObject>,
    budget: SyncScanBudget,
): DrivePull {
    var step = scanStep(after, known, budget)
    while (step is SyncScanStep.Portion) step = scanStep(after, known, budget)
    val done = step as SyncScanStep.Complete
    val next = applied.toMutableMap()
    var cursor: String? = null
    while (true) {
        val batch = readStagedBatch(done.scanId, cursor, budget)
        if (batch.isEmpty()) break
        for (item in batch) {
            val existing = next[item.id]
            if (existing != null && !existing.matches(item)) fail(SyncFailure.COLLISION)
            next[item.id] = item
            cursor = item.id
        }
    }
    acknowledgeScan(done.scanId, done.checkpoint, SyncKnownHistory.of(binding, next.values))
    return DrivePull(next, done.checkpoint)
}

/** Everything that the binding of this transport has now, from a full scan that starts anew. */
internal fun DriveTransport.pullAll(): Collection<SyncObject> =
    pull(after = null, SyncKnownHistory.of(binding, emptyList()), emptyMap(), SyncScanBudget()).applied.values

internal class DriveNamedFile(val id: String, val name: String)

/** Files whose name starts with [prefix]. A name is a hint for finding an object and proves nothing. */
internal fun DriveSession.filesNamed(prefix: String): List<DriveNamedFile> {
    val found = mutableListOf<DriveNamedFile>()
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
        val page = send(DriveRequest("$DRIVE_API/files", query)).json()
        val files = page["files"] as? JsonArray ?: JsonArray(emptyList())
        for (item in files) {
            val obj = item as? JsonObject ?: continue
            val name = obj.string("name") ?: continue
            val id = obj.string("id") ?: continue
            if (name.startsWith(prefix) && opaque.matches(id)) found += DriveNamedFile(id, name)
        }
        val next = (page["nextPageToken"] as? JsonPrimitive)?.takeIf { token -> token.isString }?.content
        if (next.isNullOrBlank()) return found
        if (!seen.add(next)) fail(SyncFailure.INCOMPLETE)
        pageToken = next
    }
    fail(SyncFailure.LIMIT)
}

/** A missing object is gone as wanted, but it is not counted: the other device may have deleted it. */
internal fun DriveSession.delete(files: Collection<DriveNamedFile>): Int = files.count { file ->
    sendUnlessMissing(DriveRequest("$DRIVE_API/files/${file.id}", emptyMap(), method = "DELETE")) != null
}
