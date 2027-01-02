package com.ifyou.axonory.crypto

/**
 * The only cryptography that a platform provides: Tink on Android and the JVM, CryptoKit on macOS.
 * Null means that the library refused. Swift implements this, so nothing may be thrown across it.
 * Implementations never log an argument or a result.
 */
interface SyncPrimitives {
    /** From the CSPRNG of the system. */
    fun randomBytes(size: Int): ByteArray?

    /** RFC 5869 extract-then-expand with HMAC-SHA256. */
    fun hkdfSha256(secret: ByteArray, salt: ByteArray, info: ByteArray, size: Int): ByteArray?

    /** AES-256-GCM under a fresh random 96-bit nonce. Returns `nonce (12) || ciphertext || tag (16)`. */
    fun seal(key: ByteArray, plain: ByteArray, associated: ByteArray): ByteArray?

    /** Null when the tag, the key or the associated data do not fit. */
    fun open(key: ByteArray, sealed: ByteArray, associated: ByteArray): ByteArray?
}
