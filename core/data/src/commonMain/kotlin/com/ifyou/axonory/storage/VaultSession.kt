package com.ifyou.axonory.storage

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** Non-blocking, device-local exclusion. Null refuses entry. Release must not throw. */
interface VaultLocks {
    fun acquire(key: String): VaultLock?
}

interface VaultLock {
    fun unlock()
}

/** Reserve before touching native locks. Closing a duplicate descriptor can drop POSIX process locks. */
@OptIn(ExperimentalAtomicApi::class)
private object Owners {
    private val keys = AtomicReference(emptySet<String>())

    fun change(key: String, take: Boolean): Boolean {
        while (true) {
            val before = keys.load()
            if ((key in before) == take) return false
            if (keys.compareAndSet(before, if (take) before + key else before - key)) return true
        }
    }
}

/** Confined to one Writer. A switch holds both reservations until the window accepts or refuses the arrival.
 * Enqueue close behind the last checkpoint, even if the UI can no longer receive its completion. */
class VaultSession(private val locks: VaultLocks) {
    private val held = mutableMapOf<String, VaultLock>()
    private var current: WorkingVault? = null
    private var candidate: WorkingVault? = null
    private var active = emptySet<String>()
    private var pending = emptySet<String>()
    private var closed = false

    /** Reserve both the draft namespace and the physical root. A moved folder can reuse its own ID lock. */
    fun prepare(id: String, root: String): Boolean {
        if (closed || pending.isNotEmpty() || root.isEmpty()) return false
        if (!runCatching { validId(id) }.getOrDefault(false)) return false
        if ("root/$root" in active && !owns(id)) return false
        val keys = setOf("id/$id", "root/$root")
        for (key in keys - active) {
            if (!take(key)) {
                retain(active)
                return false
            }
        }
        pending = keys
        return true
    }

    private fun take(key: String): Boolean {
        if (!Owners.change(key, true)) return false
        val lock = runCatching { locks.acquire(key) }.getOrNull()
        if (lock == null) {
            Owners.change(key, false)
            return false
        }
        held[key] = lock
        return true
    }

    /** Bind before initialization, settlement or scanning. */
    fun bind(vault: WorkingVault) {
        check("id/${vault.identity}" in pending && candidate == null)
        candidate = vault
    }

    fun owns(id: String): Boolean = "id/$id" in active
    fun contents() = current?.contents()
    fun snapshot(id: String, drafts: Boolean, spool: BackupBuffer): VaultSnapshot? =
        current?.takeIf { pending.isEmpty() && owns(id) }?.snapshot(drafts, spool)

    /** No candidate means the window left for the demo or removed its vault. */
    fun accept() {
        current?.retire()
        current = candidate
        active = pending
        finish()
    }

    fun cancel() {
        candidate?.retire()
        finish()
    }

    private fun finish() {
        candidate = null
        pending = emptySet()
        retain(active)
    }

    private fun retain(keys: Set<String>) {
        for (key in held.keys - keys) {
            held.remove(key)?.unlock()
            Owners.change(key, false)
        }
    }

    fun close() {
        closed = true
        cancel()
        accept()
    }
}
