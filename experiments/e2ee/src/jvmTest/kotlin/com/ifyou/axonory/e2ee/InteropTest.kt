package com.ifyou.axonory.e2ee

import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Each library reads what the other has written. */
class InteropTest {
    private fun pairs() = Bench.cryptos.flatMap { a -> Bench.cryptos.filter { it !== a }.map { a to it } }

    private val sizes = listOf(0, 1, 15, 16, 17, 255, 4096, 70_000)

    @Test
    fun hpke() {
        for ((writer, reader) in pairs()) {
            val secret = reader.agreementSecret()
            val public = reader.agreementPublic(secret)
            assertContentEquals(public, writer.agreementPublic(secret))
            for (size in sizes) {
                val plain = randomBytes(size)
                val info = randomBytes(size.coerceAtMost(4096))
                val sealed = writer.hpkeSeal(public, info, plain)
                assertEquals(32 + size + 16, sealed.size)
                assertContentEquals(plain, reader.hpkeOpen(secret, info, sealed))
                assertNull(reader.hpkeOpen(secret, info + 1, sealed))
                assertNull(reader.hpkeOpen(reader.agreementSecret(), info, sealed))
                sealed[sealed.size / 2] = (sealed[sealed.size / 2] + 1).toByte()
                assertNull(reader.hpkeOpen(secret, info, sealed))
            }
            Bench.ran("HPKE ${writer.name} -> ${reader.name}, ${sizes.size} sizes")
        }
    }

    @Test
    fun hkdf() {
        for ((writer, reader) in pairs()) {
            for (size in sizes) {
                val key = randomBytes(32)
                val salt = randomBytes(size % 64)
                val info = randomBytes(size)
                assertContentEquals(writer.hkdfSha256(key, salt, info, 77), reader.hkdfSha256(key, salt, info, 77))
            }
        }
        Bench.ran("HKDF-SHA256 between ${Bench.cryptos.map { it.name }}")
    }

    @Test
    fun signatures() {
        for ((writer, reader) in pairs()) {
            for (size in sizes) {
                val seed = writer.signingSeed()
                val public = writer.signingPublic(seed)
                assertContentEquals(public, reader.signingPublic(seed))
                val message = randomBytes(size)
                val signature = writer.sign(seed, message)
                assertTrue(reader.verify(public, message, signature))
                assertFalse(reader.verify(public, message + 1, signature))
                assertFalse(reader.verify(reader.signingPublic(reader.signingSeed()), message, signature))
                assertFalse(reader.verify(public, message, signature.copyOf(63)))
            }
        }
        // Nothing may rely on equal signatures. RFC 8032 signs deterministically, but Apple documents random ones for CryptoKit.
        val seed = randomBytes(32)
        val twice = Bench.cryptos.associate { it.name to it.sign(seed, seed).contentEquals(it.sign(seed, seed)) }
        Bench.ran("Ed25519 between ${Bench.cryptos.map { it.name }}, same signature twice: $twice")
    }

    /** Files that each library has written once. They fix the bytes for a later run on a Mac or a phone. */
    @Test
    fun fixtures() {
        if (System.getProperty("record").toBoolean()) record()
        val files = folder.listFiles { it: File -> it.extension == "axe" }!!.sorted()
        assertEquals(4, files.size)
        for (file in files) {
            for (crypto in Bench.cryptos) {
                val signing = Id(crypto.signingPublic(SEED))
                val envelope = Envelope.read(crypto, PLACE, file.readBytes(), signing)
                val expected = if (envelope is Envelope.Recovery) RECORD else NOTE
                val verified = if (envelope is Envelope.Recovery) {
                    assertEquals(4390, file.length())
                    assertEquals(KEY, envelope.key(crypto, DEVICE))
                    assertEquals(KEY, envelope.key(crypto, OTHER))
                    envelope.open(crypto, KEY)
                } else {
                    assertEquals(4166, file.length())
                    (envelope as Envelope.Object).open(crypto, KEY)!!.verify(crypto, signing)
                }
                assertContentEquals(expected.bytes(), assertNotNull(verified).body)
                assertContentEquals(expected.bytes(), Body.parse(verified).bytes())
            }
        }
        Bench.ran("fixtures: ${files.size} files read by ${Bench.cryptos.map { it.name }}")
    }

    /** Everything without randomness, computed again by each library and compared with the recorded values. */
    @Test
    fun knownAnswers() {
        if (System.getProperty("record").toBoolean()) record()
        val answers = JsonParser.parseString(File(folder, "answers.json").readText()).asJsonObject
        for (crypto in Bench.cryptos) {
            val now = answers(crypto)
            assertEquals(now.keys, answers.keySet())
            for ((name, value) in now) assertEquals(answers[name].asString, value, "$name, ${crypto.name}")
        }
        Bench.ran("${answers.size()} known answers computed by ${Bench.cryptos.map { it.name }}")
    }

    private fun answers(crypto: Crypto): Map<String, String> {
        val paper = RecoverySecret(crypto, ByteArray(32) { 13 })
        val code = Code("pairing-vault", "pairing-incarnation", ByteArray(32) { 14 }, 0, recovery = paper.signingPublic)
        val signing = Id(crypto.signingPublic(SEED))
        val guest = Request(Member(signing, "phone"), Id(crypto.agreementPublic(DEVICE)))
        val channel = crypto.hkdfSha256(code.secret, ByteArray(0), joined("pairing-secret", code.session), KEY_SIZE)
        val associated = joined("body", "header".encodeToByteArray(), ByteArray(0))
        return mapOf(
            "joined(body, 'header', '')" to associated.toHex(),
            "commitment" to KEY.commitment(crypto).bytes.toHex(),
            "object-secret" to KEY.objectSecret(crypto).toHex(),
            "object-secret public" to crypto.agreementPublic(KEY.objectSecret(crypto)).toHex(),
            "device signing public" to signing.bytes.toHex(),
            "device id" to guest.member.id.bytes.toHex(),
            "device agreement public" to guest.agreement.bytes.toHex(),
            "change body" to NOTE.bytes().toHex(),
            "recover body" to RECORD.bytes().toHex(),
            "statement digest" to sha256(Claim.signedBytes(associated, AUTHOR, NOTE.bytes())).toHex(),
            "recovery signing public" to paper.signingPublic.bytes.toHex(),
            "recovery agreement public" to paper.agreementPublic.bytes.toHex(),
            "vault alias" to paper.vault,
            "incarnation alias" to paper.incarnation,
            "pairing session" to code.session.toHex(),
            "pairing channel public" to crypto.agreementPublic(channel).toHex(),
            "check code" to checkCode(code, paper.signingPublic, guest),
            "mark of 32 bytes 01" to shortCode(ByteArray(32) { 1 }),
            "padded" to listOf(0, 4096, 4097, 5000, 100_000, 4_194_600).joinToString(" ") { "${Envelope.padded(it)}" },
        )
    }

    private fun record() {
        folder.mkdirs()
        for (crypto in Bench.cryptos) {
            val slots = listOf(DEVICE, OTHER).map { crypto.agreementPublic(it) }
            File(folder, "${crypto.name}-object.axe").writeBytes(Envelope.seal(crypto, PLACE, KEY, SEED, AUTHOR, NOTE.bytes()))
            File(folder, "${crypto.name}-recovery.axe")
                .writeBytes(Envelope.sealRecovery(crypto, PLACE, KEY, SEED, slots[0], slots[1], RECORD.bytes()))
        }
        val json = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
        File(folder, "answers.json").writeText(json.toJson(answers(TinkCrypto)) + "\n")
    }

    /** Synthetic and public on purpose. */
    private companion object {
        val folder = File(System.getProperty("fixtures"))
        val PLACE = Place("fixture-vault", "fixture-incarnation", "fixture-object")
        val KEY = EpochKey(Id(ByteArray(16) { 1 }), ByteArray(32) { 2 })
        val SEED = ByteArray(32) { 3 }
        val DEVICE = ByteArray(32) { 4 }
        val OTHER = ByteArray(32) { 5 }
        val AUTHOR = Id(ByteArray(16) { 7 })
        val SEEN = Seen(Id(ByteArray(16) { 6 }), 9, Id(ByteArray(32) { 6 }))
        val NOTE = Body.Change(
            Trace(5, Id(ByteArray(32) { 5 }), listOf(SEEN)),
            Id(ByteArray(16) { 11 }),
            12,
            Standing.LIVE,
            "Zürich/e\u0301.md",
            "\uFEFF---\r\ntitle: synthetic\r\n---\r\n".encodeToByteArray(),
        )
        val RECORD = Body.Recover(
            Id(ByteArray(32) { 8 }),
            listOf(Id(ByteArray(32) { 9 })),
            Member(Id(ByteArray(32) { 10 }), "laptop"),
            listOf(SEEN),
            listOf(EpochKey(Id(ByteArray(16) { 12 }), ByteArray(32) { 12 })),
            Id(ByteArray(32) { 15 }),
        )
    }
}
