package com.ifyou.axonory.e2ee

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.HexFormat

/** What the scheme asks of a library. Every function is one library call. Null and false are refusals. */
interface Crypto {
    val name: String

    fun hkdfSha256(secret: ByteArray, salt: ByteArray, info: ByteArray, size: Int): ByteArray

    fun agreementSecret(): ByteArray

    fun agreementPublic(secret: ByteArray): ByteArray

    fun signingSeed(): ByteArray

    fun signingPublic(seed: ByteArray): ByteArray

    fun sign(seed: ByteArray, message: ByteArray): ByteArray

    fun verify(public: ByteArray, message: ByteArray, signature: ByteArray): Boolean

    /**
     * RFC 9180 base mode, single shot: DHKEM(X25519, HKDF-SHA256), HKDF-SHA256, AES-256-GCM, empty associated data.
     * The result is the encapsulated key followed by ciphertext and tag.
     */
    fun hpkeSeal(public: ByteArray, info: ByteArray, plain: ByteArray): ByteArray

    fun hpkeOpen(secret: ByteArray, info: ByteArray, sealed: ByteArray): ByteArray?
}

const val KEY_SIZE = 32
const val SIGNATURE_SIZE = 64

private val random = SecureRandom()

fun randomBytes(size: Int) = ByteArray(size).also(random::nextBytes)

fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

/** Bytes with value equality, for identifiers and digests. */
class Id(bytes: ByteArray) : Comparable<Id> {
    private val content = bytes.copyOf()

    val bytes get() = content.copyOf()
    val isZero get() = content.all { it == 0.toByte() }

    override fun equals(other: Any?) = other is Id && content.contentEquals(other.content)

    override fun hashCode() = content.contentHashCode()

    override fun compareTo(other: Id) = java.util.Arrays.compareUnsigned(content, other.content)

    override fun toString() = content.toHex().take(8)
}

val NO_DEVICE = Id(ByteArray(16))
val NO_DIGEST = Id(ByteArray(32))

fun ByteArray.toHex(): String = HexFormat.of().formatHex(this)

fun String.fromHex(): ByteArray = HexFormat.of().parseHex(this)

const val LABEL = "axonory/e2ee-experiment/2/"

/** The first 80 bits of a digest in base32, for a person to compare or to write down. */
fun shortCode(digest: ByteArray): String {
    var bits = java.math.BigInteger(1, digest.copyOf(10))
    val letters = CharArray(16)
    for (index in letters.indices.reversed()) {
        letters[index] = "abcdefghijklmnopqrstuvwxyz234567"[bits.toInt() and 31]
        bits = bits shr 5
    }
    return letters.concatToString().chunked(4).joinToString("-")
}
