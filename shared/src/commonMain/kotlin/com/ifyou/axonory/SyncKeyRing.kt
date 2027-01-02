package com.ifyou.axonory

import com.ifyou.axonory.crypto.HeldKeys
import com.ifyou.axonory.crypto.RecoveryKey
import com.ifyou.axonory.crypto.SyncCryptoException
import com.ifyou.axonory.crypto.SyncPrimitives
import com.ifyou.axonory.crypto.UnlockedVault
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** [LOCKED] is temporary: the cache is whole, and the device has to be unlocked. */
enum class SyncKeyCacheState { ABSENT, LOCKED, PRESENT }

class SyncKeyCacheLoad(val state: SyncKeyCacheState, val bytes: ByteArray? = null)

/**
 * Keeps vault keys between two starts under a key that hardware holds. Android has one, and only where the hardware is
 * confirmed. A cache that cannot be read again deletes itself and is [SyncKeyCacheState.ABSENT].
 */
interface SyncKeyCache {
    fun load(): SyncKeyCacheLoad

    /** False when nothing may be kept here. The person then types the recovery key again after a restart. */
    fun save(bytes: ByteArray): Boolean

    fun clear()
}

/** What a new recovery key is for. A key that was shown for one purpose never serves another. */
enum class Stage2KeyUse { CREATE, CHANGE, REPLACE }

/**
 * Vault keys of this process, one ring for the whole app. Without a [cache], as on the Mac, they live in memory only.
 * Safe from any thread. Nothing here is logged, and no text of it reaches a file unencrypted.
 */
@OptIn(ExperimentalAtomicApi::class)
class SyncKeyRing(internal val primitives: SyncPrimitives, private val cache: SyncKeyCache?) {
    private class State(
        /** Grows with every [forget], so an operation that was running then cannot bring its key back. */
        val epoch: Long,
        val account: String? = null,
        val vaults: Map<String, UnlockedVault> = emptyMap(),
        val drafts: Map<Stage2KeyUse, String> = emptyMap(),
    ) {
        fun with(account: String?, vaults: Map<String, UnlockedVault>) = State(epoch, account, vaults, drafts)
        fun with(drafts: Map<Stage2KeyUse, String>) = State(epoch, account, vaults, drafts)
    }

    private val state = AtomicReference(State(0))

    /** Sign-out, revoked access or the wish of the person. */
    fun forget() {
        while (true) {
            val old = state.load()
            if (state.compareAndSet(old, State(old.epoch + 1))) break
        }
        cache?.clear()
    }

    /**
     * A new recovery key to write down before it is used. The same one comes back until the operation has succeeded,
     * because after a lost reply the cloud may already need the key that was written down. Null when the library fails.
     */
    fun nextRecoveryKey(use: Stage2KeyUse): String? {
        val fresh by lazy {
            try {
                RecoveryKey.generate(primitives).reveal()
            } catch (_: SyncCryptoException) {
                null
            }
        }
        while (true) {
            val old = state.load()
            old.drafts[use]?.let { return it }
            val text = fresh ?: return null
            if (state.compareAndSet(old, old.with(old.drafts + (use to text)))) return text
        }
    }

    internal fun used(use: Stage2KeyUse) {
        while (true) {
            val old = state.load()
            if (state.compareAndSet(old, old.with(old.drafts - use))) return
        }
    }

    internal fun session(account: String) = Session(account, state.load().epoch)

    internal enum class Kept { CACHED, MEMORY, FORGOTTEN }

    internal sealed interface Held {
        class Keys(val vaults: Map<String, UnlockedVault>) : Held
        data object Locked : Held
        data object Forgotten : Held
    }

    /** The ring as one operation sees it. It ends with the next [forget]. */
    internal inner class Session(private val account: String, private val epoch: Long) {
        fun held(): Held {
            val now = state.load()
            if (now.epoch != epoch) return Held.Forgotten
            if (now.account == account) return Held.Keys(now.vaults)
            val loaded = cache?.load() ?: return Held.Keys(emptyMap())
            if (loaded.state == SyncKeyCacheState.LOCKED) return Held.Locked
            val bytes = loaded.bytes
            val keys = bytes?.let(HeldKeys::decode)
            bytes?.fill(0)
            if (keys == null || keys.account != account) return Held.Keys(emptyMap())
            val vaults = keys.vaults.associateBy(UnlockedVault::incarnation)
            return if (state.compareAndSet(now, now.with(account, vaults))) Held.Keys(vaults) else held()
        }

        /** Nothing is written again for a key that is already here. */
        fun add(vault: UnlockedVault): Kept {
            val known = (held() as? Held.Keys)?.vaults.orEmpty()
            val same = known[vault.incarnation]?.let { it.key.sameAs(vault.key) && it.wrapIds.containsAll(vault.wrapIds) } == true
            if (same) return Kept.MEMORY
            return replaceAll(known.values.filter { it.incarnation != vault.incarnation } + vault)
        }

        fun replaceAll(vaults: List<UnlockedVault>): Kept {
            while (true) {
                val old = state.load()
                if (old.epoch != epoch) return Kept.FORGOTTEN
                if (state.compareAndSet(old, old.with(account, vaults.associateBy(UnlockedVault::incarnation)))) break
            }
            val saved = vaults.isNotEmpty() && save(HeldKeys(account, vaults).encode())
            // A key that was forgotten meanwhile must not stay behind in a file.
            val forgotten = state.load().epoch != epoch
            if (!saved || forgotten) cache?.clear()
            return if (forgotten) {
                Kept.FORGOTTEN
            } else if (saved) {
                Kept.CACHED
            } else {
                Kept.MEMORY
            }
        }

        private fun save(bytes: ByteArray): Boolean = try {
            cache?.save(bytes) == true
        } finally {
            bytes.fill(0)
        }
    }
}
