package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.Publication
import com.ifyou.axonory.sync.SyncBinding
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.SyncObject
import com.ifyou.axonory.sync.TransportException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.native.HiddenFromObjC

private const val EXCHANGE_STATE_VERSION = 1

/** What one exchange remembers about one binding. Copied deeply between the single write owner and detached network I/O. */
@HiddenFromObjC
interface DriveExchangeSnapshot<S> {
    val binding: SyncBinding
    val pendingPublication: Publication?
    fun copy(): S
}

@HiddenFromObjC
interface DriveExchangeCodec<S> {
    fun empty(binding: SyncBinding): S

    /** Only what a retry needs. Never OAuth tokens, keys or vault files. */
    fun encode(snapshots: Collection<S>): String

    /** Null on any malformed, out-of-scope or duplicate entry. */
    fun decode(raw: String): Map<SyncBinding, S>?
}

@HiddenFromObjC
enum class DriveRegistryLoadResult { OK, CORRUPTED }

/**
 * Owner-confined registry of the retry state of one exchange, strictly partitioned by [SyncBinding]
 * (provider project, verified account permission ID, vault alias, incarnation).
 *
 * Mutable buckets are accessed only from the single write owner queue; [hasPendingPublication]
 * reads an immutable [AtomicReference] index safely from any thread.
 */
@OptIn(ExperimentalAtomicApi::class)
@HiddenFromObjC
open class DriveExchangeRegistry<S : DriveExchangeSnapshot<S>>(private val codec: DriveExchangeCodec<S>) {
    private class Bucket<S>(var snapshot: S, var inFlightToken: Any? = null)

    private val buckets = mutableMapOf<SyncBinding, Bucket<S>>()
    private val pendingBindings = AtomicReference<Set<SyncBinding>>(emptySet())
    private var loaded = false
    private var corrupted = false

    val isLoaded: Boolean
        get() = loaded

    val isCorrupted: Boolean
        get() = corrupted

    private fun bucket(binding: SyncBinding): Bucket<S> = buckets.getOrPut(binding) { Bucket(codec.empty(binding)) }

    private fun syncPendingIndex() {
        pendingBindings.store(
            buckets.entries
                .filter { it.value.snapshot.pendingPublication != null }
                .map { it.key }
                .toSet(),
        )
    }

    /** Loads persisted state once on the owner queue without treating corrupt data as empty. */
    fun loadPersisted(raw: String?): DriveRegistryLoadResult {
        if (loaded) return if (corrupted) DriveRegistryLoadResult.CORRUPTED else DriveRegistryLoadResult.OK
        loaded = true
        if (raw == null) return DriveRegistryLoadResult.OK
        val restored = codec.decode(raw)
        if (restored == null) {
            corrupted = true
            return DriveRegistryLoadResult.CORRUPTED
        }
        for ((binding, snapshot) in restored) {
            if (binding !in buckets) {
                buckets[binding] = Bucket(snapshot.copy())
            }
        }
        syncPendingIndex()
        return DriveRegistryLoadResult.OK
    }

    /** Loads persisted state once on the owner queue without overwriting bindings already touched in memory. */
    fun loadIfNeeded(rawProvider: () -> String?): DriveRegistryLoadResult = loadPersisted(rawProvider())

    /** Marks [binding] in flight with [claimToken] and returns a detached deep copy, or null if corrupted or already in flight. */
    fun begin(binding: SyncBinding, claimToken: Any = Any()): S? {
        if (corrupted) return null
        val target = bucket(binding)
        if (target.inFlightToken != null) return null
        target.inFlightToken = claimToken
        return target.snapshot.copy()
    }

    /** Encodes current buckets with [snapshot] substituted, without mutating in-memory buckets. */
    fun serializeWith(snapshot: S): String {
        val combined = buckets.mapValuesTo(linkedMapOf()) { it.value.snapshot }
        combined[snapshot.binding] = snapshot
        return codec.encode(combined.values)
    }

    /** Saves an intermediate snapshot (e.g., prepared Publication before POST) while keeping [snapshot]'s binding in flight. */
    fun saveSnapshot(snapshot: S): String {
        val target = bucket(snapshot.binding)
        target.snapshot = snapshot.copy()
        syncPendingIndex()
        return exportSerialized()
    }

    /** Commits the completed detached snapshot under its binding, clears matching in-flight token, and returns serialized state. */
    fun commit(snapshot: S, claimToken: Any? = null): String {
        val target = bucket(snapshot.binding)
        target.snapshot = snapshot.copy()
        if (claimToken == null || target.inFlightToken === claimToken) {
            target.inFlightToken = null
        }
        syncPendingIndex()
        return exportSerialized()
    }

    fun abort(binding: SyncBinding, claimToken: Any? = null) {
        val target = buckets[binding] ?: return
        if (claimToken == null || target.inFlightToken === claimToken) {
            target.inFlightToken = null
        }
    }

    fun exportSerialized(): String = codec.encode(buckets.values.map { it.snapshot })

    fun snapshot(binding: SyncBinding): S = bucket(binding).snapshot.copy()

    fun hasPendingPublication(binding: SyncBinding): Boolean = binding in pendingBindings.load()
}

internal fun Publication.detached() = Publication(SyncObject(item.binding, item.id, item.bytes()), allocation)

internal class ExchangeEntry(val binding: SyncBinding, val pending: Publication?, val freeze: SyncFailure?)

/** Entries with nothing to retry are left out. */
internal fun encodeExchangeState(entries: Collection<ExchangeEntry>): String = buildJsonObject {
    put("v", JsonPrimitive(EXCHANGE_STATE_VERSION))
    put(
        "entries",
        buildJsonArray { entries.filter { it.pending != null || it.freeze != null }.forEach { add(encodeEntry(it)) } },
    )
}.toString()

private fun encodeEntry(entry: ExchangeEntry): JsonObject = buildJsonObject {
    val (binding, pending, freeze) = Triple(entry.binding, entry.pending, entry.freeze)
    put("provider", JsonPrimitive(binding.provider))
    put("account", JsonPrimitive(binding.account))
    put("vault", JsonPrimitive(binding.vault))
    put("incarnation", JsonPrimitive(binding.incarnation))
    if (freeze != null) put("freeze", JsonPrimitive(freeze.name))
    if (pending != null) {
        put(
            "pending",
            buildJsonObject {
                put("id", JsonPrimitive(pending.item.id))
                put("allocation", JsonPrimitive(pending.allocation))
                put("bytesHex", JsonPrimitive(pending.item.bytes().toHexString()))
            },
        )
    }
}

/** Null on any malformed, corrupt, duplicate or not [accepted] entry. */
internal fun decodeExchangeState(raw: String, accepted: (SyncBinding) -> Boolean): List<ExchangeEntry>? {
    val root = try {
        raw.encodeToByteArray().json()
    } catch (_: TransportException) {
        return null
    }
    if (root["v"] != JsonPrimitive(EXCHANGE_STATE_VERSION)) return null
    val array = root["entries"] as? JsonArray ?: return null
    val entries = array.map { element -> (element as? JsonObject)?.let(::decodeEntry)?.takeIf { accepted(it.binding) } ?: return null }
    return entries.takeIf { it.distinctBy(ExchangeEntry::binding).size == it.size }
}

private fun decodeEntry(obj: JsonObject): ExchangeEntry? {
    val provider = obj.nonBlankString("provider") ?: return null
    val account = obj.nonBlankString("account") ?: return null
    val vault = obj.nonBlankString("vault") ?: return null
    val incarnation = obj.nonBlankString("incarnation") ?: return null
    val binding = SyncBinding(provider, account, vault, incarnation)
    val freeze = decodeFreeze(obj) ?: return null
    val pending = decodePending(obj, binding) ?: return null
    return ExchangeEntry(binding, pending.value, freeze.value)
}

private class DecodedOptional<T>(val value: T?)

private fun decodeFreeze(obj: JsonObject): DecodedOptional<SyncFailure>? {
    if ("freeze" !in obj) return DecodedOptional(null)
    val name = obj.nonBlankString("freeze") ?: return null
    val failure = SyncFailure.entries.firstOrNull { it.name == name } ?: return null
    return DecodedOptional(failure)
}

private fun decodePending(obj: JsonObject, binding: SyncBinding): DecodedOptional<Publication>? {
    if ("pending" !in obj) return DecodedOptional(null)
    val pending = obj["pending"] as? JsonObject ?: return null
    val id = pending.nonBlankString("id")?.takeIf(opaque::matches) ?: return null
    val allocation = pending.nonBlankString("allocation")?.takeIf(opaque::matches) ?: return null
    val hex = (pending["bytesHex"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    if (hex.length % 2 != 0 || hex.length / 2 > MAX_OBJECT) return null
    val bytes = try {
        hex.hexToByteArray()
    } catch (_: IllegalArgumentException) {
        return null
    }
    return DecodedOptional(Publication(SyncObject(binding, id, bytes), allocation))
}

private fun JsonObject.nonBlankString(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
