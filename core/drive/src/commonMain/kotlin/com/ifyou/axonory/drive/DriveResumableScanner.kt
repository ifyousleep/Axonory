package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncCancellation
import com.ifyou.axonory.sync.SyncCheckpoint
import com.ifyou.axonory.sync.SyncDependencyExtractor
import com.ifyou.axonory.sync.SyncDigest
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncKnownHistory
import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.SyncScanBudget
import com.ifyou.axonory.sync.SyncScanProgress
import com.ifyou.axonory.sync.SyncScanStep
import com.ifyou.axonory.sync.TransportException

internal class DriveResumableScanner(
    private val binding: SyncBinding,
    private val prefix: String,
    private val session: DriveSession,
    private val staging: DriveScanStaging,
    private val namespace: DriveObjectNamespace = DriveObjectNamespace.ENCRYPTED,
) {
    private val recordScope = if (namespace == DriveObjectNamespace.ENCRYPTED) {
        APP_DATA_SCOPE
    } else {
        "$APP_DATA_SCOPE#${namespace.prefix}"
    }
    private class StepCounter {
        var objects = 0
        var bytes = 0
        var pages = 0
    }

    private enum class StepAction { CONTINUE, STOP }

    private var validatedScanId: String? = null
    private var validatedDependencies: SyncDependencyExtractor? = null

    fun isPublicationFrozen(): Boolean {
        if (staging.confirmedState(binding).freezeReason != null) return true
        return try {
            staging.loadScan(binding) != null
        } catch (_: TransportException) {
            true
        }
    }

    fun ensurePublicationAllowed() {
        staging.confirmedState(binding).freezeReason?.let(::fail)
        val active = try {
            staging.loadScan(binding)
        } catch (_: TransportException) {
            staging.abortScan(binding, SyncFailure.RESET)
            fail(SyncFailure.RESET)
        }
        if (active != null) fail(SyncFailure.INCOMPLETE)
    }

    fun scanStep(
        after: SyncCheckpoint?,
        known: SyncKnownHistory,
        budget: SyncScanBudget,
        dependencies: SyncDependencyExtractor,
        cancellation: SyncCancellation,
    ): SyncScanStep {
        if (known.binding != binding) fail(SyncFailure.RESET)
        if (after != null && after.binding != binding) fail(SyncFailure.RESET)
        if (after != null && staging.confirmedState(binding).freezeReason != null) fail(SyncFailure.RESET)
        dependencies.contextId?.let { if (!opaque.matches(it)) invalid() }
        if (cancellation.isCancelled()) fail(SyncFailure.CANCELLED)
        return try {
            runScanLoop(after, known, budget, dependencies, cancellation)
        } catch (error: TransportException) {
            if (error.failure !in resumableFailures) {
                clearValidationCache()
                staging.abortScan(binding, freezeReason = error.failure)
            }
            throw error
        }
    }

    private fun runScanLoop(
        after: SyncCheckpoint?,
        known: SyncKnownHistory,
        budget: SyncScanBudget,
        dependencies: SyncDependencyExtractor,
        cancellation: SyncCancellation,
    ): SyncScanStep {
        session.verifyGrant(cancellation)
        val knownFingerprint = computeKnownFingerprint(binding, known)
        var record = prepareForResumedVerification(resolveOrStartScan(after, known, knownFingerprint), dependencies)
        val step = StepCounter()
        while (true) {
            when (record.phase) {
                DriveScanPhase.FETCH_FENCING_TOKEN -> record = fetchFencingToken(record, cancellation)

                DriveScanPhase.INVENTORY, DriveScanPhase.CATCH_UP -> {
                    val (next, action) = advanceListing(record, known, budget, dependencies, cancellation, step)
                    record = next
                    if (action == StepAction.STOP) return SyncScanStep.Portion(record.scanId, progress(step, record))
                }

                DriveScanPhase.VERIFYING -> return advanceVerifying(record, known, budget, dependencies, cancellation, step)

                DriveScanPhase.READY_TO_COMMIT -> {
                    val candidate = record.candidateCheckpoint ?: fail(SyncFailure.RESET)
                    return SyncScanStep.Complete(record.scanId, candidate, progress(step, record))
                }
            }
        }
    }

    fun readStagedBatch(scanId: String, afterLogicalId: String?, budget: SyncScanBudget): List<SyncObject> {
        val active = requireReadyScan(scanId)
        return try {
            val ids = staging.listStagedIds(binding, active.scanId, afterLogicalId, budget.maxObjects)
            val batch = mutableListOf<SyncObject>()
            var usedBytes = 0L
            for (id in ids) {
                val expected = staging.stagedDigest(binding, active.scanId, id) ?: fail(SyncFailure.INCOMPLETE)
                if (batch.isNotEmpty() && usedBytes + expected.size > budget.maxBytes.toLong()) break
                if (batch.isEmpty() && expected.size > budget.maxBytes) fail(SyncFailure.LIMIT)
                val item = readVerifiedStagedObject(active.scanId, id)
                batch += item
                usedBytes += item.size
            }
            batch
        } catch (error: TransportException) {
            if (error.failure != SyncFailure.LIMIT) {
                clearValidationCache()
                staging.abortScan(binding, freezeReason = error.failure)
            }
            throw error
        }
    }

    fun acknowledgeScan(scanId: String, checkpoint: SyncCheckpoint, applied: SyncKnownHistory) {
        if (checkpoint.binding != binding) fail(SyncFailure.RESET)
        val active = requireReadyScan(scanId)
        if (active.candidateCheckpoint != checkpoint) fail(SyncFailure.INCOMPLETE)
        val generation = active.candidateCatalogGeneration ?: fail(SyncFailure.INCOMPLETE)
        if (applied.binding != binding) fail(SyncFailure.RESET)
        if (parseCheckpoint(binding, checkpoint, namespace).catalogGeneration != generation) fail(SyncFailure.RESET)
        verifyApplied(active, applied)
        staging.commitScan(binding, scanId, checkpoint, generation, prefix)
        clearValidationCache()
    }

    private fun verifyApplied(active: DriveScanRecord, applied: SyncKnownHistory) {
        var cursor: String? = null
        var count = 0
        while (true) {
            val batch = readStagedBatch(active.scanId, cursor, SyncScanBudget())
            if (batch.isEmpty()) break
            for (item in batch) {
                if (item.id <= cursor.orEmpty()) fail(SyncFailure.RESET)
                val digest = applied.digestOf(item.id) ?: fail(SyncFailure.INCOMPLETE)
                if (digest != item.digest() || !applied.matches(item, digest)) fail(SyncFailure.COLLISION)
                cursor = item.id
                count++
            }
        }
        if (count != active.candidateCount) fail(SyncFailure.INCOMPLETE)
    }

    fun abortScan() {
        val freeze = staging.confirmedState(binding).freezeReason
        clearValidationCache()
        staging.abortScan(binding, freezeReason = freeze)
    }

    private fun clearValidationCache() {
        validatedScanId = null
        validatedDependencies = null
    }

    private fun requireReadyScan(scanId: String): DriveScanRecord {
        val active = staging.loadScan(binding) ?: fail(SyncFailure.INCOMPLETE)
        if (active.binding != binding || active.scope != recordScope) {
            clearValidationCache()
            staging.abortScan(binding, freezeReason = SyncFailure.RESET)
            fail(SyncFailure.RESET)
        }
        if (active.scanId != scanId || active.phase != DriveScanPhase.READY_TO_COMMIT) fail(SyncFailure.INCOMPLETE)
        return active
    }

    private fun readVerifiedStagedObject(scanId: String, logicalId: String): SyncObject {
        if (!opaque.matches(logicalId)) invalid()
        val expected = staging.stagedDigest(binding, scanId, logicalId) ?: fail(SyncFailure.INCOMPLETE)
        val item = staging.readStagedObject(binding, scanId, logicalId) ?: fail(SyncFailure.INCOMPLETE)
        val identityMatches = item.binding == binding && item.id == logicalId
        if (!identityMatches || item.size != expected.size || item.digest() != expected) invalid()
        return item
    }

    private fun verifyKnownContext(existing: DriveScanRecord, known: SyncKnownHistory, knownFingerprint: String) {
        if (existing.knownFingerprint == knownFingerprint) return
        known.forEachId { id ->
            val staged = staging.stagedDigest(binding, existing.scanId, id)
            if (staged != null && staged != known.digestOf(id)) fail(SyncFailure.COLLISION)
        }
        fail(SyncFailure.RESET)
    }

    private fun canReuseVerificationCursor(record: DriveScanRecord, dependencies: SyncDependencyExtractor): Boolean {
        val sameInstance = validatedScanId == record.scanId && validatedDependencies === dependencies
        if (sameInstance && record.verifyContextId == dependencies.contextId) return true
        return record.verifyContextId != null && record.verifyContextId == dependencies.contextId
    }

    private fun prepareForResumedVerification(record: DriveScanRecord, dependencies: SyncDependencyExtractor): DriveScanRecord {
        val hasProgress = record.phase == DriveScanPhase.READY_TO_COMMIT ||
            (record.phase == DriveScanPhase.VERIFYING && record.verifyAfterLogicalId != null)
        if (!hasProgress || canReuseVerificationCursor(record, dependencies)) return record
        if (record.verifyRestarts >= MAX_VERIFY_RESTARTS) fail(SyncFailure.RESET)
        return record.copy(
            phase = DriveScanPhase.VERIFYING,
            verifyAfterLogicalId = null,
            verifyContextId = dependencies.contextId,
            verifiedObjects = 0,
            verifyRestarts = record.verifyRestarts + 1,
        ).also(staging::saveScan)
    }

    private fun resolveOrStartScan(after: SyncCheckpoint?, known: SyncKnownHistory, knownFingerprint: String): DriveScanRecord {
        val confirmed = staging.confirmedState(binding)
        val existing = staging.loadScan(binding)
        if (existing != null) {
            val badScope = existing.binding != binding || existing.scope != recordScope
            val badContext = existing.verifyContextId?.let { !opaque.matches(it) } == true
            if (badScope || badContext || existing.verifyRestarts < 0) fail(SyncFailure.RESET)
        }
        return if (after != null) {
            resolveIncrementalScan(after, confirmed, existing, known, knownFingerprint)
        } else {
            resolveFullScan(confirmed, existing, known, knownFingerprint)
        }
    }

    private fun resolveIncrementalScan(
        after: SyncCheckpoint,
        confirmed: DriveConfirmedState,
        existing: DriveScanRecord?,
        known: SyncKnownHistory,
        knownFingerprint: String,
    ): DriveScanRecord {
        if (confirmed.freezeReason != null) fail(SyncFailure.RESET)
        val parsed = parseCheckpoint(binding, after, namespace)
        if (confirmed.checkpoint != after || confirmed.catalogGeneration != parsed.catalogGeneration) fail(SyncFailure.RESET)
        if (existing != null) {
            if (existing.mode == DriveScanMode.FULL) fail(SyncFailure.RESET)
            if (existing.baseCheckpoint == after) {
                verifyKnownContext(existing, known, knownFingerprint)
                return existing
            }
            clearValidationCache()
            staging.abortScan(binding, freezeReason = null)
        }
        val scanId = opaqueId("s")
        return newRecord(scanId, DriveScanMode.INCREMENTAL, after, DriveScanPhase.CATCH_UP, parsed.cursor, knownFingerprint)
            .also(staging::saveScan)
    }

    private fun resolveFullScan(
        confirmed: DriveConfirmedState,
        existing: DriveScanRecord?,
        known: SyncKnownHistory,
        knownFingerprint: String,
    ): DriveScanRecord {
        if (existing != null && existing.mode == DriveScanMode.FULL) {
            verifyKnownContext(existing, known, knownFingerprint)
            return existing
        }
        if (existing != null) {
            clearValidationCache()
            staging.abortScan(binding, freezeReason = confirmed.freezeReason)
        }
        return newRecord(opaqueId("s"), DriveScanMode.FULL, null, DriveScanPhase.FETCH_FENCING_TOKEN, null, knownFingerprint)
            .also(staging::saveScan)
    }

    private fun newRecord(
        scanId: String,
        mode: DriveScanMode,
        baseCheckpoint: SyncCheckpoint?,
        phase: DriveScanPhase,
        cursor: String?,
        knownFingerprint: String,
    ) = DriveScanRecord(
        scanId = scanId,
        binding = binding,
        scope = recordScope,
        mode = mode,
        baseCheckpoint = baseCheckpoint,
        phase = phase,
        fencingToken = cursor,
        pageToken = cursor,
        afterPageNextToken = null,
        pageFinished = false,
        pendingEntries = emptyList(),
        candidateNewStartPageToken = null,
        candidateCatalogGeneration = null,
        candidateCheckpoint = null,
        totalObjects = 0,
        totalBytes = 0L,
        totalPages = 0,
        knownFingerprint = knownFingerprint,
        verifyAfterLogicalId = null,
    )

    private fun fetchFencingToken(record: DriveScanRecord, cancellation: SyncCancellation): DriveScanRecord {
        val request = DriveRequest("$DRIVE_API/changes/startPageToken", mapOf("fields" to "startPageToken"))
        val token = session.send(request, MAX_METADATA_BYTES, cancellation = cancellation).json().string("startPageToken") ?: invalid()
        return record.copy(fencingToken = token, phase = DriveScanPhase.INVENTORY, pageToken = null).also(staging::saveScan)
    }

    private fun advanceListing(
        record: DriveScanRecord,
        known: SyncKnownHistory,
        budget: SyncScanBudget,
        dependencies: SyncDependencyExtractor,
        cancellation: SyncCancellation,
        step: StepCounter,
    ): Pair<DriveScanRecord, StepAction> = when {
        record.pendingEntries.isNotEmpty() -> processPendingEntry(record, known, budget, dependencies, cancellation, step)
        record.pageFinished -> finishPage(record) to StepAction.CONTINUE
        else -> fetchNextPage(record, budget, cancellation, step)
    }

    private fun processPendingEntry(
        record: DriveScanRecord,
        known: SyncKnownHistory,
        budget: SyncScanBudget,
        dependencies: SyncDependencyExtractor,
        cancellation: SyncCancellation,
        step: StepCounter,
    ): Pair<DriveScanRecord, StepAction> {
        if (step.objects >= budget.maxObjects) return record to StepAction.STOP
        val entry = record.pendingEntries.first()
        if (!entry.name.startsWith(prefix)) {
            checkCancelled(cancellation)
            val previous = checkRename(record, entry)
            if (entry.isChange && previous == null) fail(SyncFailure.RESET)
            staging.recordScanPhysicalName(binding, record.scanId, entry.physicalId, entry.name)
            val updated = record.copy(pendingEntries = record.pendingEntries.drop(1))
            staging.saveScan(updated)
            return updated to StepAction.CONTINUE
        }
        return downloadAndStage(record, entry, known, budget, dependencies, cancellation, step)
    }

    private fun downloadAndStage(
        record: DriveScanRecord,
        entry: DrivePendingEntry,
        known: SyncKnownHistory,
        budget: SyncScanBudget,
        dependencies: SyncDependencyExtractor,
        cancellation: SyncCancellation,
        step: StepCounter,
    ): Pair<DriveScanRecord, StepAction> {
        if (entry.trashed) fail(SyncFailure.RESET)
        if (!opaque.matches(entry.physicalId)) invalid()
        val logicalId = entry.name.removePrefix(prefix).takeIf(opaque::matches) ?: invalid()
        val size = entry.size ?: invalid()
        if (size !in 0L..MAX_OBJECT.toLong()) fail(SyncFailure.LIMIT)
        if (step.objects > 0 && step.bytes.toLong() + size > budget.maxBytes.toLong()) return record to StepAction.STOP
        if (step.objects == 0 && size > budget.maxBytes.toLong()) fail(SyncFailure.LIMIT)
        checkCancelled(cancellation)
        checkRename(record, entry)
        staging.recordScanPhysicalName(binding, record.scanId, entry.physicalId, entry.name)
        val remaining = (budget.maxBytes.toLong() - step.bytes.toLong()).coerceAtMost(MAX_OBJECT.toLong()).toInt()
        val bytes = session.send(
            DriveRequest("$DRIVE_API/files/${entry.physicalId}", mapOf("alt" to "media")),
            maxBytes = remaining,
            cancellation = cancellation,
        )
        if (bytes.size.toLong() != size) fail(SyncFailure.INCOMPLETE)
        val item = SyncObject(binding, logicalId, bytes)
        stageVerifiedObject(record.scanId, item, known)
        updateDependencies(record, item, known, dependencies)
        step.objects++
        step.bytes += item.size
        val updated = record.copy(
            pendingEntries = record.pendingEntries.drop(1),
            totalObjects = record.totalObjects + 1,
            totalBytes = record.totalBytes + item.size,
        )
        staging.saveScan(updated)
        return updated to StepAction.CONTINUE
    }

    private fun checkRename(record: DriveScanRecord, entry: DrivePendingEntry): String? {
        val previous = staging.scanPhysicalName(binding, record.scanId, entry.physicalId)
            ?: if (record.mode == DriveScanMode.INCREMENTAL) staging.confirmedPhysicalName(binding, entry.physicalId) else null
        if (previous != null && previous != entry.name) fail(SyncFailure.RESET)
        return previous
    }

    private fun stageVerifiedObject(scanId: String, item: SyncObject, known: SyncKnownHistory) {
        val digest = item.digest()
        if (known.digestOf(item.id) != null && !known.matches(item, digest)) fail(SyncFailure.COLLISION)
        val priorDigest = staging.stagedDigest(binding, scanId, item.id)
        if (priorDigest != null) {
            if (priorDigest != digest) fail(SyncFailure.COLLISION)
            if (!readVerifiedStagedObject(scanId, item.id).matches(item)) fail(SyncFailure.COLLISION)
        } else {
            staging.putStagedObject(binding, scanId, item, digest)
        }
    }

    private fun updateDependencies(
        record: DriveScanRecord,
        item: SyncObject,
        known: SyncKnownHistory,
        dependencies: SyncDependencyExtractor,
    ) {
        staging.resolvePendingDependency(binding, record.scanId, item.id)
        for (dependency in dependencies.dependenciesOf(item)) {
            if (!opaque.matches(dependency) || dependency == item.id) invalid()
            val staged = staging.stagedDigest(binding, record.scanId, dependency) != null
            val alreadyKnown = record.mode == DriveScanMode.INCREMENTAL && known.digestOf(dependency) != null
            if (!staged && !alreadyKnown) {
                staging.addPendingDependency(binding, record.scanId, dependency)
            }
        }
    }

    private fun finishPage(record: DriveScanRecord): DriveScanRecord {
        val next = record.afterPageNextToken
        val updated = when {
            next != null -> record.copy(pageToken = next, afterPageNextToken = null, pageFinished = false)

            record.phase == DriveScanPhase.INVENTORY -> {
                val fencing = record.fencingToken ?: fail(SyncFailure.RESET)
                record.copy(
                    phase = DriveScanPhase.CATCH_UP,
                    pageToken = fencing,
                    afterPageNextToken = null,
                    pageFinished = false,
                    candidateNewStartPageToken = null,
                )
            }

            else -> record.copy(
                phase = DriveScanPhase.VERIFYING,
                pageFinished = false,
                verifyAfterLogicalId = null,
                verifyContextId = null,
                verifyRestarts = 0,
            )
        }
        staging.saveScan(updated)
        return updated
    }

    private fun fetchNextPage(
        record: DriveScanRecord,
        budget: SyncScanBudget,
        cancellation: SyncCancellation,
        step: StepCounter,
    ): Pair<DriveScanRecord, StepAction> {
        if (step.pages >= budget.maxPages || step.objects >= budget.maxObjects) return record to StepAction.STOP
        checkCancelled(cancellation)
        val parsed = if (record.phase == DriveScanPhase.INVENTORY) {
            fetchInventoryPage(record.pageToken, cancellation)
        } else {
            fetchChangesPage(record.pageToken ?: fail(SyncFailure.RESET), cancellation)
        }
        val nextToken = parsed.nextPageToken
        if (nextToken != null) {
            val repeated = nextToken == record.pageToken || staging.hasSeenPageToken(binding, record.scanId, record.phase, nextToken)
            if (repeated) fail(SyncFailure.INCOMPLETE)
        }
        record.pageToken?.let { staging.recordSeenPageToken(binding, record.scanId, record.phase, it) }
        step.pages++
        val updated = record.copy(
            pendingEntries = parsed.entries,
            afterPageNextToken = nextToken,
            candidateNewStartPageToken = parsed.newStartPageToken ?: record.candidateNewStartPageToken,
            pageFinished = true,
            totalPages = record.totalPages + 1,
        )
        staging.saveScan(updated)
        return updated to StepAction.CONTINUE
    }

    private fun fetchInventoryPage(pageToken: String?, cancellation: SyncCancellation): ParsedDrivePage {
        val query = mutableMapOf(
            "q" to "trashed = false",
            "fields" to "nextPageToken,incompleteSearch,files($FILE_FIELDS)",
            "spaces" to APP_DATA_SPACE,
            "pageSize" to "100",
        )
        if (pageToken != null) query["pageToken"] = pageToken
        return parseInventoryPage(
            session.send(DriveRequest("$DRIVE_API/files", query), MAX_METADATA_BYTES, cancellation = cancellation).json(),
        )
    }

    private fun fetchChangesPage(pageToken: String, cancellation: SyncCancellation): ParsedDrivePage {
        val query = mapOf(
            "fields" to "nextPageToken,newStartPageToken,changes(removed,fileId,file($FILE_FIELDS))",
            "includeRemoved" to "true",
            "spaces" to APP_DATA_SPACE,
            "pageSize" to "100",
            "pageToken" to pageToken,
        )
        return parseChangesPage(
            session.send(DriveRequest("$DRIVE_API/changes", query), MAX_METADATA_BYTES, cancellation = cancellation).json(),
        )
    }

    private fun advanceVerifying(
        record: DriveScanRecord,
        known: SyncKnownHistory,
        budget: SyncScanBudget,
        dependencies: SyncDependencyExtractor,
        cancellation: SyncCancellation,
        step: StepCounter,
    ): SyncScanStep {
        validatedScanId = record.scanId
        validatedDependencies = dependencies
        var current = record
        while (true) {
            if (step.objects >= budget.maxObjects) return SyncScanStep.Portion(current.scanId, progress(step, current))
            val ids = staging.listStagedIds(binding, current.scanId, current.verifyAfterLogicalId, budget.maxObjects - step.objects)
            if (ids.isEmpty()) return finishVerifying(current, known, dependencies, cancellation, step)
            for (id in ids) {
                checkCancelled(cancellation)
                val expected = staging.stagedDigest(binding, current.scanId, id) ?: fail(SyncFailure.INCOMPLETE)
                if (step.objects > 0 && step.bytes.toLong() + expected.size > budget.maxBytes.toLong()) {
                    return SyncScanStep.Portion(current.scanId, progress(step, current))
                }
                if (step.objects == 0 && expected.size > budget.maxBytes.toLong()) fail(SyncFailure.LIMIT)
                verifyOneStagedObject(current, id, expected, known, dependencies)
                step.objects++
                step.bytes += expected.size
                current = current.copy(
                    verifyAfterLogicalId = id,
                    verifyContextId = dependencies.contextId,
                    verifiedObjects = current.verifiedObjects + 1,
                )
                staging.saveScan(current)
            }
        }
    }

    private fun verifyOneStagedObject(
        record: DriveScanRecord,
        id: String,
        expected: SyncDigest,
        known: SyncKnownHistory,
        dependencies: SyncDependencyExtractor,
    ) {
        val item = readVerifiedStagedObject(record.scanId, id)
        if (known.digestOf(id) != null && !known.matches(item, expected)) fail(SyncFailure.COLLISION)
        for (dependency in dependencies.dependenciesOf(item)) {
            if (!opaque.matches(dependency) || dependency == id) invalid()
            val staged = staging.stagedDigest(binding, record.scanId, dependency) != null
            val alreadyKnown = record.mode == DriveScanMode.INCREMENTAL && known.digestOf(dependency) != null
            if (!staged && !alreadyKnown) fail(SyncFailure.INCOMPLETE)
        }
    }

    private fun finishVerifying(
        record: DriveScanRecord,
        known: SyncKnownHistory,
        dependencies: SyncDependencyExtractor,
        cancellation: SyncCancellation,
        step: StepCounter,
    ): SyncScanStep.Complete {
        checkCancelled(cancellation)
        if (record.mode == DriveScanMode.FULL) {
            known.forEachId { id ->
                if (!opaque.matches(id)) invalid()
                val staged = staging.stagedDigest(binding, record.scanId, id) ?: fail(SyncFailure.INCOMPLETE)
                if (staged != known.digestOf(id)) fail(SyncFailure.COLLISION)
            }
        }
        if (staging.pendingDependencyCount(binding, record.scanId) > 0) fail(SyncFailure.INCOMPLETE)
        // Rechecking dependencies must never shrink the set already promised by Complete.
        if (record.candidateCount != null && record.candidateCount != record.verifiedObjects) fail(SyncFailure.INCOMPLETE)
        val endCursor = record.candidateNewStartPageToken ?: fail(SyncFailure.INCOMPLETE)
        val generation = record.candidateCatalogGeneration ?: opaqueId("g")
        val checkpoint = record.candidateCheckpoint ?: encodeV2Checkpoint(binding, endCursor, generation, namespace)
        val ready = record.copy(
            phase = DriveScanPhase.READY_TO_COMMIT,
            candidateCatalogGeneration = generation,
            candidateCheckpoint = checkpoint,
            candidateCount = record.verifiedObjects,
            verifyAfterLogicalId = null,
            verifyContextId = dependencies.contextId,
        )
        staging.saveScan(ready)
        return SyncScanStep.Complete(ready.scanId, checkpoint, progress(step, ready))
    }

    private fun checkCancelled(cancellation: SyncCancellation) {
        if (cancellation.isCancelled()) fail(SyncFailure.CANCELLED)
    }

    private fun progress(step: StepCounter, record: DriveScanRecord) = SyncScanProgress(
        objectsInStep = step.objects,
        bytesInStep = step.bytes,
        pagesInStep = step.pages,
        totalObjects = record.totalObjects,
        totalBytes = record.totalBytes,
        totalPages = record.totalPages,
        pendingDependencies = staging.pendingDependencyCount(binding, record.scanId),
    )

    private companion object {
        const val MAX_VERIFY_RESTARTS = 1
        val resumableFailures = setOf(SyncFailure.CANCELLED, SyncFailure.TRANSIENT, SyncFailure.QUOTA)
    }
}
