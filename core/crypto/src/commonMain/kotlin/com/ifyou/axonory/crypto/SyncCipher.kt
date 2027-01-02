package com.ifyou.axonory.crypto

import kotlin.native.HiddenFromObjC

/** The random 256-bit key of one vault incarnation. It is input of HKDF and never an AES key itself. */
@HiddenFromObjC
class VaultKey private constructor(private val bytes: ByteArray) {
    internal fun secret(): ByteArray = bytes

    /** Only for a cache that encrypts the copy before it leaves memory. */
    fun exportForCache(): ByteArray = bytes.copyOf()

    fun sameAs(other: VaultKey): Boolean {
        var difference = 0
        for (index in bytes.indices) difference = difference or (bytes[index].toInt() xor other.bytes[index].toInt())
        return difference == 0
    }

    override fun toString() = "VaultKey"

    companion object {
        fun generate(primitives: SyncPrimitives): VaultKey = VaultKey(primitives.random(SyncFormat.KEY_BYTES))

        /** Null for a wrong size. */
        fun restore(bytes: ByteArray): VaultKey? = if (bytes.size == SyncFormat.KEY_BYTES) VaultKey(bytes.copyOf()) else null
    }
}

@HiddenFromObjC
class OpenedObject(val header: SyncHeader, val plain: ByteArray)

/**
 * The construction that ADR 0010 proposes. It is not reviewed: use it with synthetic data only.
 * Every object and every wrap gets a key of its own from a fresh salt, so one AES-GCM key seals one message.
 * Keep the returned bytes for a retry. Sealing again is another object.
 */
@HiddenFromObjC
class SyncCipher(private val primitives: SyncPrimitives) {
    fun seal(key: VaultKey, header: SyncHeader, plain: ByteArray): ByteArray {
        require(header.kind != SyncObjectKind.WRAPPED_KEY)
        val head = header.encode()
        val size = head.size.toLong() + SyncFormat.SALT_BYTES + SyncFormat.SEALED_OVERHEAD + plain.size
        if (size > SyncFormat.MAX_OBJECT_BYTES) refuse(SyncRefusal.TOO_LARGE)
        val salt = primitives.random(SyncFormat.SALT_BYTES)
        return listOf(head, salt, sealed(key.secret(), salt, objectInfo(header), plain, header)).joined()
    }

    /** Opens an object found under [objectId]. The name it was found under is a hint, so it must agree with the sealed one. */
    fun open(key: VaultKey, vault: String, incarnation: String, objectId: String, bytes: ByteArray): OpenedObject {
        val parsed = parseObject(bytes)
        val header = parsed.header
        if (header.kind == SyncObjectKind.WRAPPED_KEY) refuse(SyncRefusal.KIND)
        header.requireContext(vault, incarnation, objectId)
        val salt = parsed.body(to = SyncFormat.SALT_BYTES)
        return OpenedObject(header, opened(key.secret(), salt, objectInfo(header), parsed.body(from = SyncFormat.SALT_BYTES), header))
    }

    fun wrap(key: VaultKey, recovery: RecoveryKey, vault: String, incarnation: String, objectId: String, generation: Long): ByteArray {
        val salt = primitives.random(SyncFormat.SALT_BYTES)
        val header = WrappedKeyHeader(vault, incarnation, objectId, generation, SyncFormat.KDF_HKDF_SHA256, salt)
        return header.encode() + sealed(recovery.secret(), salt, wrapInfo(header), key.secret(), header)
    }

    fun unwrap(recovery: RecoveryKey, vault: String, incarnation: String, objectId: String, bytes: ByteArray): VaultKey {
        val parsed = parseObject(bytes)
        val header = parsed.header as? WrappedKeyHeader ?: refuse(SyncRefusal.KIND)
        header.requireContext(vault, incarnation, objectId)
        if (header.kdf != SyncFormat.KDF_HKDF_SHA256) refuse(SyncRefusal.KDF)
        val plain = opened(recovery.secret(), header.salt, wrapInfo(header), parsed.body(), header)
        return (VaultKey.restore(plain) ?: refuse(SyncRefusal.MALFORMED)).also { plain.fill(0) }
    }

    private fun sealed(secret: ByteArray, salt: ByteArray, info: ByteArray, plain: ByteArray, header: SyncHeader): ByteArray =
        withDerivedKey(secret, salt, info) { primitives.seal(it, plain, header.associatedData()) }
            ?.takeIf { it.size == plain.size + SyncFormat.SEALED_OVERHEAD }
            ?: refuse(SyncRefusal.LIBRARY)

    private fun opened(secret: ByteArray, salt: ByteArray, info: ByteArray, sealed: ByteArray, header: SyncHeader): ByteArray =
        withDerivedKey(secret, salt, info) { primitives.open(it, sealed, header.associatedData()) } ?: refuse(SyncRefusal.AUTHENTICATION)

    private inline fun <T> withDerivedKey(secret: ByteArray, salt: ByteArray, info: ByteArray, use: (ByteArray) -> T): T {
        val key = primitives.hkdfSha256(secret, salt, info, SyncFormat.KEY_BYTES)?.takeIf { it.size == SyncFormat.KEY_BYTES }
            ?: refuse(SyncRefusal.LIBRARY)
        return try {
            use(key)
        } finally {
            key.fill(0)
        }
    }
}

internal fun SyncPrimitives.random(size: Int): ByteArray = randomBytes(size)?.takeIf { it.size == size } ?: refuse(SyncRefusal.LIBRARY)

internal fun objectInfo(header: SyncHeader): ByteArray = listOf(
    lp(SyncFormat.LABEL_OBJECT),
    lp(byteArrayOf(header.kind.code.toByte())),
    u16(SyncFormat.VERSION),
    lp(header.vault),
    lp(header.incarnation),
    lp(header.objectId),
    header.own().map(Field::inHeader).joined(),
).joined()

internal fun wrapInfo(header: WrappedKeyHeader): ByteArray = listOf(
    lp(SyncFormat.LABEL_WRAP),
    lp(header.kdf),
    u16(SyncFormat.VERSION),
    lp(header.vault),
    lp(header.incarnation),
    u32(header.generation),
    lp(header.objectId),
).joined()

private fun SyncHeader.requireContext(vault: String, incarnation: String, objectId: String) {
    if (this.vault != vault || this.incarnation != incarnation || this.objectId != objectId) refuse(SyncRefusal.CONTEXT)
}
