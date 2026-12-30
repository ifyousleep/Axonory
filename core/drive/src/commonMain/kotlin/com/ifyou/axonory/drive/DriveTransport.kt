package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.Publication
import com.ifyou.axonory.sync.ResumableSyncTransport
import com.ifyou.axonory.sync.SyncBatch
import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncCancellation
import com.ifyou.axonory.sync.SyncCheckpoint
import com.ifyou.axonory.sync.SyncDependencyExtractor
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncKnownHistory
import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.SyncScanBudget
import com.ifyou.axonory.sync.SyncScanStep
import com.ifyou.axonory.sync.TransportException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.native.HiddenFromObjC

/**
 * Experimental Drive v3 transport supporting both legacy single-shot [read] and bounded resumable [scanStep].
 * Names are discovery hints, never authenticated identities.
 */
@HiddenFromObjC
class DriveTransport(
    override val binding: SyncBinding,
    http: DriveHttp,
    authorization: DriveAuthorization,
    private val staging: DriveScanStaging,
    waitMillis: (Long) -> Unit,
) : ResumableSyncTransport {
    constructor(
        binding: SyncBinding,
        http: DriveHttp,
        authorization: DriveAuthorization,
        waitMillis: (Long) -> Unit,
    ) : this(binding, http, authorization, InMemoryDriveScanStaging(), waitMillis)

    private val session = DriveSession(binding, http, authorization, waitMillis)
    private val prefix = "ax1.${binding.vault}.${binding.incarnation}."
    private val scanner = DriveResumableScanner(binding, prefix, session, staging)

    init {
        require(opaque.matches(binding.vault) && opaque.matches(binding.incarnation))
    }

    override val isPublicationFrozen: Boolean
        get() = scanner.isPublicationFrozen()

    private fun validate(item: SyncObject) {
        if (item.binding != binding) fail(SyncFailure.RESET)
        if (!opaque.matches(item.id)) invalid()
        if (item.size > MAX_OBJECT) fail(SyncFailure.LIMIT)
    }

    override fun prepare(item: SyncObject): Publication {
        validate(item)
        scanner.ensurePublicationAllowed()
        val query = mapOf("space" to APP_DATA_SPACE, "count" to "1", "fields" to "ids")
        val ids = session.send(DriveRequest("$DRIVE_API/files/generateIds", query)).json()["ids"] as? JsonArray
        val id = (ids?.singleOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid()
        if (!opaque.matches(id)) invalid()
        return Publication(item, id)
    }

    override fun publish(publication: Publication) {
        val item = publication.item
        validate(item)
        val id = publication.allocation
        if (!opaque.matches(id)) invalid()
        scanner.ensurePublicationAllowed()
        val name = prefix + item.id
        // Stream all matching copies without holding every copy in memory. Names are not unique.
        if (SingleShotScan().verifyMatchingCopies(name, item)) return
        try {
            session.send(buildUploadRequest(id, name, item.bytes()), create = true)
        } catch (error: TransportException) {
            if (error.failure != SyncFailure.UNKNOWN_PUBLICATION) throw error
        }
        // A 409 or lost response might refer to a different object. Verify both name and bytes.
        val metadata = try {
            session.send(DriveRequest("$DRIVE_API/files/$id", mapOf("fields" to FILE_FIELDS))).json()
        } catch (error: TransportException) {
            if (error.failure == SyncFailure.RESET) fail(SyncFailure.UNKNOWN_PUBLICATION)
            throw error
        }
        val entry = DrivePendingEntry(
            physicalId = metadata.string("id") ?: invalid(),
            name = metadata.string("name") ?: invalid(),
            size = metadata.string("size")?.toLongOrNull(),
            trashed = metadata.flag("trashed"),
            isChange = false,
        )
        if (entry.physicalId != id || entry.name != name) fail(SyncFailure.COLLISION)
        if (!downloadEntry(entry).matches(item)) fail(SyncFailure.COLLISION)
    }

    override fun read(after: SyncCheckpoint?, known: Collection<SyncObject>): SyncBatch {
        if (after != null && (after.binding != binding || after.token.isBlank())) fail(SyncFailure.RESET)
        known.forEach(::validate)
        return try {
            val scan = SingleShotScan()
            val start = after?.let(scan::resume) ?: session.send(
                DriveRequest("$DRIVE_API/changes/startPageToken", mapOf("fields" to "startPageToken")),
            ).json().string("startPageToken") ?: invalid()
            if (after == null) scan.inventory()
            val end = scan.catchUp(start)
            for (item in known) {
                val found = scan.objects[item.id]
                if (found == null && after == null) fail(SyncFailure.INCOMPLETE)
                if (found != null && !found.matches(item)) fail(SyncFailure.COLLISION)
            }
            SyncBatch(scan.objects.values.toList(), scan.checkpoint(end))
        } catch (error: TransportException) {
            if (error.failure != SyncFailure.TRANSIENT && error.failure != SyncFailure.QUOTA) {
                staging.setFreezeReason(binding, error.failure)
            }
            throw error
        }
    }

    override fun scanStep(
        after: SyncCheckpoint?,
        known: SyncKnownHistory,
        budget: SyncScanBudget,
        dependencies: SyncDependencyExtractor,
        cancellation: SyncCancellation,
    ): SyncScanStep = scanner.scanStep(after, known, budget, dependencies, cancellation)

    override fun readStagedBatch(scanId: String, afterLogicalId: String?, budget: SyncScanBudget): List<SyncObject> =
        scanner.readStagedBatch(scanId, afterLogicalId, budget)

    override fun acknowledgeScan(scanId: String, checkpoint: SyncCheckpoint) = scanner.acknowledgeScan(scanId, checkpoint)

    override fun abortScan() = scanner.abortScan()

    private fun downloadEntry(entry: DrivePendingEntry): SyncObject {
        if (entry.trashed) fail(SyncFailure.RESET)
        val id = entry.physicalId.takeIf(opaque::matches) ?: invalid()
        val key = entry.name.removePrefix(prefix).takeIf(opaque::matches) ?: invalid()
        val size = entry.size ?: invalid()
        if (size !in 0L..MAX_OBJECT.toLong()) fail(SyncFailure.LIMIT)
        val bytes = session.send(DriveRequest("$DRIVE_API/files/$id", mapOf("alt" to "media")), MAX_OBJECT)
        if (bytes.size.toLong() != size) fail(SyncFailure.INCOMPLETE)
        return SyncObject(binding, key, bytes)
    }

    private inner class SingleShotScan {
        val objects = mutableMapOf<String, SyncObject>()
        private var remaining = LEGACY_MAX_BYTES
        private var downloads = 0
        private val names = mutableMapOf<String, String>()
        private var useConfirmedCatalog = false

        fun resume(after: SyncCheckpoint): String {
            val parsed = parseCheckpoint(binding, prefix, after)
            if (parsed.inlineFiles != null) {
                names.putAll(parsed.inlineFiles)
            } else {
                val confirmed = staging.confirmedState(binding)
                val matches = confirmed.checkpoint == after && confirmed.catalogGeneration == parsed.catalogGeneration
                if (!matches) fail(SyncFailure.RESET)
                useConfirmedCatalog = true
            }
            return parsed.cursor
        }

        fun checkpoint(cursor: String): SyncCheckpoint {
            val scoped = names.filterValues { it.startsWith(prefix) }
            return encodeV1Checkpoint(binding, cursor, scoped)
        }

        private fun checkMembershipAndDownload(entry: DrivePendingEntry): SyncObject? {
            // Check before filtering. The feed exposes only the current name, never the old one.
            val previous = names.put(entry.physicalId, entry.name)
                ?: if (useConfirmedCatalog) staging.confirmedPhysicalName(binding, entry.physicalId) else null
            if (previous != null && previous != entry.name) fail(SyncFailure.RESET)
            if (!entry.name.startsWith(prefix)) {
                if (entry.isChange && previous == null) fail(SyncFailure.RESET)
                return null
            }
            if (++downloads > LEGACY_MAX_DOWNLOADS) fail(SyncFailure.LIMIT)
            val item = downloadEntry(entry)
            remaining -= item.size
            if (remaining < 0) fail(SyncFailure.LIMIT)
            return item
        }

        fun inventory() {
            val query = mapOf(
                "q" to "trashed = false",
                "fields" to "nextPageToken,incompleteSearch,files($FILE_FIELDS)",
            )
            pages("files", query, null) { page ->
                val parsed = parseInventoryPage(page)
                for (entry in parsed.entries) {
                    val item = checkMembershipAndDownload(entry) ?: continue
                    if (!objects.getOrPut(item.id) { item }.matches(item)) fail(SyncFailure.COLLISION)
                }
                parsed.nextPageToken
            }
        }

        fun verifyMatchingCopies(exact: String, expected: SyncObject): Boolean {
            var found = false
            val query = mapOf(
                "q" to "trashed = false and name = '$exact'",
                "fields" to "nextPageToken,incompleteSearch,files($FILE_FIELDS)",
            )
            pages("files", query, null) { page ->
                val parsed = parseInventoryPage(page, exactName = exact)
                for (entry in parsed.entries) {
                    val item = checkMembershipAndDownload(entry) ?: continue
                    if (!item.matches(expected)) fail(SyncFailure.COLLISION)
                    found = true
                }
                parsed.nextPageToken
            }
            return found
        }

        fun catchUp(start: String): String {
            var end: String? = null
            val query = mapOf(
                "fields" to "nextPageToken,newStartPageToken,changes(removed,fileId,file($FILE_FIELDS))",
                "includeRemoved" to "true",
            )
            pages("changes", query, start) { page ->
                val parsed = parseChangesPage(page)
                for (entry in parsed.entries) {
                    val item = checkMembershipAndDownload(entry) ?: continue
                    if (!objects.getOrPut(item.id) { item }.matches(item)) fail(SyncFailure.COLLISION)
                }
                if (parsed.nextPageToken == null) end = parsed.newStartPageToken
                parsed.nextPageToken
            }
            return end ?: fail(SyncFailure.INCOMPLETE)
        }

        private fun pages(path: String, options: Map<String, String>, start: String?, consume: (JsonObject) -> String?) {
            val seen = mutableSetOf<String>()
            val query = options.toMutableMap()
            query["spaces"] = APP_DATA_SPACE
            query["pageSize"] = "100"
            var token = start
            repeat(LEGACY_MAX_PAGES) { _ ->
                token?.let {
                    if (!seen.add(it)) fail(SyncFailure.INCOMPLETE)
                    query["pageToken"] = it
                }
                val page = session.send(DriveRequest("$DRIVE_API/$path", query.toMap())).json()
                token = consume(page) ?: return
            }
            fail(SyncFailure.LIMIT)
        }
    }
}
