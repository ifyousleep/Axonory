package com.ifyou.axonory.e2ee

import com.google.crypto.tink.Aead
import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.aead.AesGcmKey
import com.google.crypto.tink.aead.AesGcmParameters
import com.google.crypto.tink.aead.XAesGcmKey
import com.google.crypto.tink.aead.XAesGcmParameters
import com.google.crypto.tink.aead.XChaCha20Poly1305Key
import com.google.crypto.tink.hybrid.HpkeParameters
import com.google.crypto.tink.hybrid.HpkePublicKey
import com.google.crypto.tink.subtle.X25519
import com.google.crypto.tink.util.Bytes
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.security.GeneralSecurityException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** Published vectors as they are, against each library that has the algorithm. See vectors.sha256 for their origin. */
class VectorTest {
    private val swift get() = Bench.swift

    private fun load(name: String): JsonElement = File(System.getProperty("vectors"), "$name.json").reader().use(JsonParser::parseReader)

    private operator fun JsonElement.invoke(name: String) = asJsonObject[name].asString

    private fun JsonElement.hex(name: String) = this(name).fromHex()

    private fun JsonElement.number(name: String) = asJsonObject[name].asInt

    private fun groups(name: String) = load(name).asJsonObject["testGroups"].asJsonArray.map { it.asJsonObject }

    private fun JsonObject.tests() = this["tests"].asJsonArray.map { it.asJsonObject }

    /**
     * Compares what a library accepts with the verdict of the vectors.
     * "acceptable" leaves the answer open. It is printed, because two libraries on one vault should not differ.
     */
    private inner class Verdicts(private val what: String) {
        private val count = sortedMapOf<String, Int>()
        private val open = sortedMapOf<String, MutableSet<Int>>()

        fun add(library: String, test: JsonObject, accepted: Boolean) {
            val wanted = test("result")
            count.merge("$library/$wanted", 1, Int::plus)
            if (wanted == "acceptable") {
                val ids = open.getOrPut(library) { sortedSetOf() }
                if (accepted) ids += test.number("tcId")
            } else {
                assertEquals(wanted == "valid", accepted, "$what, $library, tcId ${test.number("tcId")}: ${test("comment")}")
            }
        }

        fun done() {
            val differ = open.values.flatten().toSet().filter { id -> open.values.any { id !in it } }
            Bench.ran("$what $count, \"acceptable\" vectors on which the libraries differ: $differ")
        }
    }

    @Test
    fun cfrgHpkeOfTheSuite() {
        var messages = 0
        for (vector in load("cfrg-hpke").asJsonArray) {
            val ours = vector.number("mode") == 0 && vector.number("kem_id") == 0x20 && vector.number("kdf_id") == 1
            if (!ours || vector.number("aead_id") != 2) continue
            val secret = vector.hex("skRm")
            for (crypto in Bench.cryptos) assertContentEquals(vector.hex("pkRm"), crypto.agreementPublic(secret))
            val all = vector.asJsonObject["encryptions"].asJsonArray
            val pairs = all.flatMap { listOf(it.hex("aad"), it.hex("ct")) }.toTypedArray()
            val opened = checkNotNull(swift.ask("hpke-open", byteArrayOf(1, 2), secret, vector.hex("info"), vector.hex("enc"), *pairs))
            all.zip(opened).forEach { (message, plain) -> assertContentEquals(message.hex("pt"), plain) }
            messages += all.size()
        }
        assertEquals(257, messages)
        Bench.ran("CFRG HPKE 0x0020/0x0001/0x0002 base mode: ${swift.name} opened $messages messages, tink derived the public key only")
    }

    @Test
    fun wycheproofHpkeReceiver() {
        val verdicts = Verdicts("Wycheproof HPKE X25519 receiver")
        for (group in groups("hpke_x25519_decrypt")) {
            val suite = byteArrayOf(group.number("kdfId").toByte(), group.number("aeadId").toByte())
            for (test in group.tests()) {
                val info = test.hex("info")
                val plain = swift.ask("hpke-open", suite, test.hex("skRm"), info, test.hex("enc"), test.hex("aad"), test.hex("ct"))
                verdicts.add(swift.name, test, plain?.single()?.contentEquals(test.hex("pt")) == true)
                // The public API of Tink takes no associated data and knows only HKDF-SHA256 with X25519.
                if (group.number("kdfId") != 1 || group.number("aeadId") != 1 || test("aad").isNotEmpty()) continue
                val parameters = TinkCrypto.hpkeParameters(HpkeParameters.AeadId.AES_128_GCM)
                val same = TinkCrypto.hpkeOpen(parameters, test.hex("skRm"), info, test.hex("enc") + test.hex("ct"))
                verdicts.add("tink", test, same?.contentEquals(test.hex("pt")) == true)
            }
        }
        verdicts.done()
    }

    @Test
    fun wycheproofHpkeSequences() {
        var messages = 0
        for (group in groups("hpke_x25519_sequence")) {
            val suite = byteArrayOf(group.number("kdfId").toByte(), group.number("aeadId").toByte())
            for (test in group.tests()) {
                val steps = test["decryptions"].asJsonArray
                val pairs = steps.flatMap { listOf(it.hex("aad"), it.hex("ct")) }.toTypedArray()
                val opened = checkNotNull(swift.ask("hpke-steps", suite, test.hex("skRm"), test.hex("info"), test.hex("enc"), *pairs))
                steps.zip(opened).forEach { (step, result) ->
                    val expected = if (step("result") == "valid") byteArrayOf(1) + step.hex("pt") else byteArrayOf(0)
                    assertContentEquals(expected, result, test("comment"))
                }
                messages += steps.size()
            }
        }
        Bench.ran("Wycheproof HPKE sequences: ${swift.name} answered $messages steps")
    }

    /** A sender must refuse a public key that gives a shared secret of zeros. */
    @Test
    fun wycheproofHpkeSender() {
        val verdicts = Verdicts("Wycheproof HPKE X25519 sender, public key accepted")
        for (group in groups("hpke_x25519_encap")) {
            for (test in group.tests()) {
                val public = test.hex("pkRm")
                val info = test.hex("info")
                val sealed = swift.ask("hpke-seal", byteArrayOf(1, 1), public, info, ByteArray(0), byteArrayOf(1))
                verdicts.add(swift.name, test, sealed != null)
                val parameters = TinkCrypto.hpkeParameters(HpkeParameters.AeadId.AES_128_GCM)
                val same = TinkCrypto.refusing {
                    val key = HpkePublicKey.create(parameters, Bytes.copyFrom(public), null)
                    TinkCrypto.primitive(key, HybridEncrypt::class.java).encrypt(byteArrayOf(1), info)
                }
                verdicts.add("tink", test, same != null)
            }
        }
        verdicts.done()
    }

    @Test
    fun wycheproofEd25519() {
        val verdicts = Verdicts("Wycheproof Ed25519")
        for (group in groups("ed25519")) {
            val public = group["publicKey"].asJsonObject.hex("pk")
            for (test in group.tests()) {
                // Expected: libsodium refuses the eight public keys of small order, for which anyone can forge. The others take them.
                val message = test.hex("msg")
                val signature = test.hex("sig")
                for (crypto in Bench.cryptos) verdicts.add(crypto.name, test, crypto.verify(public, message, signature))
                verdicts.add("libsodium", test, Sodium.verify(public, message, signature))
            }
        }
        verdicts.done()
    }

    @Test
    fun wycheproofX25519() {
        val verdicts = Verdicts("Wycheproof X25519")
        for (group in groups("x25519")) {
            for (test in group.tests()) {
                val shared = swift.ask("x25519", test.hex("private"), test.hex("public"))?.single()
                verdicts.add(swift.name, test, shared?.contentEquals(test.hex("shared")) == true)
                val same = TinkCrypto.refusing { X25519.computeSharedSecret(test.hex("private"), test.hex("public")) }
                verdicts.add("tink", test, same?.contentEquals(test.hex("shared")) == true)
            }
        }
        verdicts.done()
    }

    @Test
    fun wycheproofAesGcm() {
        val verdicts = Verdicts("Wycheproof AES-256-GCM with 96-bit nonces")
        val parameters = AesGcmParameters.builder().setKeySizeBytes(32).setIvSizeBytes(12).setTagSizeBytes(16)
            .setVariant(AesGcmParameters.Variant.NO_PREFIX).build()
        for (group in groups("aes_gcm")) {
            if (group.number("ivSize") != 96 || group.number("keySize") != 256 || group.number("tagSize") != 128) continue
            for (test in group.tests()) {
                val sealed = test.hex("iv") + test.hex("ct") + test.hex("tag")
                verdicts.add(swift.name, test, swift.gcmOpen(test.hex("key"), test.hex("aad"), sealed).contentEquals(test.hex("msg")))
                val key = AesGcmKey.builder().setParameters(parameters).setKeyBytes(TinkCrypto.secret(test.hex("key"))).build()
                verdicts.add("tink", test, open(key, sealed, test.hex("aad")).contentEquals(test.hex("msg")))
            }
        }
        verdicts.done()
    }

    @Test
    fun wycheproofHkdf() {
        val verdicts = Verdicts("Wycheproof HKDF-SHA256")
        for (group in groups("hkdf_sha256")) {
            for (test in group.tests()) {
                // The three invalid ones ask for more than HKDF can give. The port never does.
                if (test("result") != "valid") continue
                for (crypto in Bench.cryptos) {
                    val out = crypto.hkdfSha256(test.hex("ikm"), test.hex("salt"), test.hex("info"), test.number("size"))
                    verdicts.add(crypto.name, test, out.contentEquals(test.hex("okm")))
                }
            }
        }
        verdicts.done()
    }

    /** For the way with one library. CryptoKit and Swift Crypto have no XChaCha20-Poly1305. */
    @Test
    fun wycheproofXChaCha() {
        val verdicts = Verdicts("Wycheproof XChaCha20-Poly1305")
        for (group in groups("xchacha20_poly1305")) {
            if (group.number("ivSize") != 192) continue
            for (test in group.tests()) {
                val sealed = test.hex("ct") + test.hex("tag")
                val plain = Sodium.xchachaOpen(test.hex("key"), test.hex("iv"), test.hex("aad"), sealed)
                verdicts.add("libsodium", test, plain.contentEquals(test.hex("msg")))
                val key = XChaCha20Poly1305Key.create(TinkCrypto.secret(test.hex("key")))
                verdicts.add("tink", test, open(key, test.hex("iv") + sealed, test.hex("aad")).contentEquals(test.hex("msg")))
            }
        }
        verdicts.done()
    }

    /** Both vectors of C2SP XAES-256-GCM.md at 036496465e60. Only Tink can open them: neither Swift library has the algorithm. */
    @Test
    fun c2spXaes() {
        val nonce = "ABCDEFGHIJKLMNOPQRSTUVWX".encodeToByteArray()
        val parameters = XAesGcmParameters.create(XAesGcmParameters.Variant.NO_PREFIX, 12)
        val vectors = listOf(
            Triple(1, "", "ce546ef63c9cc60765923609b33a9a1974e96e52daf2fcf7075e2271"),
            Triple(3, "c2sp.org/XAES-256-GCM", "986ec1832593df5443a179437fd083bf3fdb41abd740a21f71eb769d"),
        )
        for ((fill, associated, sealed) in vectors) {
            val key = XAesGcmKey.create(parameters, TinkCrypto.secret(ByteArray(32) { fill.toByte() }), null)
            val plain = open(key, nonce + sealed.fromHex(), associated.encodeToByteArray())
            assertEquals("XAES-256-GCM", plain?.decodeToString())
        }
        Bench.ran("C2SP XAES-256-GCM: tink opened 2 vectors, no second implementation here")
    }

    private fun open(key: com.google.crypto.tink.Key, sealed: ByteArray, associated: ByteArray) = try {
        TinkCrypto.primitive(key, Aead::class.java).decrypt(sealed, associated)
    } catch (_: GeneralSecurityException) {
        null
    }
}
