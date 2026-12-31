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
    private val signing = Id(TinkCrypto.signingPublic(seed))
    private val author = Id(ByteArray(16) { 7 })

    private fun seal(crypto: Crypto, record: Boolean, body: ByteArray = "synthetic".encodeToByteArray()): ByteArray {
        val public = crypto.agreementPublic(device)
        return if (record) {
            Envelope.sealRecovery(crypto, place, key, seed, public, public, body)
        } else {
            Envelope.seal(crypto, place, key, seed, author, body)
        }
    }

    private fun all(action: (Crypto, Boolean) -> Unit) {
        for (crypto in Bench.cryptos) for (record in listOf(false, true)) action(crypto, record)
    }

    /** Null for anything that a reader refuses, whatever the step. */
    private fun read(crypto: Crypto, bytes: ByteArray, where: Place = place, with: EpochKey = key): Verified? =
        when (val envelope = Envelope.read(crypto, where, bytes, signing)) {
            is Envelope.Object -> envelope.open(crypto, with)?.verify(crypto, signing)
            is Envelope.Recovery -> envelope.open(crypto, with)
            null -> null
        }

    @Test
    fun bytesReturnExactly() {
        val texts =
            listOf(ByteArray(0), "\uFEFFa\r\nb".encodeToByteArray(), "--- broken: [yaml".encodeToByteArray(), randomBytes(4 * 1024 * 1024))
        for (writer in Bench.cryptos) {
            for (reader in Bench.cryptos) {
                for (text in texts) {
                    val bytes = seal(writer, false, text)
                    assertTrue(bytes.size < LARGEST)
                    val verified = assertNotNull(read(reader, bytes))
                    assertContentEquals(text, verified.body)
                    assertEquals(author, verified.author)
                }
            }
        }
        Bench.ran("exact bytes up to 4 MiB between all pairs of libraries")
    }

    /** One flipped bit in every byte and a cut at every length. One library writes, the other one has to refuse. */
    @Test
    fun everyDamageIsRefused() {
        val count = AtomicInteger()
        val cases = listOf(true, false).flatMap { listOf(it to false, it to true) }
        // A bridge answers one question at a time, so every case has its own.
        cases.parallelStream().forEach { (tinkWrites, record) ->
            SwiftCrypto(System.getProperty("bridge")).use { swift ->
                val bytes = seal(if (tinkWrites) TinkCrypto else swift, record)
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
        all { crypto, record ->
            val bytes = seal(crypto, record)
            for (where in listOf(
                Place("other", "incarnation", "object"),
                Place("vault", "other", "object"),
                Place("vault", "incarnation", "other"),
                // The lengths in the context keep neighbours apart.
                Place("vaulti", "ncarnation", "object"),
            )) {
                assertNull(read(crypto, bytes, where))
            }
            assertNull(read(crypto, bytes, with = EpochKey(key.id, randomBytes(32))))
            assertNull(read(crypto, bytes, with = EpochKey(Id(randomBytes(16)), key.secret)))
        }
        Bench.ran("envelopes under another name, vault, incarnation, epoch or key refused")
    }

    /** Nobody without the recovery key gets as far as the slots, the encryption or a parser. */
    @Test
    fun aRecordIsRefusedBeforeItIsOpened() {
        for (crypto in Bench.cryptos) {
            var opened = 0
            val counting = object : Crypto by crypto {
                override fun hpkeOpen(secret: ByteArray, info: ByteArray, sealed: ByteArray): ByteArray? {
                    opened++
                    return crypto.hpkeOpen(secret, info, sealed)
                }
            }
            val public = crypto.agreementPublic(device)
            val foreign = Envelope.sealRecovery(crypto, place, key, randomBytes(32), public, public, ByteArray(9))
            assertNull(Envelope.read(counting, place, foreign, signing))
            val good = Envelope.read(counting, place, seal(crypto, true), signing) as Envelope.Recovery
            assertEquals(0, opened)
            assertEquals(key, good.key(counting, device))
            assertNull(good.key(counting, crypto.agreementSecret()))
        }
        Bench.ran("record without the recovery signature refused before anything was decrypted")
    }

    /**
     * What a member can do: encrypt the signed statement of another device again. Name and signature stay valid, the bytes differ.
     * A signature may also differ each time for the same input, as CryptoKit does. The digest covers neither.
     */
    @Test
    fun encryptedAgainItIsTheSameStatement() {
        for (crypto in Bench.cryptos) {
            val one = seal(crypto, false)
            val two = seal(crypto, false)
            assertNotEquals(Id(sha256(one)), Id(sha256(two)))
            assertEquals(assertNotNull(read(crypto, one)).digest, assertNotNull(read(crypto, two)).digest)
        }
        Bench.ran("a statement keeps its digest when it is encrypted again")
    }

    @Test
    fun headersAndPaddingAreStrict() {
        for (crypto in Bench.cryptos) {
            val bytes = seal(crypto, false)
            for ((at, value) in listOf(0 to 0, 4 to 1, 4 to 0xE1, 4 to 0xE2, 5 to 2, 5 to 3)) {
                assertNull(read(crypto, bytes.copyOf().also { it[at] = value.toByte() }))
            }
            // Correct encryption of a wrong frame: something behind the content, a wrong length, a wrong size.
            val sealing = crypto.agreementPublic(key.objectSecret(crypto))
            val info = joined(
                "body",
                bytes.copyOf(HEADER_SIZE),
                "vault".encodeToByteArray(),
                "incarnation".encodeToByteArray(),
                "object".encodeToByteArray(),
                ByteArray(0),
            )
            val good = Writer().u32(Claim.SIZE).bytes().copyOf(LEAST_PLAIN)
            fun opens(plain: ByteArray): Boolean {
                val sealed = bytes.copyOf(HEADER_SIZE) + crypto.hpkeSeal(sealing, info, plain)
                return (Envelope.read(crypto, place, sealed, signing) as Envelope.Object).open(crypto, key) != null
            }
            assertTrue(opens(good))
            assertTrue(!opens(good.copyOf().also { it[LEAST_PLAIN - 1] = 1 }))
            assertTrue(!opens(good.copyOf(LEAST_PLAIN + 1)))
            assertTrue(!opens(good.copyOf(100)))
            for (length in listOf(-1, Int.MIN_VALUE, Int.MAX_VALUE, LEAST_PLAIN, Claim.SIZE - 1)) {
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

    /** Only a member gets as far as this parser, but a member may be a thief. */
    @Test
    fun bodiesOfAMaliciousMember() {
        val seen = Seen(Id(ByteArray(16)), 1, Id(ByteArray(32)))
        val member = Member(signing, "name")
        val good = Body.Recover(NO_DIGEST, listOf(NO_DIGEST), member, listOf(seen), listOf(key), NO_DIGEST).bytes()
        assertContentEquals(good, Body.parse(NO_DEVICE, good).bytes())
        for (cut in good.indices) assertFailsWith<Malformed> { Body.parse(NO_DEVICE, good.copyOf(cut)) }
        assertFailsWith<Malformed> { Body.parse(NO_DEVICE, good + 0) }
        // A device cannot start an epoch and the recovery key does nothing else.
        assertFailsWith<Malformed> { Body.parse(NO_DEVICE, note(1, NO_DIGEST, "text").bytes()) }
        val signed = Envelope.seal(TinkCrypto, place, key, seed, author, good)
        assertNull(Body.parseOrNull(read(TinkCrypto, signed)!!))
        val random = java.util.Random(1)
        repeat(200_000) {
            val bytes = if (it % 2 == 0) good.copyOf() else ByteArray(random.nextInt(300)).also(random::nextBytes)
            repeat(3) { if (bytes.isNotEmpty()) bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() }
            try {
                Body.parse(NO_DEVICE, bytes)
            } catch (_: Malformed) {
                // The only way to refuse.
            }
        }
        Bench.ran("200000 random bodies parsed or refused")
    }
}
