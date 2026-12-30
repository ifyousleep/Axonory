package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncCheckpoint
import com.ifyou.axonory.sync.SyncDigest
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.long

/**
 * Pure commonTest disk-simulating [DriveScanStaging] backed exclusively by serialized [ByteArray] blocks.
 * No Kotlin object graphs are shared across [restart].
 */
internal class FakeDurableStaging(private val blocks: MutableMap<String, ByteArray> = mutableMapOf()) : DriveScanStaging {
    var crashAfterPutObject: Int? = null
    var crashOnCommitScan: Boolean = false
    var stagedObjectReads = 0
    var stagedObjectReadBytes = 0L
    var stagedObjectWrites = 0
    var scanSaves = 0
    var physicalLookups = 0

    fun restart(): FakeDurableStaging = FakeDurableStaging(blocks.mapValuesTo(mutableMapOf()) { it.value.copyOf() })

    fun corruptActiveScan(binding: SyncBinding) {
        blocks[scanKey(binding)] = "{corrupt".encodeToByteArray()
    }

    fun corruptStagedBody(binding: SyncBinding, scanId: String, logicalId: String, bytes: ByteArray) {
        blocks[stagedBodyPrefix(binding) + "$scanId/$logicalId"] = bytes.copyOf()
    }

    fun activeBlockCount(binding: SyncBinding): Int {
        val prefix = bindingTag(binding) + "/"
        return blocks.keys.count {
            it == "${prefix}scan" ||
                it.startsWith("${prefix}scan_phys/") ||
                it.startsWith("${prefix}staged_") ||
                it.startsWith("${prefix}seen/") ||
                it.startsWith("${prefix}dep/")
        }
    }

    private fun bindingTag(b: SyncBinding): String =
        "${b.provider.length}:${b.provider}|${b.account.length}:${b.account}|${b.vault.length}:${b.vault}|${b.incarnation.length}:${b.incarnation}"

    private fun confirmedKey(b: SyncBinding) = "${bindingTag(b)}/confirmed"
    private fun catalogPrefix(b: SyncBinding) = "${bindingTag(b)}/catalog/"
    private fun scanKey(b: SyncBinding) = "${bindingTag(b)}/scan"
    private fun scanPhysPrefix(b: SyncBinding) = "${bindingTag(b)}/scan_phys/"
    private fun stagedDigestPrefix(b: SyncBinding) = "${bindingTag(b)}/staged_digest/"
    private fun stagedBodyPrefix(b: SyncBinding) = "${bindingTag(b)}/staged_body/"
    private fun seenPrefix(b: SyncBinding) = "${bindingTag(b)}/seen/"
    private fun depPrefix(b: SyncBinding) = "${bindingTag(b)}/dep/"

    override fun confirmedState(binding: SyncBinding): DriveConfirmedState {
        val bytes = blocks[confirmedKey(binding)] ?: return DriveConfirmedState(null, null, null, null, emptyMap())
        val obj = decodeJson(bytes)
        val checkpoint = obj.nullableString("checkpoint")?.let { SyncCheckpoint(binding, it) }
        val generation = obj.nullableString("catalogGeneration")
        val freeze = obj.nullableString("freezeReason")?.let(SyncFailure::valueOf)
        val legacyRecovery = obj.nullableString("pendingLegacyRecovery")?.let { SyncCheckpoint(binding, it) }
        val legacyDigests = decodeLegacyDigests(obj["pendingLegacyRecoveryDigests"])
        return DriveConfirmedState(checkpoint, generation, freeze, legacyRecovery, legacyDigests)
    }

    private fun decodeLegacyDigests(element: JsonElement?): Map<String, SyncDigest> {
        if (element == null || element is JsonNull) return emptyMap()
        return try {
            val map = element as JsonObject
            map.entries.associate { (id, value) ->
                if (!opaque.matches(id)) fail(SyncFailure.RESET)
                val obj = value as JsonObject
                id to SyncDigest(obj.getValue("size").jsonPrimitive().int, obj.getValue("sha256").jsonPrimitive().content)
            }
        } catch (_: Exception) {
            fail(SyncFailure.RESET)
        }
    }

    override fun confirmedPhysicalName(binding: SyncBinding, physicalId: String): String? {
        physicalLookups++
        return blocks[catalogPrefix(binding) + physicalId]?.decodeToString()
    }

    override fun setFreezeReason(binding: SyncBinding, reason: SyncFailure) {
        val current = confirmedState(binding)
        writeConfirmed(binding, current.checkpoint, current.catalogGeneration, reason, null, emptyMap())
    }

    override fun recordLegacyRecoveryCandidate(binding: SyncBinding, checkpoint: SyncCheckpoint, objects: Map<String, SyncDigest>) {
        if (checkpoint.binding != binding) fail(SyncFailure.RESET)
        if (blocks.containsKey(scanKey(binding))) fail(SyncFailure.INCOMPLETE)
        val current = confirmedState(binding)
        if (current.catalogGeneration != null) fail(SyncFailure.RESET)
        if (objects.size > LEGACY_MAX_DOWNLOADS) fail(SyncFailure.LIMIT)
        if (objects.keys.any { !opaque.matches(it) }) invalid()
        writeConfirmed(binding, current.checkpoint, current.catalogGeneration, current.freezeReason, checkpoint, objects)
    }

    override fun confirmLegacyRecovery(binding: SyncBinding, checkpoint: SyncCheckpoint, knownDigests: Map<String, SyncDigest>) {
        if (checkpoint.binding != binding) fail(SyncFailure.RESET)
        if (blocks.containsKey(scanKey(binding))) fail(SyncFailure.INCOMPLETE)
        val current = confirmedState(binding)
        if (current.catalogGeneration != null || current.pendingLegacyRecovery != checkpoint) fail(SyncFailure.RESET)
        for ((id, expectedDigest) in current.pendingLegacyRecoveryDigests) {
            val supplied = knownDigests[id] ?: fail(SyncFailure.INCOMPLETE)
            if (supplied != expectedDigest) fail(SyncFailure.COLLISION)
        }
        writeConfirmed(binding, current.checkpoint, current.catalogGeneration, freezeReason = null, null, emptyMap())
    }

    private fun writeConfirmed(
        binding: SyncBinding,
        checkpoint: SyncCheckpoint?,
        catalogGeneration: String?,
        freezeReason: SyncFailure?,
        pendingLegacyRecovery: SyncCheckpoint?,
        pendingLegacyRecoveryDigests: Map<String, SyncDigest>,
    ) {
        val digestsJson = JsonObject(
            pendingLegacyRecoveryDigests.mapValues { (_, digest) ->
                JsonObject(mapOf("size" to JsonPrimitive(digest.size), "sha256" to JsonPrimitive(digest.sha256)))
            },
        )
        val json = JsonObject(
            mapOf(
                "checkpoint" to checkpoint?.token.toJson(),
                "catalogGeneration" to catalogGeneration.toJson(),
                "freezeReason" to freezeReason?.name.toJson(),
                "pendingLegacyRecovery" to pendingLegacyRecovery?.token.toJson(),
                "pendingLegacyRecoveryDigests" to digestsJson,
            ),
        )
        blocks[confirmedKey(binding)] = json.toString().encodeToByteArray()
    }

    override fun loadScan(binding: SyncBinding): DriveScanRecord? {
        val bytes = blocks[scanKey(binding)] ?: return null
        return try {
            decodeRecord(decodeJson(bytes), binding)
        } catch (_: Exception) {
            fail(SyncFailure.RESET)
        }
    }

    override fun saveScan(record: DriveScanRecord) {
        scanSaves++
        blocks[scanKey(record.binding)] = encodeRecord(record).toString().encodeToByteArray()
    }

    override fun abortScan(binding: SyncBinding, freezeReason: SyncFailure?) {
        clearActiveBlocks(binding)
        if (freezeReason != null) {
            setFreezeReason(binding, freezeReason)
        }
    }

    override fun scanPhysicalName(binding: SyncBinding, scanId: String, physicalId: String): String? {
        physicalLookups++
        return blocks[scanPhysPrefix(binding) + "$scanId/$physicalId"]?.decodeToString()
    }

    override fun recordScanPhysicalName(binding: SyncBinding, scanId: String, physicalId: String, name: String) {
        blocks[scanPhysPrefix(binding) + "$scanId/$physicalId"] = name.encodeToByteArray()
    }

    override fun stagedDigest(binding: SyncBinding, scanId: String, logicalId: String): SyncDigest? {
        val bytes = blocks[stagedDigestPrefix(binding) + "$scanId/$logicalId"] ?: return null
        return try {
            val obj = decodeJson(bytes)
            SyncDigest(obj.getValue("size").jsonPrimitive().int, obj.getValue("sha256").jsonPrimitive().content)
        } catch (_: Exception) {
            fail(SyncFailure.RESET)
        }
    }

    override fun putStagedObject(binding: SyncBinding, scanId: String, item: SyncObject, digest: SyncDigest) {
        if (item.binding != binding) fail(SyncFailure.RESET)
        stagedObjectWrites++
        val digestJson = JsonObject(mapOf("size" to JsonPrimitive(digest.size), "sha256" to JsonPrimitive(digest.sha256)))
        blocks[stagedDigestPrefix(binding) + "$scanId/${item.id}"] = digestJson.toString().encodeToByteArray()
        blocks[stagedBodyPrefix(binding) + "$scanId/${item.id}"] = item.bytes()
        if (crashAfterPutObject == stagedObjectWrites) {
            crashAfterPutObject = null
            error("simulated crash after putStagedObject")
        }
    }

    override fun readStagedObject(binding: SyncBinding, scanId: String, logicalId: String): SyncObject? {
        stagedObjectReads++
        val bytes = blocks[stagedBodyPrefix(binding) + "$scanId/$logicalId"] ?: return null
        stagedObjectReadBytes += bytes.size
        return SyncObject(binding, logicalId, bytes.copyOf())
    }

    override fun listStagedIds(binding: SyncBinding, scanId: String, afterLogicalId: String?, limit: Int): List<String> {
        if (limit <= 0) return emptyList()
        val prefix = stagedDigestPrefix(binding) + "$scanId/"
        return blocks.keys
            .asSequence()
            .filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix) }
            .filter { afterLogicalId == null || it > afterLogicalId }
            .sorted()
            .take(limit)
            .toList()
    }

    override fun hasSeenPageToken(binding: SyncBinding, scanId: String, phase: DriveScanPhase, token: String): Boolean =
        blocks.containsKey(seenPrefix(binding) + "$scanId/${phase.name}/$token")

    override fun recordSeenPageToken(binding: SyncBinding, scanId: String, phase: DriveScanPhase, token: String) {
        blocks[seenPrefix(binding) + "$scanId/${phase.name}/$token"] = ByteArray(0)
    }

    override fun addPendingDependency(binding: SyncBinding, scanId: String, logicalId: String) {
        blocks[depPrefix(binding) + "$scanId/$logicalId"] = ByteArray(0)
    }

    override fun resolvePendingDependency(binding: SyncBinding, scanId: String, logicalId: String) {
        blocks.remove(depPrefix(binding) + "$scanId/$logicalId")
    }

    override fun pendingDependencyCount(binding: SyncBinding, scanId: String): Int {
        val prefix = depPrefix(binding) + "$scanId/"
        return blocks.keys.count { it.startsWith(prefix) }
    }

    override fun commitScan(
        binding: SyncBinding,
        scanId: String,
        checkpoint: SyncCheckpoint,
        catalogGeneration: String,
        scopedPrefix: String,
    ) {
        if (crashOnCommitScan) {
            crashOnCommitScan = false
            error("simulated crash on commitScan")
        }
        val active = loadScan(binding) ?: fail(SyncFailure.INCOMPLETE)
        val valid = active.binding == binding &&
            active.scanId == scanId &&
            active.phase == DriveScanPhase.READY_TO_COMMIT &&
            active.candidateCheckpoint == checkpoint &&
            active.candidateCatalogGeneration == catalogGeneration
        if (!valid) fail(SyncFailure.INCOMPLETE)
        val current = confirmedState(binding)
        if (active.mode == DriveScanMode.INCREMENTAL && current.freezeReason != null) fail(SyncFailure.RESET)
        val catPrefix = catalogPrefix(binding)
        val scanPhys = scanPhysPrefix(binding) + "$scanId/"
        val scoped = blocks.entries
            .filter { it.key.startsWith(scanPhys) }
            .associate { it.key.removePrefix(scanPhys) to it.value.decodeToString() }
            .filterValues { it.startsWith(scopedPrefix) }
        if (active.mode == DriveScanMode.FULL) {
            blocks.keys.filter { it.startsWith(catPrefix) }.forEach(blocks::remove)
        }
        scoped.forEach { (physicalId, name) -> blocks[catPrefix + physicalId] = name.encodeToByteArray() }
        val nextFreeze = if (active.mode == DriveScanMode.FULL) null else current.freezeReason
        val nextLegacy = if (active.mode == DriveScanMode.FULL) null else current.pendingLegacyRecovery
        val nextLegacyDigests = if (active.mode == DriveScanMode.FULL) emptyMap() else current.pendingLegacyRecoveryDigests
        writeConfirmed(binding, checkpoint, catalogGeneration, nextFreeze, nextLegacy, nextLegacyDigests)
        clearActiveBlocks(binding)
    }

    private fun clearActiveBlocks(binding: SyncBinding) {
        val tag = bindingTag(binding)
        val prefixes = listOf(
            "$tag/scan_phys/",
            "$tag/staged_digest/",
            "$tag/staged_body/",
            "$tag/seen/",
            "$tag/dep/",
        )
        blocks.remove(scanKey(binding))
        blocks.keys.filter { key -> prefixes.any(key::startsWith) }.forEach(blocks::remove)
    }

    private fun encodeRecord(record: DriveScanRecord): JsonObject = JsonObject(
        mapOf(
            "scanId" to JsonPrimitive(record.scanId),
            "scope" to JsonPrimitive(record.scope),
            "mode" to JsonPrimitive(record.mode.name),
            "baseCheckpoint" to record.baseCheckpoint?.token.toJson(),
            "phase" to JsonPrimitive(record.phase.name),
            "fencingToken" to record.fencingToken.toJson(),
            "pageToken" to record.pageToken.toJson(),
            "afterPageNextToken" to record.afterPageNextToken.toJson(),
            "pageFinished" to JsonPrimitive(record.pageFinished),
            "pendingEntries" to JsonArray(record.pendingEntries.map(::encodeEntry)),
            "candidateNewStartPageToken" to record.candidateNewStartPageToken.toJson(),
            "candidateCatalogGeneration" to record.candidateCatalogGeneration.toJson(),
            "candidateCheckpoint" to record.candidateCheckpoint?.token.toJson(),
            "totalObjects" to JsonPrimitive(record.totalObjects),
            "totalBytes" to JsonPrimitive(record.totalBytes),
            "totalPages" to JsonPrimitive(record.totalPages),
            "knownFingerprint" to JsonPrimitive(record.knownFingerprint),
            "verifyAfterLogicalId" to record.verifyAfterLogicalId.toJson(),
            "verifyContextId" to record.verifyContextId.toJson(),
            "verifyRestarts" to JsonPrimitive(record.verifyRestarts),
        ),
    )

    private fun encodeEntry(entry: DrivePendingEntry): JsonObject = JsonObject(
        mapOf(
            "physicalId" to JsonPrimitive(entry.physicalId),
            "name" to JsonPrimitive(entry.name),
            "size" to (entry.size?.let(::JsonPrimitive) ?: JsonNull),
            "trashed" to JsonPrimitive(entry.trashed),
            "isChange" to JsonPrimitive(entry.isChange),
        ),
    )

    private fun decodeRecord(obj: JsonObject, binding: SyncBinding): DriveScanRecord = DriveScanRecord(
        scanId = obj.getValue("scanId").jsonPrimitive().content,
        binding = binding,
        scope = obj.getValue("scope").jsonPrimitive().content,
        mode = DriveScanMode.valueOf(obj.getValue("mode").jsonPrimitive().content),
        baseCheckpoint = obj.nullableString("baseCheckpoint")?.let { SyncCheckpoint(binding, it) },
        phase = DriveScanPhase.valueOf(obj.getValue("phase").jsonPrimitive().content),
        fencingToken = obj.nullableString("fencingToken"),
        pageToken = obj.nullableString("pageToken"),
        afterPageNextToken = obj.nullableString("afterPageNextToken"),
        pageFinished = obj.getValue("pageFinished").jsonPrimitive().boolean,
        pendingEntries = (obj.getValue("pendingEntries") as JsonArray).map { decodeEntry(it as JsonObject) },
        candidateNewStartPageToken = obj.nullableString("candidateNewStartPageToken"),
        candidateCatalogGeneration = obj.nullableString("candidateCatalogGeneration"),
        candidateCheckpoint = obj.nullableString("candidateCheckpoint")?.let { SyncCheckpoint(binding, it) },
        totalObjects = obj.getValue("totalObjects").jsonPrimitive().int,
        totalBytes = obj.getValue("totalBytes").jsonPrimitive().long,
        totalPages = obj.getValue("totalPages").jsonPrimitive().int,
        knownFingerprint = obj.getValue("knownFingerprint").jsonPrimitive().content,
        verifyAfterLogicalId = obj.nullableString("verifyAfterLogicalId"),
        verifyContextId = obj.nullableString("verifyContextId"),
        verifyRestarts = obj.getValue("verifyRestarts").jsonPrimitive().int,
    )

    private fun decodeEntry(obj: JsonObject): DrivePendingEntry = DrivePendingEntry(
        physicalId = obj.getValue("physicalId").jsonPrimitive().content,
        name = obj.getValue("name").jsonPrimitive().content,
        size = (obj["size"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.long,
        trashed = obj.getValue("trashed").jsonPrimitive().boolean,
        isChange = obj.getValue("isChange").jsonPrimitive().boolean,
    )

    private fun decodeJson(bytes: ByteArray): JsonObject =
        Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)) as JsonObject

    private fun String?.toJson(): JsonElement = if (this == null) JsonNull else JsonPrimitive(this)

    private fun JsonElement.jsonPrimitive(): JsonPrimitive = this as JsonPrimitive

    private fun JsonObject.nullableString(key: String): String? =
        (get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content
}
