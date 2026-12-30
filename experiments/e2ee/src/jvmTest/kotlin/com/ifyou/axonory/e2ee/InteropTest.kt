package com.ifyou.axonory.e2ee

import com.google.crypto.tink.Aead
import com.google.crypto.tink.aead.XChaCha20Poly1305Key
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
    fun aesGcmAndHkdf() {
        for ((writer, reader) in pairs()) {
            for (size in sizes) {
                val key = randomBytes(32)
                val plain = randomBytes(size)
                val sealed = writer.gcmSeal(key, plain, plain)
                assertContentEquals(plain, reader.gcmOpen(key, plain, sealed))
                assertNull(reader.gcmOpen(key, plain + 1, sealed))
                assertNull(reader.gcmOpen(randomBytes(32), plain, sealed))
                val salt = randomBytes(size % 64)
                assertContentEquals(writer.hkdfSha256(key, salt, plain, 77), reader.hkdfSha256(key, salt, plain, 77))
            }
        }
        Bench.ran("AES-256-GCM and HKDF-SHA256 between ${Bench.cryptos.map { it.name }}")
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
                assertTrue(Sodium.verify(public, message, signature))
                assertTrue(reader.verify(public, message, Sodium.sign(seed, message)))
                assertFalse(reader.verify(public, message + 1, signature))
                assertFalse(reader.verify(reader.signingPublic(reader.signingSeed()), message, signature))
                assertFalse(reader.verify(public, message, signature.copyOf(63)))
            }
        }
        // Nothing may rely on equal signatures. RFC 8032 signs deterministically, but a library is free to add randomness.
        val seed = randomBytes(32)
        val twice = Bench.cryptos.associate { it.name to it.sign(seed, seed).contentEquals(it.sign(seed, seed)) }
        Bench.ran("Ed25519 between ${Bench.cryptos.map { it.name }} and libsodium, same signature twice: $twice")
    }

    @Test
    fun oneLibraryInstead() {
        val key = randomBytes(32)
        for (size in sizes) {
            val plain = randomBytes(size)
            val nonce = randomBytes(24)
            val tink = TinkCrypto.primitive(XChaCha20Poly1305Key.create(TinkCrypto.secret(key)), Aead::class.java)
            assertContentEquals(plain, tink.decrypt(nonce + Sodium.xchachaSeal(key, nonce, plain, plain), plain))
            val sealed = tink.encrypt(plain, plain)
            val head = sealed.copyOf(24)
            assertContentEquals(plain, Sodium.xchachaOpen(key, head, plain, sealed.copyOfRange(24, sealed.size)))
            assertNull(Sodium.xchachaOpen(key, head, plain + 1, sealed.copyOfRange(24, sealed.size)))
        }
        val secret = TinkCrypto.agreementSecret()
        val public = TinkCrypto.agreementPublic(secret)
        assertContentEquals(key, Sodium.unbox(public, secret, Sodium.box(public, key)))
        Bench.ran("XChaCha20-Poly1305 libsodium <-> tink, sealed box libsodium only")
    }

    /** Files that each library has written once. They fix the bytes for a later run on a Mac or a phone. */
    @Test
    fun fixtures() {
        val folder = File(System.getProperty("fixtures"))
        if (System.getProperty("record").toBoolean()) record(folder)
        val files = folder.listFiles { it: File -> it.extension == "axe" }!!.sorted()
        assertTrue(files.size >= 8)
        for (file in files) {
            for (crypto in Bench.cryptos) {
                val envelope = Envelope.parse(PLACE, file.readBytes())
                val control = envelope.form == Form.CONTROL
                assertEquals(if (control) listOf(KEY) else emptyList(), envelope.candidates(crypto, DEVICE))
                val statement = assertNotNull(envelope.open(crypto, KEY))
                assertTrue(crypto.verify(crypto.signingPublic(SEED), statement.signed, statement.signature))
                assertContentEquals(body(control).bytes(), statement.body)
                assertContentEquals(body(control).bytes(), Body.parse(statement.body).bytes())
                assertEquals(if (control) 5446 else 4166, file.length().toInt() - if (envelope.suite == Suite.HKDF_GCM) 12 else 0)
            }
        }
        Bench.ran("fixtures: ${files.size} files read by ${Bench.cryptos.map { it.name }}")
    }

    private fun record(folder: File) {
        folder.mkdirs()
        for (crypto in Bench.cryptos) {
            for (suite in Suite.entries) {
                for (control in listOf(false, true)) {
                    val draft = Draft(Id(ByteArray(16) { 7 }), Id(ByteArray(32) { 8 }), body(control).bytes())
                    val recipients = if (control) listOf(crypto.agreementPublic(DEVICE)) else null
                    val bytes = Envelope.seal(crypto, suite, PLACE, KEY, SEED, draft, recipients)
                    File(folder, "${crypto.name}-${suite.name.lowercase()}-${if (control) "control" else "object"}.axe").writeBytes(bytes)
                }
            }
        }
    }

    /** Synthetic and public on purpose. */
    private companion object {
        val PLACE = Place("fixture-vault", "fixture-incarnation", "fixture-object")
        val KEY = EpochKey(Id(ByteArray(16) { 1 }), ByteArray(32) { 2 })
        val SEED = ByteArray(32) { 3 }
        val DEVICE = ByteArray(32) { 4 }

        fun body(control: Boolean): Body {
            val trace = Trace(5, Id(ByteArray(32) { 5 }), listOf(Seen(Id(ByteArray(16) { 6 }), 9, Id(ByteArray(32) { 6 }))))
            if (control) return Body.Rotate(trace, Start(EpochKey(Id(ByteArray(16) { 9 }), ByteArray(32) { 9 }), Id(ByteArray(32) { 10 })))
            val text = "\uFEFF---\r\ntitle: synthetic\r\n---\r\n"
            return Body.Change(trace, Id(ByteArray(16) { 11 }), 12, Standing.LIVE, "Zürich/e\u0301.md", text.encodeToByteArray())
        }
    }
}
