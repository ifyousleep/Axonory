package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.Publication
import com.ifyou.axonory.sync.ResumableSyncTransport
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
import kotlinx.serialization.json.JsonPrimitive
import kotlin.native.HiddenFromObjC

/**
 * Drive filename namespace separating future encrypted objects (`ax1.`) from
 * Stage 1 synthetic plaintext test objects (`ax1p.`).
 */
@HiddenFromObjC
enum class DriveObjectNamespace(internal val prefix: String) {
    ENCRYPTED("ax1."),
    STAGE1_PLAINTEXT("ax1p."),
}

/**
 * Experimental Drive v3 transport with bounded resumable scans.
 * Names are discovery hints, never authenticated identities.
 */
@HiddenFromObjC
class DriveTransport(
    override val binding: SyncBinding,
    http: DriveHttp,
    authorization: DriveAuthorization,
    private val staging: DriveScanStaging,
    wait: DriveWait,
    val namespace: DriveObjectNamespace,
) : ResumableSyncTransport {
    constructor(
        binding: SyncBinding,
        http: DriveHttp,
        authorization: DriveAuthorization,
        staging: DriveScanStaging,
        wait: DriveWait,
    ) : this(binding, http, authorization, staging, wait, DriveObjectNamespace.ENCRYPTED)

    constructor(
        binding: SyncBinding,
        http: DriveHttp,
        authorization: DriveAuthorization,
        wait: DriveWait,
    ) : this(binding, http, authorization, InMemoryDriveScanStaging(), wait, DriveObjectNamespace.ENCRYPTED)

    constructor(
        binding: SyncBinding,
        http: DriveHttp,
        authorization: DriveAuthorization,
        wait: DriveWait,
        namespace: DriveObjectNamespace,
    ) : this(binding, http, authorization, InMemoryDriveScanStaging(), wait, namespace)

    private val session = DriveSession(binding, http, authorization, wait)
    private val prefix = "${namespace.prefix}${binding.vault}.${binding.incarnation}."
    private val scanner = DriveResumableScanner(binding, prefix, session, staging, namespace)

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
        try {
            // Stream all matching copies without holding every copy in memory. Names are not unique.
            if (verifyMatchingCopies(name, item)) return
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
        } catch (error: TransportException) {
            if (error.failure !in publishResumableFailures) {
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

    override fun acknowledgeScan(scanId: String, checkpoint: SyncCheckpoint, applied: SyncKnownHistory) =
        scanner.acknowledgeScan(scanId, checkpoint, applied)

    override fun abortScan() = scanner.abortScan()

    private fun downloadEntry(entry: DrivePendingEntry): SyncObject {
        if (entry.trashed) fail(SyncFailure.RESET)
        val id = entry.physicalId.takeIf(opaque::matches) ?: invalid()
        if (!entry.name.startsWith(prefix)) invalid()
        val key = entry.name.removePrefix(prefix).takeIf(opaque::matches) ?: invalid()
        val size = entry.size ?: invalid()
        if (size !in 0L..MAX_OBJECT.toLong()) fail(SyncFailure.LIMIT)
        val bytes = session.send(DriveRequest("$DRIVE_API/files/$id", mapOf("alt" to "media")), MAX_OBJECT)
        if (bytes.size.toLong() != size) fail(SyncFailure.INCOMPLETE)
        return SyncObject(binding, key, bytes)
    }

    private fun verifyMatchingCopies(exact: String, expected: SyncObject): Boolean {
        val query = mutableMapOf(
            "q" to "trashed = false and name = '$exact'",
            "fields" to "nextPageToken,incompleteSearch,files($FILE_FIELDS)",
            "spaces" to APP_DATA_SPACE,
            "pageSize" to "100",
        )
        val seen = mutableSetOf<String>()
        var downloads = 0
        var remaining = MAX_COPY_BYTES
        repeat(MAX_COPY_PAGES) {
            val page = session.send(DriveRequest("$DRIVE_API/files", query.toMap())).json()
            val parsed = parseInventoryPage(page, exactName = exact)
            for (entry in parsed.entries) {
                if (++downloads > MAX_COPIES) fail(SyncFailure.LIMIT)
                val item = downloadEntry(entry)
                remaining -= item.size
                if (remaining < 0) fail(SyncFailure.LIMIT)
                if (!item.matches(expected)) fail(SyncFailure.COLLISION)
            }
            val next = parsed.nextPageToken ?: return downloads > 0
            if (!seen.add(next)) fail(SyncFailure.INCOMPLETE)
            query["pageToken"] = next
        }
        fail(SyncFailure.LIMIT)
    }

    private companion object {
        const val MAX_COPIES = 512
        const val MAX_COPY_BYTES = 32 * 1024 * 1024
        const val MAX_COPY_PAGES = 128
        val publishResumableFailures = setOf(
            SyncFailure.TRANSIENT,
            SyncFailure.QUOTA,
            SyncFailure.UNKNOWN_PUBLICATION,
            SyncFailure.CANCELLED,
        )
    }
}
