package com.ifyou.axonory.crypto

import kotlin.native.HiddenFromObjC

private const val CACHE_VERSION = 1
private val cacheMagic = "AXKC".encodeToByteArray()

/**
 * What a device keeps of an account between two starts: vault keys and the wraps that were confirmed, never a recovery key.
 * The bytes are secret. They may reach a disk only inside the encryption of a platform key store.
 */
@HiddenFromObjC
class HeldKeys(val account: String, val vaults: List<UnlockedVault>) {
    fun encode(): ByteArray {
        val parts = mutableListOf(cacheMagic, u16(CACHE_VERSION), lp(account), u16(vaults.size))
        for (vault in vaults) {
            parts += listOf(lp(vault.incarnation), u32(vault.generation), vault.key.secret(), u16(vault.wraps.size))
            vault.wraps.flatMapTo(parts) { (id, bytes) -> listOf(lp(id), lp(bytes)) }
        }
        return parts.joined()
    }

    companion object {
        /** Null for anything else than what [encode] gives. */
        fun decode(bytes: ByteArray): HeldKeys? = try {
            val reader = ObjectReader(bytes)
            if (!reader.raw(cacheMagic.size).contentEquals(cacheMagic)) refuse(SyncRefusal.MAGIC)
            if (reader.number(2) != CACHE_VERSION.toLong()) refuse(SyncRefusal.VERSION)
            val account = reader.id()
            val vaults = List(reader.number(2).toInt()) {
                val incarnation = reader.id()
                val generation = reader.number(4)
                val key = VaultKey.restore(reader.raw(SyncFormat.KEY_BYTES)) ?: refuse(SyncRefusal.MALFORMED)
                UnlockedVault(incarnation, key, generation, List(reader.number(2).toInt()) { reader.id() to reader.block() }.toMap())
            }
            if (reader.position == bytes.size) HeldKeys(account, vaults) else null
        } catch (_: SyncCryptoException) {
            null
        }
    }
}
