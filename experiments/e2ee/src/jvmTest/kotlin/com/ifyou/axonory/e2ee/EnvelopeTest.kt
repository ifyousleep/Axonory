package com.ifyou.axonory.e2ee

import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EnvelopeTest {
    private val place = Place("vault", "incarnation", "object")
    private val key = EpochKey.fresh()
    private val seed = randomBytes(32)
    private val device = TinkCrypto.agreementSecret()

    private fun draft(body: ByteArray) = Draft(Id(randomBytes(16)), Id(randomBytes(32)), body)

    private fun seal(crypto: Crypto, suite: Suite, control: Boolean, body: ByteArray = "synthetic".encodeToByteArray()): ByteArray {
        val recipients = if (control) listOf(crypto.agreementPublic(device)) else null
        return Envelope.seal(crypto, suite, place, key, seed, draft(body), recipients)
    }

    private fun all(action: (Crypto, Suite, Boolean) -> Unit) {
        for (crypto in Bench.cryptos) for (suite in Suite.entries) for (control in listOf(false, true)) action(crypto, suite, control)
    }

    /** Null for anything that a reader refuses, whatever the step. */
    private fun read(crypto: Crypto, bytes: ByteArray, where: Place = place, with: EpochKey = key): Statement? = try {
        Envelope.parse(where, bytes).open(crypto, with)?.takeIf {
            crypto.verify(crypto.signingPublic(seed), it.signed, it.signature)
        }
    } catch (_: Malformed) {
        null
    }

    @Test
    fun bytesReturnExactly() {
        val texts =
            listOf(ByteArray(0), "\uFEFFa\r\nb".encodeToByteArray(), "--- broken: [yaml".encodeToByteArray(), randomBytes(4 * 1024 * 1024))
        for (writer in Bench.cryptos) {
            for (reader in Bench.cryptos) {
                for (suite in Suite.entries) {
                    for (text in texts) {
                        val bytes = seal(writer, suite, false, text)
                        assertTrue(bytes.size < LARGEST)
                        assertContentEquals(text, assertNotNull(read(reader, bytes)).body)
                    }
                }
            }
        }
        Bench.ran("exact bytes up to 4 MiB between all pairs of libraries")
    }

    /** One flipped bit in every byte and a cut at every length. One library writes, the other one has to refuse. */
    @Test
    fun everyDamageIsRefused() {
        val count = AtomicInteger()
        val cases = listOf(true, false).flatMap { tink ->
            Suite.entries.flatMap { listOf(Triple(tink, it, false), Triple(tink, it, true)) }
        }
        // A bridge answers one question at a time, so every case has its own.
        cases.parallelStream().forEach { (tinkWrites, suite, control) ->
            SwiftCrypto(System.getProperty("bridge")).use { swift ->
                val bytes = seal(if (tinkWrites) TinkCrypto else swift, suite, control)
                val reader = if (tinkWrites) swift else TinkCrypto
                assertNotNull(read(reader, bytes))
                for (index in bytes.indices) {
                    val damaged = bytes.copyOf()
                    damaged[index] = (damaged[index].toInt() xor (1 shl index % 8)).toByte()
                    assertNull(read(reader, damaged), "bit at $index")
                    assertNull(read(reader, bytes.copyOf(index)), "cut at $index")
                    count.addAndGet(2)
                }
                assertNull(read(reader, bytes + 0))
            }
        }
        Bench.ran("$count damaged envelopes refused")
    }

    @Test
    fun anotherPlaceOrKeyIsRefused() {
        all { crypto, suite, control ->
            val bytes = seal(crypto, suite, control)
            for (where in listOf(
                Place("other", "incarnation", "object"),
                Place("vault", "other", "object"),
                Place("vault", "incarnation", "other"),
                // The lengths in the context keep neighbours apart.
                Place("vaulti", "ncarnation", "object"),
            )) {
                assertNull(read(crypto, bytes, where))
                assertTrue(Envelope.parse(where, bytes).candidates(crypto, device).isEmpty())
            }
            assertNull(read(crypto, bytes, with = EpochKey(key.id, randomBytes(32))))
            assertNull(read(crypto, bytes, with = EpochKey(Id(randomBytes(16)), key.secret)))
            assertTrue(Envelope.parse(place, bytes).candidates(crypto, crypto.agreementSecret()).isEmpty())
        }
        Bench.ran("envelopes under another name, vault, incarnation, epoch or key refused")
    }

    @Test
    fun aSlotFromAnotherRecordBreaksTheBody() {
        for (crypto in Bench.cryptos) {
            for (suite in Suite.entries) {
                val one = seal(crypto, suite, true)
                val two = seal(crypto, suite, true)
                val end = HEADER_SIZE + SLOTS * SLOT_SIZE
                val mixed = one.copyOf(HEADER_SIZE) + two.copyOfRange(HEADER_SIZE, end) + one.copyOfRange(end, one.size)
                // The slot itself is valid under the same name, only the body notices.
                assertEquals(listOf(key), Envelope.parse(place, mixed).candidates(crypto, device))
                assertNull(read(crypto, mixed))
            }
        }
        Bench.ran("slots of another record refused")
    }

    /** A member of the vault has the epoch key, so encryption alone does not stop it. */
    @Test
    fun aMemberCannotSignForAnother() {
        all { crypto, suite, control ->
            val recipients = if (control) listOf(crypto.agreementPublic(device)) else null
            val bytes = Envelope.seal(crypto, suite, place, key, randomBytes(32), draft(ByteArray(9)), recipients)
            val statement = assertNotNull(Envelope.parse(place, bytes).open(crypto, key))
            assertTrue(!crypto.verify(crypto.signingPublic(seed), statement.signed, statement.signature))
        }
        Bench.ran("foreign signature inside valid encryption refused")
    }

    /**
     * What a member can do: encrypt the signed statement of another device again. Name and signature stay valid, the bytes differ.
     * The proposal compares digests of envelopes, so this would look as if the author had signed two things.
     * Here the digest covers the signed content and stays the same.
     */
    @Test
    fun encryptedAgainItIsTheSameStatement() {
        for (crypto in Bench.cryptos) {
            for (suite in Suite.entries) {
                val fixed = draft("text".encodeToByteArray())
                val one = Envelope.seal(crypto, suite, place, key, seed, fixed)
                val two = Envelope.seal(crypto, suite, place, key, seed, fixed)
                assertNotEquals(Id(sha256(one)), Id(sha256(two)))
                assertEquals(assertNotNull(read(crypto, one)).digest, assertNotNull(read(crypto, two)).digest)
            }
        }
        Bench.ran("a statement keeps its digest when a member encrypts it again")
    }

    @Test
    fun headersAndPaddingAreStrict() {
        for (crypto in Bench.cryptos) {
            val bytes = seal(crypto, Suite.HPKE_EPOCH, false)
            for ((at, value) in listOf(0 to 0, 4 to 1, 4 to Suite.HKDF_GCM.code, 5 to 2, 5 to 3)) {
                assertNull(read(crypto, bytes.copyOf().also { it[at] = value.toByte() }))
            }
            // Correct encryption of a wrong frame: something behind the signature, a wrong length, a wrong size.
            val sealing = crypto.agreementPublic(crypto.hkdfSha256(key.secret, ByteArray(0), joined("object-secret", key.id.bytes), 32))
            val info = joined(
                "body",
                bytes.copyOf(HEADER_SIZE),
                "vault".encodeToByteArray(),
                "incarnation".encodeToByteArray(),
                "object".encodeToByteArray(),
                ByteArray(0),
            )
            val good = Writer().u32(0).raw(ByteArray(48)).raw(ByteArray(64)).bytes().copyOf(LEAST_PLAIN)
            fun opens(plain: ByteArray): Boolean {
                val sealed = bytes.copyOf(HEADER_SIZE) + crypto.hpkeSeal(sealing, info, plain)
                return Envelope.parse(place, sealed).open(crypto, key) != null
            }
            assertTrue(opens(good))
            assertTrue(!opens(good.copyOf().also { it[LEAST_PLAIN - 1] = 1 }))
            assertTrue(!opens(good.copyOf(LEAST_PLAIN + 1)))
            assertTrue(!opens(good.copyOf(100)))
            for (length in listOf(-1, Int.MIN_VALUE, Int.MAX_VALUE, LEAST_PLAIN)) {
                assertTrue(!opens(Writer().u32(length).bytes() + good.copyOfRange(4, good.size)))
            }
        }
        Bench.ran("wrong header, suite, form, padding and length refused")
    }

    @Test
    fun paddedSizes() {
        assertEquals(LEAST_PLAIN, Envelope.padded(0))
        for (size in 0..5_000_000 step 977) {
            val padded = Envelope.padded(size)
            assertTrue(padded >= size && Envelope.padded(padded) == padded)
            if (size > LEAST_PLAIN) assertTrue(padded - size <= size * 0.12)
        }
    }

    /** Bodies are also read before a signature is checked, so the parser has to survive anything. */
    @Test
    fun bodiesFromStrangers() {
        val seen = Seen(Id(ByteArray(16)), 1, Id(ByteArray(32)))
        val good = Body.Rotate(Trace(1, NO_DIGEST, listOf(seen)), Start(key, NO_DIGEST)).bytes()
        for (cut in good.indices) assertFailsWith<Malformed> { Body.parse(good.copyOf(cut)) }
        assertFailsWith<Malformed> { Body.parse(good + 0) }
        val random = java.util.Random(1)
        repeat(200_000) {
            val bytes = if (it % 2 == 0) good.copyOf() else ByteArray(random.nextInt(300)).also(random::nextBytes)
            repeat(3) { if (bytes.isNotEmpty()) bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() }
            Body.parseOrNull(bytes)
        }
        Bench.ran("200000 random bodies parsed or refused")
    }
}
