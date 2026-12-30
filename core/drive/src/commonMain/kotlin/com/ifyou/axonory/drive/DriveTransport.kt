package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.Publication
import com.ifyou.axonory.sync.ResumableSyncTransport
import com.ifyou.axonory.sync.SyncBatch
import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncCancellation
import com.ifyou.axonory.sync.SyncCheckpoint
import com.ifyou.axonory.sync.SyncDependencyExtractor
import com.ifyou.axonory.sync.SyncDigest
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
        try {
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
        } catch (error: TransportException) {
            if (error.failure !in publishResumableFailures) {
                staging.setFreezeReason(binding, error.failure)
            }
            throw error
        }
    }

    override fun read(after: SyncCheckpoint?, known: Collection<SyncObject>): SyncBatch {
        if (after != null && (after.binding != binding || after.token.isBlank())) fail(SyncFailure.RESET)
        known.forEach(::validate)
        val knownById = indexLegacyKnown(known)
        val confirmed = requireLegacyConfirmed()
        val resume = after?.let { parseLegacyCheckpoint(it, confirmed, knownById) }
        return try {
            val scan = SingleShotScan()
            val start = if (resume != null) scan.resume(resume.first) else fetchLegacyStartToken()
            if (after == null) scan.inventory()
            val end = scan.catchUp(start)
            verifyLegacyKnown(scan.objects, knownById, full = after == null)
            val batch = SyncBatch(scan.objects.values.toList(), scan.checkpoint(end))
            finalizeLegacyRead(confirmed, after, batch, resume?.second.orEmpty())
            batch
        } catch (error: TransportException) {
            if (error.failure != SyncFailure.TRANSIENT && error.failure != SyncFailure.QUOTA) {
                staging.setFreezeReason(binding, error.failure)
            }
            throw error
        }
    }

    private fun indexLegacyKnown(known: Collection<SyncObject>): Map<String, SyncObject> {
        val byId = mutableMapOf<String, SyncObject>()
        for (item in known) {
            val existing = byId.put(item.id, item)
            if (existing != null && !existing.matches(item)) fail(SyncFailure.COLLISION)
        }
        return byId
    }

    private fun requireLegacyConfirmed(): DriveConfirmedState {
        val active = try {
            staging.loadScan(binding)
        } catch (_: TransportException) {
            staging.abortScan(binding, SyncFailure.RESET)
            fail(SyncFailure.RESET)
        }
        if (active != null) fail(SyncFailure.INCOMPLETE)
        val confirmed = staging.confirmedState(binding)
        // Mixed-mode v2 -> legacy v1 downgrade would discard physical ID history; keep v2 bindings on ResumableSyncTransport.
        if (confirmed.catalogGeneration != null) fail(SyncFailure.RESET)
        return confirmed
    }

    private fun fetchLegacyStartToken(): String =
        session.send(DriveRequest("$DRIVE_API/changes/startPageToken", mapOf("fields" to "startPageToken")))
            .json().string("startPageToken") ?: invalid()

    private fun verifyLegacyKnown(objects: Map<String, SyncObject>, knownById: Map<String, SyncObject>, full: Boolean) {
        for (item in knownById.values) {
            val found = objects[item.id]
            if (found == null && full) fail(SyncFailure.INCOMPLETE)
            if (found != null && !found.matches(item)) fail(SyncFailure.COLLISION)
        }
    }

    private fun verifyLegacyRecoveryProof(expected: Map<String, SyncDigest>, knownById: Map<String, SyncObject>): Map<String, SyncDigest> {
        val verified = mutableMapOf<String, SyncDigest>()
        for ((id, expectedDigest) in expected) {
            val supplied = knownById[id] ?: fail(SyncFailure.INCOMPLETE)
            val actual = if (supplied.size == expectedDigest.size) supplied.digest() else fail(SyncFailure.COLLISION)
            if (actual != expectedDigest) fail(SyncFailure.COLLISION)
            verified[id] = actual
        }
        return verified
    }

    private fun finalizeLegacyRead(
        confirmed: DriveConfirmedState,
        after: SyncCheckpoint?,
        batch: SyncBatch,
        verifiedRecoveryDigests: Map<String, SyncDigest>,
    ) {
        if (confirmed.freezeReason == null) return
        if (after == null) {
            staging.recordLegacyRecoveryCandidate(binding, batch.checkpoint, batch.objects.associate { it.id to it.digest() })
        } else {
            staging.confirmLegacyRecovery(binding, after, verifiedRecoveryDigests)
        }
    }

    private fun parseLegacyCheckpoint(
        after: SyncCheckpoint,
        confirmed: DriveConfirmedState,
        knownById: Map<String, SyncObject>,
    ): Pair<ParsedCheckpoint, Map<String, SyncDigest>> {
        val parsed = try {
            parseCheckpoint(binding, prefix, after)
        } catch (error: TransportException) {
            staging.setFreezeReason(binding, error.failure)
            throw error
        }
        if (parsed.catalogGeneration != null) fail(SyncFailure.RESET)
        val freeze = confirmed.freezeReason
        if (freeze != null) {
            if (confirmed.pendingLegacyRecovery != after) {
                fail(if (freeze == SyncFailure.COLLISION) SyncFailure.COLLISION else SyncFailure.RESET)
            }
            return parsed to verifyLegacyRecoveryProof(confirmed.pendingLegacyRecoveryDigests, knownById)
        }
        return parsed to emptyMap()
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

        fun resume(parsed: ParsedCheckpoint): String {
            names.putAll(parsed.inlineFiles ?: fail(SyncFailure.RESET))
            return parsed.cursor
        }

        fun checkpoint(cursor: String): SyncCheckpoint {
            val scoped = names.filterValues { it.startsWith(prefix) }
            return encodeV1Checkpoint(binding, cursor, scoped)
        }

        private fun checkMembershipAndDownload(entry: DrivePendingEntry): SyncObject? {
            // Check before filtering. The feed exposes only the current name, never the old one.
            val previous = names.put(entry.physicalId, entry.name)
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

    private companion object {
        val publishResumableFailures = setOf(
            SyncFailure.TRANSIENT,
            SyncFailure.QUOTA,
            SyncFailure.UNKNOWN_PUBLICATION,
            SyncFailure.CANCELLED,
        )
    }
}
