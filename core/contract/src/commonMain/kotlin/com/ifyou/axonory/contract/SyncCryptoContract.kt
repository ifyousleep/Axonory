package com.ifyou.axonory.contract

import com.ifyou.axonory.crypto.BlobHeader
import com.ifyou.axonory.crypto.EnvelopeHeader
import com.ifyou.axonory.crypto.FoundObject
import com.ifyou.axonory.crypto.RecoveryKey
import com.ifyou.axonory.crypto.SyncCipher
import com.ifyou.axonory.crypto.SyncCryptoException
import com.ifyou.axonory.crypto.SyncFormat
import com.ifyou.axonory.crypto.SyncHeader
import com.ifyou.axonory.crypto.SyncPrimitives
import com.ifyou.axonory.crypto.SyncRefusal
import com.ifyou.axonory.crypto.VaultKey
import com.ifyou.axonory.crypto.WrapSelection
import com.ifyou.axonory.crypto.WrappedKeys

/**
 * What the library of every platform must do: open the same independent vectors, write the same bytes around the
 * ciphertext and refuse the same damage. Synthetic keys only.
 */
object SyncCryptoContract {
    @Throws(IllegalStateException::class)
    fun verify(primitives: SyncPrimitives) {
        derivation(primitives)
        randomness(primitives)
        vectors(primitives)
        layout(primitives)
        recoveryKeys(primitives)
        refusals(primitives)
        sizes(primitives)
        selection(primitives)
    }

    /**
     * A new store with a note that this platform has just sealed, as lines of text for the other one.
     * The synthetic recovery key travels with them, which real code never does.
     */
    @Throws(IllegalStateException::class)
    fun writeExchange(primitives: SyncPrimitives, device: String): String {
        val cipher = SyncCipher(primitives)
        val recovery = RecoveryKey.generate(primitives)
        val key = VaultKey.generate(primitives)
        return exchange(cipher, recovery, key, cipher.wrap(key, recovery, VAULT, INCARNATION, "wrap", 1), device)
    }

    /** A note of this [device] in the store of [text], whose key comes only from the recovery key in it. */
    @Throws(IllegalStateException::class)
    fun answerExchange(primitives: SyncPrimitives, device: String, text: String): String {
        val (words, wrap) = text.trim().lines()
        val cipher = SyncCipher(primitives)
        val recovery = checkNotNull(RecoveryKey.parse(words)) { "exchange: recovery key" }
        val key = cipher.unwrap(recovery, VAULT, INCARNATION, "wrap", bytes(wrap))
        return exchange(cipher, recovery, key, bytes(wrap), device)
    }

    private fun exchange(cipher: SyncCipher, recovery: RecoveryKey, key: VaultKey, wrap: ByteArray, device: String): String {
        val note = cipher.seal(key, EnvelopeHeader(VAULT, INCARNATION, "note", "pub", listOf("genesis")), plainOf(device))
        return listOf(recovery.reveal(), hex(wrap), hex(note)).joinToString("\n")
    }

    @Throws(IllegalStateException::class)
    fun readExchange(primitives: SyncPrimitives, device: String, text: String) {
        val (words, wrap, note) = text.trim().lines()
        val cipher = SyncCipher(primitives)
        val recovery = checkNotNull(RecoveryKey.parse(words)) { "exchange: recovery key" }
        val key = cipher.unwrap(recovery, VAULT, INCARNATION, "wrap", bytes(wrap))
        same(plainOf(device), cipher.open(key, VAULT, INCARNATION, "note", bytes(note)).plain, "exchange: note of $device")
        val stranger = RecoveryKey.generate(primitives)
        refused(SyncRefusal.AUTHENTICATION, "exchange: another key") {
            cipher.unwrap(stranger, VAULT, INCARNATION, "wrap", bytes(wrap))
        }
    }

    private const val VAULT = "vault-a"
    private const val INCARNATION = "inc-1"

    private fun plainOf(device: String) = "synthetic note of $device".encodeToByteArray()

    /** Cases 1 and 3 of RFC 5869, appendix A. The second has neither salt nor info. */
    private fun derivation(primitives: SyncPrimitives) {
        val secret = ByteArray(22) { 0x0b }
        same(
            bytes("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"),
            primitives.hkdfSha256(secret, bytes("000102030405060708090a0b0c"), bytes("f0f1f2f3f4f5f6f7f8f9"), 42),
            "RFC 5869 case 1",
        )
        same(
            bytes("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8"),
            primitives.hkdfSha256(secret, ByteArray(0), ByteArray(0), 42),
            "RFC 5869 case 3",
        )
    }

    private fun randomness(primitives: SyncPrimitives) {
        val drawn = List(64) { hex(checkNotNull(primitives.randomBytes(32))) }
        check(drawn.all { it.length == 64 } && drawn.toSet().size == drawn.size) { "random bytes repeat" }
        val sealed = List(64) { hex(checkNotNull(primitives.seal(ByteArray(32), ByteArray(0), ByteArray(0)))) }
        check(sealed.all { it.length == 56 } && sealed.map { it.take(24) }.toSet().size == sealed.size) { "nonces repeat" }
    }

    private fun vectors(primitives: SyncPrimitives) {
        val cipher = SyncCipher(primitives)
        for (vector in objectVectors) {
            val opened = cipher.open(key(vector.key), vector.vault, vector.incarnation, vector.objectId, bytes(vector.sealed))
            same(bytes(vector.plain), opened.plain, vector.name)
            when (val header = opened.header) {
                is EnvelopeHeader -> {
                    check(header.publicationId == vector.publicationId && header.parents == vector.parents) { "${vector.name}: header" }
                }

                is BlobHeader -> check(header.blobId == vector.blobId) { "${vector.name}: header" }

                else -> error("${vector.name}: kind")
            }
        }
        for (vector in wrapVectors) {
            val recovery = RecoveryKey.of(bytes(vector.recovery))
            val opened = cipher.unwrap(recovery, vector.vault, vector.incarnation, vector.objectId, bytes(vector.sealed))
            check(opened.sameAs(key(vector.key))) { "${vector.name}: key" }
        }
    }

    /** With the salt of a vector, this platform writes its bytes up to the nonce, which no library lets a caller choose here. */
    private fun layout(primitives: SyncPrimitives) {
        for (vector in objectVectors) {
            val sealed = SyncCipher(Salted(primitives, bytes(vector.salt))).seal(key(vector.key), vector.header(), bytes(vector.plain))
            sameLayout(bytes(vector.sealed), sealed, SyncFormat.NONCE_BYTES + vector.plain.length / 2 + SyncFormat.TAG_BYTES, vector.name)
        }
        for (vector in wrapVectors) {
            val sealed = SyncCipher(Salted(primitives, bytes(vector.salt))).wrap(
                key(vector.key),
                RecoveryKey.of(bytes(vector.recovery)),
                vector.vault,
                vector.incarnation,
                vector.objectId,
                vector.generation,
            )
            sameLayout(bytes(vector.sealed), sealed, SyncFormat.NONCE_BYTES + SyncFormat.KEY_BYTES + SyncFormat.TAG_BYTES, vector.name)
        }
    }

    private fun sameLayout(expected: ByteArray, found: ByteArray, sealed: Int, name: String) {
        check(expected.size == found.size) { "$name: size" }
        same(expected.copyOf(expected.size - sealed), found.copyOf(found.size - sealed), "$name: header")
        check(!expected.contentEquals(found)) { "$name: the nonce must be fresh" }
    }

    private fun recoveryKeys(primitives: SyncPrimitives) {
        for ((hex, words) in listOf(
            "00000000000000000000000000000000" to "0000-0000-0000-0000-0000-0000-000",
            "ffffffffffffffffffffffffffffffff" to "7ZZZ-ZZZZ-ZZZZ-ZZZZ-ZZZZ-ZZZZ-ZZ*",
            "000102030405060708090a0b0c0d0e0f" to "0004-1061-050R-3GG2-8A1C-60T3-GF6",
            "00112233445566778899aabbccddeeff" to "0024-H36H-2NCS-VRH6-DAQF-6DVV-QZW",
        )) {
            val key = RecoveryKey.of(bytes(hex))
            check(key.reveal() == words) { "recovery key $hex" }
            check(RecoveryKey.parse(words.lowercase())?.reveal() == words) { "recovery key $hex typed" }
        }
        check(RecoveryKey.generate(primitives).reveal() != RecoveryKey.generate(primitives).reveal()) { "recovery keys repeat" }
    }

    private fun refusals(primitives: SyncPrimitives) {
        val cipher = SyncCipher(primitives)
        val key = VaultKey.generate(primitives)
        val recovery = RecoveryKey.generate(primitives)
        val header = EnvelopeHeader(VAULT, INCARNATION, "obj", "pub", listOf("one", "two"))
        val sealed = cipher.seal(key, header, "synthetic".encodeToByteArray())
        val wrapped = cipher.wrap(key, recovery, VAULT, INCARNATION, "wrap", 1)

        refused(SyncRefusal.AUTHENTICATION, "another vault key") {
            cipher.open(VaultKey.generate(primitives), VAULT, INCARNATION, "obj", sealed)
        }
        refused(SyncRefusal.AUTHENTICATION, "another recovery key") {
            cipher.unwrap(RecoveryKey.generate(primitives), VAULT, INCARNATION, "wrap", wrapped)
        }
        refused(SyncRefusal.CONTEXT, "another name") { cipher.open(key, VAULT, INCARNATION, "other", sealed) }
        refused(SyncRefusal.CONTEXT, "another incarnation") { cipher.open(key, VAULT, "inc-2", "obj", sealed) }
        refused(SyncRefusal.CONTEXT, "another vault") { cipher.open(key, "vault-b", INCARNATION, "obj", sealed) }
        // No byte may change, wherever it lies, and no end may be cut off or added.
        for (index in sealed.indices) {
            refused(null, "object byte $index") {
                cipher.open(key, VAULT, INCARNATION, "obj", sealed.flipped(index))
            }
        }
        for (index in wrapped.indices) {
            refused(null, "wrap byte $index") { cipher.unwrap(recovery, VAULT, INCARNATION, "wrap", wrapped.flipped(index)) }
        }
        for (size in sealed.indices) {
            refused(null, "object cut to $size") {
                cipher.open(key, VAULT, INCARNATION, "obj", sealed.copyOf(size))
            }
        }
        for (size in wrapped.indices) {
            refused(null, "wrap cut to $size") { cipher.unwrap(recovery, VAULT, INCARNATION, "wrap", wrapped.copyOf(size)) }
        }
        refused(SyncRefusal.AUTHENTICATION, "object with a tail") { cipher.open(key, VAULT, INCARNATION, "obj", sealed + 0) }
        refused(SyncRefusal.MALFORMED, "wrap with a tail") { cipher.unwrap(recovery, VAULT, INCARNATION, "wrap", wrapped + 0) }
    }

    private fun sizes(primitives: SyncPrimitives) {
        val cipher = SyncCipher(primitives)
        val key = VaultKey.generate(primitives)
        val longest = "я".repeat(SyncFormat.MAX_ID_BYTES / 2)
        val header = EnvelopeHeader(longest, longest, longest, longest, List(SyncFormat.MAX_PARENTS) { longest })
        val overhead = cipher.seal(key, header, ByteArray(0)).size
        val largest = ByteArray(SyncFormat.MAX_OBJECT_BYTES - overhead) { it.toByte() }
        val sealed = cipher.seal(key, header, largest)
        check(sealed.size == SyncFormat.MAX_OBJECT_BYTES) { "the largest object has ${sealed.size} bytes" }
        same(largest, cipher.open(key, longest, longest, longest, sealed).plain, "the largest object")
        refused(SyncRefusal.TOO_LARGE, "one byte more") { cipher.seal(key, header, ByteArray(largest.size + 1)) }
        refused(SyncRefusal.TOO_LARGE, "one byte more to read") { cipher.open(key, longest, longest, longest, sealed + 0) }
    }

    private fun selection(primitives: SyncPrimitives) {
        val cipher = SyncCipher(primitives)
        val key = VaultKey.generate(primitives)
        val old = RecoveryKey.generate(primitives)
        val new = RecoveryKey.generate(primitives)
        val wraps = listOf(
            FoundObject("w1", cipher.wrap(key, old, VAULT, INCARNATION, "w1", 1)),
            FoundObject("w2", cipher.wrap(key, new, VAULT, INCARNATION, "w2", 2)),
        )
        val keys = WrappedKeys.among(wraps, VAULT, INCARNATION)
        val opened = keys.select(cipher, new) as? WrapSelection.Opened ?: error("the highest generation must open")
        check(opened.vault.key.sameAs(key) && opened.vault.generation == 2L && opened.leftovers == setOf("w1")) { "selection" }
        check(keys.select(cipher, old) === WrapSelection.CannotOpen) { "an old recovery key must not bring back an old generation" }
    }

    private class Salted(private val real: SyncPrimitives, private val salt: ByteArray) : SyncPrimitives by real {
        override fun randomBytes(size: Int) = salt.also { check(it.size == size) { "salt" } }
    }

    private fun ObjectVector.header(): SyncHeader = when (val blob = blobId) {
        null -> EnvelopeHeader(vault, incarnation, objectId, checkNotNull(publicationId), parents)
        else -> BlobHeader(vault, incarnation, objectId, blob)
    }

    /** A null reason accepts any: which check notices a changed byte depends on where the byte lies. */
    private fun refused(reason: SyncRefusal?, what: String, work: () -> Unit) {
        val found = try {
            work()
            null
        } catch (error: SyncCryptoException) {
            error.refusal
        }
        check(found != null && (reason == null || found == reason)) { "$what: expected ${reason ?: "a refusal"}, found $found" }
    }

    private fun same(expected: ByteArray, found: ByteArray?, what: String) =
        check(found != null && expected.contentEquals(found)) { "$what: other bytes" }

    private fun key(hex: String) = checkNotNull(VaultKey.restore(bytes(hex)))

    private fun ByteArray.flipped(index: Int) = copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }

    @OptIn(ExperimentalStdlibApi::class)
    private fun hex(bytes: ByteArray) = bytes.toHexString()

    @OptIn(ExperimentalStdlibApi::class)
    private fun bytes(hex: String) = hex.hexToByteArray()
}
