package com.ifyou.axonory.crypto

import kotlin.native.HiddenFromObjC

/** An object as a transport found it. The name comes from storage and proves nothing. */
@HiddenFromObjC
class FoundObject(val objectId: String, val bytes: ByteArray)

/**
 * A vault key together with the wraps that were seen to lead to it: their bytes by object ID. A name alone proves nothing,
 * and a wrap never changes, so other bytes under a known name are damage or a substitution.
 */
@HiddenFromObjC
class UnlockedVault(val incarnation: String, val key: VaultKey, val generation: Long, internal val wraps: Map<String, ByteArray>) {
    val wrapIds get() = wraps.keys

    /** Nothing in [other] is news: the same key from wraps that are known byte for byte. */
    fun covers(other: UnlockedVault): Boolean = incarnation == other.incarnation && generation == other.generation &&
        key.sameAs(other.key) && other.wraps.all { (id, bytes) -> wraps[id].contentEquals(bytes) }
}

@HiddenFromObjC
sealed interface WrapSelection {
    /** [leftovers] are wraps of lower generations. They may be deleted now that the highest one is confirmed. */
    class Opened(val vault: UnlockedVault, val leftovers: Set<String>) : WrapSelection

    data object NoWraps : WrapSelection

    /** The recovery key is another one, or a wrap is damaged. Nothing falls back to a lower generation. */
    data object CannotOpen : WrapSelection

    /** One generation leads to different vault keys. Nobody may pick one of them. */
    data object Ambiguous : WrapSelection
}

@HiddenFromObjC
enum class WrapCheck { CURRENT, NO_WRAPS, CHANGED, RECOVERY_KEY_NEEDED, INCOMPLETE }

/**
 * Selection of ADR 0009 over a complete inventory of one incarnation.
 * ADR 0010 leaves a bound for a hostile huge generation to the reviewer, so there is none here.
 */
@HiddenFromObjC
class WrappedKeys private constructor(
    private val vault: String,
    private val incarnation: String,
    /** Generation by object ID. */
    private val generations: Map<String, Long>,
    private val bytes: Map<String, ByteArray>,
) {
    private val highest = generations.values.maxOrNull()
    private val current = generations.filterValues { it == highest }.keys

    val isEmpty get() = generations.isEmpty()

    fun select(cipher: SyncCipher, recovery: RecoveryKey): WrapSelection {
        val generation = highest ?: return WrapSelection.NoWraps
        val keys = current.map { id ->
            try {
                cipher.unwrap(recovery, vault, incarnation, id, bytes.getValue(id))
            } catch (_: SyncCryptoException) {
                return WrapSelection.CannotOpen
            }
        }
        val key = keys.first()
        if (!keys.all(key::sameAs)) return WrapSelection.Ambiguous
        return WrapSelection.Opened(
            UnlockedVault(incarnation, key, generation, bytes.filterKeys { it in current }),
            generations.keys - current,
        )
    }

    /** Whether a key that is already held may go on. Any wrap that it was not seen to come from needs the recovery key. */
    fun check(held: UnlockedVault): WrapCheck {
        val generation = highest
        return when {
            generation == null -> WrapCheck.NO_WRAPS
            held.incarnation != incarnation -> WrapCheck.RECOVERY_KEY_NEEDED
            held.wraps.any { (id, known) -> bytes[id]?.contentEquals(known) == false } -> WrapCheck.CHANGED
            generation > held.generation -> WrapCheck.RECOVERY_KEY_NEEDED
            generation < held.generation -> WrapCheck.INCOMPLETE
            held.wrapIds.containsAll(current) -> WrapCheck.CURRENT
            else -> WrapCheck.RECOVERY_KEY_NEEDED
        }
    }

    companion object {
        /**
         * Skips objects of another kind, version, vault or incarnation, as ADR 0009 says. Anything else that might be a
         * damaged wrap is refused, because skipping it could bring back a lower generation.
         */
        fun among(objects: Collection<FoundObject>, vault: String, incarnation: String): WrappedKeys {
            val generations = mutableMapOf<String, Long>()
            val bytes = mutableMapOf<String, ByteArray>()
            for (found in objects) {
                val header = wrapHeader(found) ?: continue
                if (header.vault != vault || header.incarnation != incarnation) continue
                generations[found.objectId] = header.generation
                bytes[found.objectId] = found.bytes
            }
            return WrappedKeys(vault, incarnation, generations, bytes)
        }

        /** By its first bytes only, which prove nothing. */
        fun looksWrapped(bytes: ByteArray): Boolean = try {
            claimedKind(bytes) == SyncObjectKind.WRAPPED_KEY
        } catch (_: SyncCryptoException) {
            false
        }

        private fun wrapHeader(found: FoundObject): WrappedKeyHeader? {
            val kind = try {
                claimedKind(found.bytes)
            } catch (error: SyncCryptoException) {
                if (error.refusal == SyncRefusal.VERSION || error.refusal == SyncRefusal.KIND) return null
                throw error
            }
            return if (kind == SyncObjectKind.WRAPPED_KEY) parseObject(found.bytes).header as WrappedKeyHeader else null
        }
    }
}
