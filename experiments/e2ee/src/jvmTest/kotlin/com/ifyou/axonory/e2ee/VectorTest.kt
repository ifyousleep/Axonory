package com.ifyou.axonory.e2ee

import com.google.crypto.tink.hybrid.internal.HpkeContext
import com.google.crypto.tink.hybrid.internal.HpkeKemPrivateKey
import com.google.crypto.tink.hybrid.internal.HpkePrimitiveFactory
import com.google.crypto.tink.subtle.X25519
import com.google.crypto.tink.util.Bytes
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

        fun done(requireAgreement: Boolean = false) {
            val differ = open.values.flatten().toSet().filter { id -> open.values.any { id !in it } }
            Bench.ran("$what $count, \"acceptable\" vectors on which the libraries differ: $differ")
            if (requireAgreement) assertTrue(differ.isEmpty(), "$what differs at tcIds $differ")
        }
    }

    /**
     * The hybrid API of Tink takes no associated data, and these vectors need it. So they run on the class to which that API
     * hands every message, with the primitives that it chooses. Only the empty associated data is replaced.
     */
    private fun tinkHpke(suite: ByteArray, secret: ByteArray, info: ByteArray, enc: ByteArray): HpkeContext? {
        val pair = HpkeKemPrivateKey(Bytes.copyFrom(secret), Bytes.copyFrom(X25519.publicFromPrivate(secret)))
        val (kdf, aead) = suite.map { byteArrayOf(0, it) }
        return TinkCrypto.refusing {
            HpkeContext.createRecipientContext(
                enc,
                pair,
                HpkePrimitiveFactory.createKem(byteArrayOf(0, 0x20)),
                HpkePrimitiveFactory.createKdf(kdf),
                HpkePrimitiveFactory.createAead(aead),
                info,
            )
        }
    }

    private fun suite(group: JsonObject) = byteArrayOf(group.number("kdfId").toByte(), group.number("aeadId").toByte())

    @Test
    fun cfrgHpkeOfTheSuite() {
        var messages = 0
        val ours = byteArrayOf(1, 2)
        for (vector in load("cfrg-hpke").asJsonArray) {
            val base = vector.number("mode") == 0 && vector.number("kem_id") == 0x20
            if (!base || vector.number("kdf_id") != 1 || vector.number("aead_id") != 2) continue
            val secret = vector.hex("skRm")
            for (crypto in Bench.cryptos) assertContentEquals(vector.hex("pkRm"), crypto.agreementPublic(secret))
            val all = vector.asJsonObject["encryptions"].asJsonArray
            val pairs = all.flatMap { listOf(it.hex("aad"), it.hex("ct")) }.toTypedArray()
            val opened = checkNotNull(swift.ask("hpke-open", ours, secret, vector.hex("info"), vector.hex("enc"), *pairs))
            val tink = checkNotNull(tinkHpke(ours, secret, vector.hex("info"), vector.hex("enc")))
            all.zip(opened).forEach { (message, plain) ->
                assertContentEquals(message.hex("pt"), plain)
                assertContentEquals(message.hex("pt"), tink.open(message.hex("ct"), message.hex("aad")))
            }
            messages += all.size()
        }
        assertEquals(257, messages)
        Bench.ran("CFRG HPKE 0x0020/0x0001/0x0002 base mode: ${swift.name} and tink opened $messages messages each")
    }

    @Test
    fun wycheproofHpkeReceiver() {
        val verdicts = Verdicts("Wycheproof HPKE X25519 receiver")
        for (group in groups("hpke_x25519_decrypt")) {
            val suite = suite(group)
            for (test in group.tests()) {
                val info = test.hex("info")
                val plain = swift.ask("hpke-open", suite, test.hex("skRm"), info, test.hex("enc"), test.hex("aad"), test.hex("ct"))
                verdicts.add(swift.name, test, plain?.single()?.contentEquals(test.hex("pt")) == true)
                val same = TinkCrypto.refusing {
                    tinkHpke(suite, test.hex("skRm"), info, test.hex("enc"))?.open(test.hex("ct"), test.hex("aad"))
                }
                verdicts.add("tink", test, same?.contentEquals(test.hex("pt")) == true)
            }
        }
        verdicts.done()
    }

    @Test
    fun wycheproofHpkeSequences() {
        var messages = 0
        var differ = 0
        var ofTheSuite = 0
        for (group in groups("hpke_x25519_sequence")) {
            val suite = suite(group)
            for (test in group.tests()) {
                val steps = test["decryptions"].asJsonArray
                val pairs = steps.flatMap { listOf(it.hex("aad"), it.hex("ct")) }.toTypedArray()
                val opened = checkNotNull(swift.ask("hpke-steps", suite, test.hex("skRm"), test.hex("info"), test.hex("enc"), *pairs))
                val tink = checkNotNull(tinkHpke(suite, test.hex("skRm"), test.hex("info"), test.hex("enc")))
                steps.zip(opened).forEachIndexed { index, (step, result) ->
                    val expected = if (step("result") == "valid") byteArrayOf(1) + step.hex("pt") else byteArrayOf(0)
                    assertContentEquals(expected, result, test("comment"))
                    val same = TinkCrypto.refusing { tink.open(step.hex("ct"), step.hex("aad")) }?.let { byteArrayOf(1) + it }
                    if (!expected.contentEquals(same ?: byteArrayOf(0))) {
                        // Tink counts a refused message, which matters only for several messages in one context. We have one in each.
                        assertTrue(steps.take(index).any { it("result") != "valid" })
                        differ++
                    }
                }
                messages += steps.size()
                if (suite.contentEquals(byteArrayOf(1, 2))) ofTheSuite += steps.size()
            }
        }
        Bench.ran(
            "Wycheproof HPKE sequences: ${swift.name} answered $messages steps, $ofTheSuite of our suite, tink differs in $differ after a refusal",
        )
    }

    /** A sender must refuse a public key that gives a shared secret of zeros. */
    @Test
    fun wycheproofHpkeSender() {
        val verdicts = Verdicts("Wycheproof HPKE X25519 sender, public key accepted")
        for (group in groups("hpke_x25519_encap")) {
            for (test in group.tests()) {
                for (crypto in Bench.cryptos) {
                    val sealed = try {
                        crypto.hpkeSeal(test.hex("pkRm"), test.hex("info"), byteArrayOf(1))
                    } catch (_: java.security.GeneralSecurityException) {
                        null
                    } catch (_: IllegalStateException) {
                        null
                    }
                    verdicts.add(crypto.name, test, sealed != null)
                }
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
                val message = test.hex("msg")
                val signature = test.hex("sig")
                for (crypto in Bench.cryptos) verdicts.add(crypto.name, test, crypto.verify(public, message, signature))
            }
        }
        verdicts.done(requireAgreement = true)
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
}
