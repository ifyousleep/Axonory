package com.ifyou.axonory.e2ee

/** Codes from 0xE0 belong to experiments. The suite 1 of the proposal is not among them: CryptoKit has no XAES-256-GCM. */
enum class Suite(val code: Int) {
    /** The body is one HPKE message to a key pair that is derived from the epoch secret. */
    HPKE_EPOCH(0xE1),

    /** HKDF-SHA256 with a random 256-bit salt gives a key for one AES-256-GCM message. */
    HKDF_GCM(0xE2),
}

enum class Form(val code: Int) { OBJECT(1), CONTROL(2) }

/** Where an object lies. All of it is authenticated, so an object does not open anywhere else. */
class Place(val vault: String, val incarnation: String, val id: String)

private val MAGIC = "AXE1".encodeToByteArray()
const val EPOCH_ID_SIZE = 16
const val HEADER_SIZE = 4 + 1 + 1 + EPOCH_ID_SIZE
const val SLOTS = 16
const val SLOT_SIZE = KEY_SIZE + KEY_SIZE + 16
const val LEAST_PLAIN = 4096
const val LARGEST = 5 * 1024 * 1024

/**
 * The signer and the control record have fixed places in front of the body.
 * A reader needs both to find the public key, before it may trust any byte of the body.
 */
class Statement(val author: Id, val control: Id, val body: ByteArray, val signature: ByteArray, associated: ByteArray) {
    val signed = signedBytes(associated, author, control, body)

    /** Identity of what was said. The bytes of the envelope are not signed, so they cannot serve for this. */
    val digest = Id(sha256(signed))

    companion object {
        fun signedBytes(associated: ByteArray, author: Id, control: Id, body: ByteArray) =
            joined("signature", associated, author.bytes, control.bytes, body)
    }
}

class Draft(val author: Id, val control: Id, val body: ByteArray)

class EpochKey(val id: Id, val secret: ByteArray) {
    init {
        require(secret.size == KEY_SIZE)
    }

    fun commitment(crypto: Crypto) = Id(crypto.hkdfSha256(secret, ByteArray(0), joined("commitment", id.bytes), 32))

    override fun equals(other: Any?) = other is EpochKey && id == other.id && secret.contentEquals(other.secret)

    override fun hashCode() = id.hashCode()

    companion object {
        fun fresh() = EpochKey(Id(randomBytes(EPOCH_ID_SIZE)), randomBytes(KEY_SIZE))
    }
}

class Envelope private constructor(
    val place: Place,
    val suite: Suite,
    val form: Form,
    val epoch: Id,
    private val header: ByteArray,
    private val slots: ByteArray,
    private val sealed: ByteArray,
) {
    private val slotContext = context(place, header, "slot")
    private val associated = context(place, header, "body", if (form == Form.CONTROL) sha256(slots) else ByteArray(0))

    /** A key from a slot is only a candidate. Anyone who knows the public key can make such a slot. */
    fun candidates(crypto: Crypto, secret: ByteArray): List<EpochKey> = (0 until slots.size / SLOT_SIZE).mapNotNull { index ->
        val slot = slots.copyOfRange(index * SLOT_SIZE, (index + 1) * SLOT_SIZE)
        crypto.hpkeOpen(secret, slotContext, slot)?.let { EpochKey(epoch, it) }
    }

    /** Null when the key or anything authenticated does not fit. The signature is still unchecked. */
    fun open(crypto: Crypto, key: EpochKey): Statement? {
        if (key.id != epoch) return null
        val plain = when (suite) {
            Suite.HPKE_EPOCH -> crypto.hpkeOpen(objectSecret(crypto, key), associated, sealed)

            Suite.HKDF_GCM -> if (sealed.size < KEY_SIZE) {
                null
            } else {
                val salt = sealed.copyOfRange(0, KEY_SIZE)
                crypto.gcmOpen(messageKey(crypto, key, salt), associated, sealed.copyOfRange(KEY_SIZE, sealed.size))
            }
        } ?: return null
        return unpack(plain, associated)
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

        private fun objectSecret(crypto: Crypto, key: EpochKey) =
            crypto.hkdfSha256(key.secret, ByteArray(0), joined("object-secret", key.id.bytes), KEY_SIZE)

        private fun messageKey(crypto: Crypto, key: EpochKey, salt: ByteArray) =
            crypto.hkdfSha256(key.secret, salt, joined("message-key", key.id.bytes), KEY_SIZE)

        private fun header(suite: Suite, form: Form, epoch: Id) = Writer().raw(MAGIC).u8(suite.code).u8(form.code).raw(epoch).bytes()

        /** [recipients] is null for an object. For a control record the slots that are left go to keys that nobody has. */
        fun seal(
            crypto: Crypto,
            suite: Suite,
            place: Place,
            key: EpochKey,
            seed: ByteArray,
            draft: Draft,
            recipients: List<ByteArray>? = null,
        ): ByteArray {
            val form = if (recipients == null) Form.OBJECT else Form.CONTROL
            val header = header(suite, form, key.id)
            val slots = recipients?.let { slots(crypto, it, context(place, header, "slot"), key) } ?: ByteArray(0)
            val associated = context(place, header, "body", if (form == Form.CONTROL) sha256(slots) else ByteArray(0))
            val signature = crypto.sign(seed, Statement.signedBytes(associated, draft.author, draft.control, draft.body))
            val plain = pack(draft, signature)
            val sealed = when (suite) {
                Suite.HPKE_EPOCH -> crypto.hpkeSeal(crypto.agreementPublic(objectSecret(crypto, key)), associated, plain)

                Suite.HKDF_GCM -> {
                    val salt = randomBytes(KEY_SIZE)
                    salt + crypto.gcmSeal(messageKey(crypto, key, salt), associated, plain)
                }
            }
            return (header + slots + sealed).also { require(it.size <= LARGEST) }
        }

        private fun slots(crypto: Crypto, recipients: List<ByteArray>, info: ByteArray, key: EpochKey): ByteArray {
            require(recipients.size <= SLOTS)
            val real = recipients.map { crypto.hpkeSeal(it, info, key.secret) }
            val decoys = List(SLOTS - real.size) {
                crypto.hpkeSeal(crypto.agreementPublic(crypto.agreementSecret()), info, randomBytes(KEY_SIZE))
            }
            return (real + decoys).shuffled(java.security.SecureRandom()).fold(ByteArray(0)) { all, slot ->
                check(slot.size == SLOT_SIZE)
                all + slot
            }
        }

        fun parse(place: Place, bytes: ByteArray): Envelope {
            if (bytes.size > LARGEST) throw Malformed("size")
            val reader = Reader(bytes)
            if (!reader.raw(MAGIC.size).contentEquals(MAGIC)) throw Malformed("magic")
            val suiteCode = reader.u8()
            val suite = Suite.entries.find { it.code == suiteCode } ?: throw Malformed("suite")
            val formCode = reader.u8()
            val form = Form.entries.find { it.code == formCode } ?: throw Malformed("form")
            val epoch = reader.id(EPOCH_ID_SIZE)
            val slots = if (form == Form.CONTROL) reader.raw(SLOTS * SLOT_SIZE) else ByteArray(0)
            return Envelope(place, suite, form, epoch, bytes.copyOf(HEADER_SIZE), slots, reader.raw(reader.left))
        }

        private const val FRAME = 4 + 16 + 32 + SIGNATURE_SIZE

        private fun pack(draft: Draft, signature: ByteArray): ByteArray {
            val content = Writer().u32(draft.body.size).raw(draft.author).raw(draft.control).raw(draft.body).raw(signature).bytes()
            return content.copyOf(padded(content.size))
        }

        private fun unpack(plain: ByteArray, associated: ByteArray): Statement? {
            if (plain.size < LEAST_PLAIN) return null
            val reader = Reader(plain)
            val size = reader.u32()
            if (size < 0 || size > plain.size - FRAME || plain.size != padded(size + FRAME)) return null
            val author = reader.id(16)
            val control = reader.id(32)
            val body = reader.raw(size)
            val signature = reader.raw(SIGNATURE_SIZE)
            if (reader.raw(reader.left).any { it != 0.toByte() }) return null
            return Statement(author, control, body, signature, associated)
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
