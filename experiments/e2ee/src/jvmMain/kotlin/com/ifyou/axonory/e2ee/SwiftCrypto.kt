package com.ifyou.axonory.e2ee

/** One running copy of swift/Sources/bridge. On Linux this is Swift Crypto on BoringSSL and not CryptoKit. */
class SwiftCrypto(program: String) :
    Crypto,
    AutoCloseable {
    private val process = ProcessBuilder(program).redirectError(ProcessBuilder.Redirect.INHERIT).start()
    private val requests = process.outputStream.bufferedWriter()
    private val answers = process.inputStream.bufferedReader()

    override val name = String(call("backend").single())

    /** Null is a refusal by the library. Misuse of the bridge is a defect of the bench and stops it. */
    @Synchronized
    fun ask(operation: String, vararg arguments: ByteArray): List<ByteArray>? {
        requests.write((listOf(operation) + arguments.map { it.toHex().ifEmpty { "-" } }).joinToString(" "))
        requests.newLine()
        requests.flush()
        val words = checkNotNull(answers.readLine()) { "The bridge ended" }.split(" ")
        return when (words.first()) {
            "ok" -> words.drop(1).map { if (it == "-") ByteArray(0) else it.fromHex() }
            "no" -> null
            else -> error("$operation: $words")
        }
    }

    /** The program ends with its input. */
    override fun close() = requests.close()

    private fun call(operation: String, vararg arguments: ByteArray) = checkNotNull(ask(operation, *arguments)) { operation }

    override fun hkdfSha256(secret: ByteArray, salt: ByteArray, info: ByteArray, size: Int) =
        call("hkdf", secret, salt, info, byteArrayOf((size shr 8).toByte(), size.toByte())).single()

    override fun agreementSecret() = call("x25519-generate").single()

    override fun agreementPublic(secret: ByteArray) = call("x25519-public", secret).single()

    override fun signingSeed() = call("ed25519-generate").single()

    override fun signingPublic(seed: ByteArray) = call("ed25519-public", seed).single()

    override fun sign(seed: ByteArray, message: ByteArray) = call("ed25519-sign", seed, message).single()

    override fun verify(public: ByteArray, message: ByteArray, signature: ByteArray) =
        ask("ed25519-verify", public, message, signature) != null

    override fun hpkeSeal(public: ByteArray, info: ByteArray, plain: ByteArray): ByteArray {
        val (key, sealed) = call("hpke-seal", SUITE, public, info, ByteArray(0), plain)
        return key + sealed
    }

    override fun hpkeOpen(secret: ByteArray, info: ByteArray, sealed: ByteArray): ByteArray? {
        if (sealed.size < KEY_SIZE) return null
        val key = sealed.copyOfRange(0, KEY_SIZE)
        return ask("hpke-open", SUITE, secret, info, key, ByteArray(0), sealed.copyOfRange(KEY_SIZE, sealed.size))?.single()
    }

    override fun gcmSeal(key: ByteArray, associated: ByteArray, plain: ByteArray) = call("aes-gcm-seal", key, associated, plain).single()

    override fun gcmOpen(key: ByteArray, associated: ByteArray, sealed: ByteArray) = ask("aes-gcm-open", key, associated, sealed)?.single()

    private companion object {
        /** HKDF-SHA256 with AES-256-GCM. */
        val SUITE = byteArrayOf(1, 2)
    }
}
