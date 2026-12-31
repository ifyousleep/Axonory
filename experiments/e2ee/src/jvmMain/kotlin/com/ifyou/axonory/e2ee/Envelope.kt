package com.ifyou.axonory.e2ee

/**
 * The only suite: HPKE base mode with DHKEM(X25519, HKDF-SHA256), HKDF-SHA256 and AES-256-GCM, then Ed25519, HKDF-SHA256, SHA-256.
 * Codes from 0xE0 belong to experiments. 0xE1 and 0xE2 were the first round.
 */
const val SUITE_CODE = 0xE3

enum class Form(val code: Int) {
    /** Sealed with the epoch key, signed by a device on the inside. */
    OBJECT(1),

    /** Starts an epoch. Signed by the recovery key on the outside, so it is checked before anything is decrypted. */
    RECOVERY(2),
}

/** Where an object lies. All of it is authenticated, so an object does not open anywhere else. */
class Place(val vault: String, val incarnation: String, val id: String)

private val MAGIC = "AXE1".encodeToByteArray()
const val EPOCH_ID_SIZE = 16
const val DEVICE_ID_SIZE = 16
const val HEADER_SIZE = 4 + 1 + 1 + EPOCH_ID_SIZE

/** Encapsulated key, epoch secret, tag. The first slot is for the one device that goes on, the second for the recovery key. */
const val SLOT_SIZE = KEY_SIZE + KEY_SIZE + 16
const val SLOTS_SIZE = 2 * SLOT_SIZE
const val LEAST_PLAIN = 4096
const val LARGEST = 5 * 1024 * 1024

class EpochKey(val id: Id, val secret: ByteArray) {
    init {
        require(secret.size == KEY_SIZE)
    }

    fun commitment(crypto: Crypto) = Id(crypto.hkdfSha256(secret, ByteArray(0), joined("commitment", id.bytes), 32))

    /** The X25519 secret to which everything in this epoch is sealed. */
    fun objectSecret(crypto: Crypto) = crypto.hkdfSha256(secret, ByteArray(0), joined("object-secret", id.bytes), KEY_SIZE)

    override fun equals(other: Any?) = other is EpochKey && id == other.id && secret.contentEquals(other.secret)

    override fun hashCode() = id.hashCode()

    companion object {
        fun fresh() = EpochKey(Id(randomBytes(EPOCH_ID_SIZE)), randomBytes(KEY_SIZE))
    }
}

/**
 * Bytes whose signature has been checked. Only this file makes them, and [Body.parse] takes nothing else,
 * so no body can be parsed before its signature.
 */
sealed interface Verified {
    val author: Id
    val digest: Id
    val body: ByteArray
}

private class Checked(override val author: Id, override val digest: Id, override val body: ByteArray) : Verified

/** Decrypted and unchecked. Only the author at its fixed place can be read, to find the key. */
class Claim(private val associated: ByteArray, content: ByteArray) {
    val author = Id(content.copyOf(DEVICE_ID_SIZE))
    private val signature = content.copyOfRange(DEVICE_ID_SIZE, SIZE)
    private val body = content.copyOfRange(SIZE, content.size)

    fun verify(crypto: Crypto, signing: Id): Verified? {
        val signed = signedBytes(associated, author, body)
        return if (crypto.verify(signing.bytes, signed, signature)) Checked(author, Id(sha256(signed)), body) else null
    }

    companion object {
        const val SIZE = DEVICE_ID_SIZE + SIGNATURE_SIZE

        /** Not over the envelope: every member can encrypt a signed statement again, and that says nothing new. */
        fun signedBytes(associated: ByteArray, author: Id, body: ByteArray) = joined("statement", associated, author.bytes, body)
    }
}

sealed class Envelope(val place: Place, val epoch: Id) {
    /** Of a device. */
    class Object(place: Place, epoch: Id, private val associated: ByteArray, private val sealed: ByteArray) : Envelope(place, epoch) {
        /** Null when the key, the place or any byte does not fit. */
        fun open(crypto: Crypto, key: EpochKey): Claim? {
            if (key.id != epoch) return null
            val content = unseal(crypto, key, associated, sealed) ?: return null
            return if (content.size < Claim.SIZE) null else Claim(associated, content)
        }
    }

    /** Exists only with a right signature of the recovery key, see [read]. */
    class Recovery internal constructor(
        place: Place,
        epoch: Id,
        val digest: Id,
        private val slotContext: ByteArray,
        private val slots: ByteArray,
        private val associated: ByteArray,
        private val sealed: ByteArray,
    ) : Envelope(place, epoch) {
        fun key(crypto: Crypto, secret: ByteArray): EpochKey? = (0 until SLOTS_SIZE step SLOT_SIZE).firstNotNullOfOrNull {
            crypto.hpkeOpen(secret, slotContext, slots.copyOfRange(it, it + SLOT_SIZE))
        }?.let { if (it.size == KEY_SIZE) EpochKey(epoch, it) else null }

        fun open(crypto: Crypto, key: EpochKey): Verified? {
            if (key.id != epoch) return null
            return unseal(crypto, key, associated, sealed)?.let { Checked(NO_DEVICE, digest, it) }
        }
    }

    companion object {
        private fun context(place: Place, header: ByteArray, purpose: String, more: ByteArray = ByteArray(0)) = joined(
            purpose,
            header,
            place.vault.encodeToByteArray(),
            place.incarnation.encodeToByteArray(),
            place.id.encodeToByteArray(),
            more,
        )

        private fun header(form: Form, epoch: Id) = Writer().raw(MAGIC).u8(SUITE_CODE).u8(form.code).raw(epoch).bytes()

        fun seal(crypto: Crypto, place: Place, key: EpochKey, seed: ByteArray, author: Id, body: ByteArray): ByteArray {
            val header = header(Form.OBJECT, key.id)
            val associated = context(place, header, "body")
            val signature = crypto.sign(seed, Claim.signedBytes(associated, author, body))
            check(signature.size == SIGNATURE_SIZE)
            return (header + seal(crypto, key, associated, author.bytes + signature + body)).also { require(it.size <= LARGEST) }
        }

        /** [device] and [recovery] are public X25519 keys, [seed] belongs to the recovery key. */
        fun sealRecovery(
            crypto: Crypto,
            place: Place,
            key: EpochKey,
            seed: ByteArray,
            device: ByteArray,
            recovery: ByteArray,
            body: ByteArray,
        ): ByteArray {
            val header = header(Form.RECOVERY, key.id)
            val info = context(place, header, "slot")
            val slots = crypto.hpkeSeal(device, info, key.secret) + crypto.hpkeSeal(recovery, info, key.secret)
            check(slots.size == SLOTS_SIZE)
            val content = header + slots + seal(crypto, key, context(place, header, "body", sha256(slots)), body)
            val bytes = content + crypto.sign(seed, context(place, header, "recovery-record", sha256(content)))
            return bytes.also { require(it.size <= LARGEST) }
        }

        /**
         * Null is junk, which counts like an object that is not there. This loses nothing: whoever can damage an object
         * can also withhold it, and the numbers, frontiers and memory of the devices show both.
         */
        fun read(crypto: Crypto, place: Place, bytes: ByteArray, recovery: Id): Envelope? {
            if (bytes.size > LARGEST || bytes.size < HEADER_SIZE) return null
            val header = bytes.copyOf(HEADER_SIZE)
            val epoch = Id(header.copyOfRange(HEADER_SIZE - EPOCH_ID_SIZE, HEADER_SIZE))
            if (header.contentEquals(header(Form.OBJECT, epoch))) {
                return Object(place, epoch, context(place, header, "body"), bytes.copyOfRange(HEADER_SIZE, bytes.size))
            }
            val end = bytes.size - SIGNATURE_SIZE
            if (!header.contentEquals(header(Form.RECOVERY, epoch)) || end < HEADER_SIZE + SLOTS_SIZE) return null
            val signed = context(place, header, "recovery-record", sha256(bytes.copyOf(end)))
            if (!crypto.verify(recovery.bytes, signed, bytes.copyOfRange(end, bytes.size))) return null
            val slots = bytes.copyOfRange(HEADER_SIZE, HEADER_SIZE + SLOTS_SIZE)
            return Recovery(
                place,
                epoch,
                Id(sha256(signed)),
                context(place, header, "slot"),
                slots,
                context(place, header, "body", sha256(slots)),
                bytes.copyOfRange(HEADER_SIZE + SLOTS_SIZE, end),
            )
        }

        private fun seal(crypto: Crypto, key: EpochKey, associated: ByteArray, content: ByteArray): ByteArray {
            val plain = Writer().blob(content).bytes()
            return crypto.hpkeSeal(crypto.agreementPublic(key.objectSecret(crypto)), associated, plain.copyOf(padded(plain.size)))
        }

        private fun unseal(crypto: Crypto, key: EpochKey, associated: ByteArray, sealed: ByteArray): ByteArray? {
            val plain = crypto.hpkeOpen(key.objectSecret(crypto), associated, sealed) ?: return null
            if (plain.size < LEAST_PLAIN) return null
            val reader = Reader(plain)
            val size = reader.u32()
            if (size < 0 || size > plain.size - 4 || plain.size != padded(size + 4)) return null
            val content = reader.raw(size)
            return if (reader.raw(reader.left).all { it == 0.toByte() }) content else null
        }

        /** Padmé: the last bits of a length become zero, so a length tells at most O(log log n) bits. */
        fun padded(size: Int): Int {
            if (size <= LEAST_PLAIN) return LEAST_PLAIN
            val exponent = 31 - size.countLeadingZeroBits()
            val kept = 32 - exponent.countLeadingZeroBits()
            val mask = (1 shl (exponent - kept)) - 1
            return (size + mask) and mask.inv()
        }
    }
}
