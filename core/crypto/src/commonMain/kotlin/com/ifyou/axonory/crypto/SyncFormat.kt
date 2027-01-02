package com.ifyou.axonory.crypto

import kotlin.native.HiddenFromObjC

/** Constants of the proposed object format, see docs/SYNC_OBJECT_FORMAT.md. They do not come from a transport. */
@HiddenFromObjC
object SyncFormat {
    const val VERSION = 1
    const val MAX_OBJECT_BYTES = 5 * 1024 * 1024
    const val MAX_ID_BYTES = 128
    const val MAX_PARENTS = 256
    const val MAX_GENERATION = 0xFFFF_FFFFL
    const val SALT_BYTES = 32
    const val NONCE_BYTES = 12
    const val TAG_BYTES = 16
    const val KEY_BYTES = 32
    const val KDF_HKDF_SHA256 = "hkdf-sha256"

    internal const val LABEL_WRAP = "axonory-sync/v1/wrap"
    internal const val LABEL_OBJECT = "axonory-sync/v1/object"
    internal const val LABEL_ASSOCIATED = "axonory-sync/v1/aad"
    internal const val SEALED_OVERHEAD = NONCE_BYTES + TAG_BYTES
    internal const val WRAPPED_KEY_SEALED_BYTES = SEALED_OVERHEAD + KEY_BYTES

    internal val magic = "AXS1".encodeToByteArray()
}

/** Kinds 3 (snapshot) and 5 (snapshot-chunk) of ADR 0010 belong to Stage 3. This reader refuses them like any unknown kind. */
@HiddenFromObjC
enum class SyncObjectKind(val code: Int) {
    ENVELOPE(1),
    BLOB(2),
    WRAPPED_KEY(4),
}

/**
 * The part of an object that is readable without a key. It is a hint until the object opens:
 * every field here is also in the associated data.
 */
@HiddenFromObjC
sealed class SyncHeader(val kind: SyncObjectKind, val vault: String, val incarnation: String, val objectId: String) {
    internal abstract fun own(): List<Field>

    /** Vault, incarnation and object ID are the same in every kind and come first. */
    private fun fields(): List<Field> = listOf(
        Field.raw(SyncFormat.magic),
        Field.raw(u16(SyncFormat.VERSION)),
        Field.raw(byteArrayOf(kind.code.toByte())),
        Field.id(vault),
        Field.id(incarnation),
        Field.id(objectId),
    ) + own()

    internal fun encode(): ByteArray = fields().map(Field::inHeader).joined()

    /** Every field gets a length here, numbers included, so two different lists of fields never give the same bytes. */
    internal fun associatedData(): ByteArray = (listOf(Field.id(SyncFormat.LABEL_ASSOCIATED)) + fields()).map { lp(it.bytes) }.joined()
}

/** One immutable change of a note. */
@HiddenFromObjC
class EnvelopeHeader(vault: String, incarnation: String, objectId: String, val publicationId: String, val parents: List<String>) :
    SyncHeader(SyncObjectKind.ENVELOPE, vault, incarnation, objectId) {
    override fun own(): List<Field> {
        if (parents.size > SyncFormat.MAX_PARENTS) refuse(SyncRefusal.MALFORMED)
        return listOf(Field.id(publicationId), Field.raw(u16(parents.size))) + parents.map(Field::id)
    }
}

@HiddenFromObjC
class BlobHeader(vault: String, incarnation: String, objectId: String, val blobId: String) :
    SyncHeader(SyncObjectKind.BLOB, vault, incarnation, objectId) {
    override fun own(): List<Field> = listOf(Field.id(blobId))
}

@HiddenFromObjC
class WrappedKeyHeader(
    vault: String,
    incarnation: String,
    objectId: String,
    val generation: Long,
    val kdf: String,
    internal val salt: ByteArray,
) : SyncHeader(SyncObjectKind.WRAPPED_KEY, vault, incarnation, objectId) {
    override fun own(): List<Field> {
        if (generation !in 1..SyncFormat.MAX_GENERATION) refuse(SyncRefusal.MALFORMED)
        return listOf(Field.raw(u32(generation)), Field.id(kdf), Field.raw(salt))
    }
}

/** A value of the header. An identifier has a length in front of it, and a number has a fixed width. */
internal class Field private constructor(val bytes: ByteArray, private val prefixed: Boolean) {
    fun inHeader(): ByteArray = if (prefixed) lp(bytes) else bytes

    companion object {
        fun raw(bytes: ByteArray) = Field(bytes, prefixed = false)

        fun id(text: String): Field {
            val bytes = try {
                text.encodeToByteArray(throwOnInvalidSequence = true)
            } catch (_: CharacterCodingException) {
                refuse(SyncRefusal.MALFORMED)
            }
            if (bytes.size !in 1..SyncFormat.MAX_ID_BYTES) refuse(SyncRefusal.MALFORMED)
            return Field(bytes, prefixed = true)
        }
    }
}

internal class ParsedObject(val header: SyncHeader, private val bytes: ByteArray, private val headerSize: Int) {
    /** What follows the header: a salt and the sealed bytes, or only the sealed bytes of a wrapped key. */
    fun body(from: Int = 0, to: Int = bytes.size - headerSize): ByteArray = bytes.copyOfRange(headerSize + from, headerSize + to)

    val bodySize get() = bytes.size - headerSize
}

/** Strict. Everything is checked against the bounds of the format before any key is used. */
internal fun parseObject(bytes: ByteArray): ParsedObject {
    val reader = ObjectReader(bytes)
    val kind = reader.kind()
    val vault = reader.id()
    val incarnation = reader.id()
    val objectId = reader.id()
    val header = when (kind) {
        SyncObjectKind.ENVELOPE -> {
            val publication = reader.id()
            val count = reader.number(2).toInt()
            if (count > SyncFormat.MAX_PARENTS) refuse(SyncRefusal.MALFORMED)
            EnvelopeHeader(vault, incarnation, objectId, publication, List(count) { reader.id() })
        }

        SyncObjectKind.BLOB -> BlobHeader(vault, incarnation, objectId, reader.id())

        SyncObjectKind.WRAPPED_KEY -> {
            val generation = reader.number(4)
            if (generation == 0L) refuse(SyncRefusal.MALFORMED)
            WrappedKeyHeader(vault, incarnation, objectId, generation, reader.id(), reader.raw(SyncFormat.SALT_BYTES))
        }
    }
    val parsed = ParsedObject(header, bytes, reader.position)
    val fits = if (kind == SyncObjectKind.WRAPPED_KEY) {
        parsed.bodySize == SyncFormat.WRAPPED_KEY_SEALED_BYTES
    } else {
        parsed.bodySize >= SyncFormat.SALT_BYTES + SyncFormat.SEALED_OVERHEAD
    }
    if (!fits) refuse(SyncRefusal.MALFORMED)
    return parsed
}

/** The kind that the first bytes claim. Nothing after them is read. */
internal fun claimedKind(bytes: ByteArray): SyncObjectKind = ObjectReader(bytes).kind()

internal class ObjectReader(private val bytes: ByteArray) {
    var position = 0
        private set

    fun kind(): SyncObjectKind {
        if (bytes.size > SyncFormat.MAX_OBJECT_BYTES) refuse(SyncRefusal.TOO_LARGE)
        if (bytes.size < SyncFormat.magic.size || !raw(SyncFormat.magic.size).contentEquals(SyncFormat.magic)) refuse(SyncRefusal.MAGIC)
        if (number(2) != SyncFormat.VERSION.toLong()) refuse(SyncRefusal.VERSION)
        val code = number(1).toInt()
        return SyncObjectKind.entries.firstOrNull { it.code == code } ?: refuse(SyncRefusal.KIND)
    }

    fun raw(size: Int): ByteArray {
        if (size > bytes.size - position) refuse(SyncRefusal.MALFORMED)
        return bytes.copyOfRange(position, position + size).also { position += size }
    }

    /** Bytes with their length in front. */
    fun block(): ByteArray {
        val size = number(4)
        if (size > bytes.size - position) refuse(SyncRefusal.MALFORMED)
        return raw(size.toInt())
    }

    fun number(width: Int): Long = raw(width).fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 0xFF) }

    fun id(): String {
        val size = number(4)
        if (size !in 1..SyncFormat.MAX_ID_BYTES) refuse(SyncRefusal.MALFORMED)
        return try {
            raw(size.toInt()).decodeToString(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            refuse(SyncRefusal.MALFORMED)
        }
    }
}

internal fun u16(value: Int) = byteArrayOf((value ushr 8).toByte(), value.toByte())

internal fun u32(value: Long) = ByteArray(4) { (value ushr (24 - 8 * it)).toByte() }

/** A 4-byte length in front of the value. */
internal fun lp(value: ByteArray) = u32(value.size.toLong()) + value

internal fun lp(text: String) = lp(text.encodeToByteArray())

internal fun List<ByteArray>.joined(): ByteArray {
    val result = ByteArray(sumOf(ByteArray::size))
    var position = 0
    for (part in this) {
        part.copyInto(result, position)
        position += part.size
    }
    return result
}
