package com.ifyou.axonory.e2ee

import com.goterl.lazysodium.SodiumJava
import com.goterl.lazysodium.utils.LibraryLoader

/** The library for the way with one implementation. Always the copy inside lazysodium and never the one of the system. */
object Sodium {
    private val library = SodiumJava(LibraryLoader.Mode.BUNDLED_ONLY)
    private const val TAG = 16
    private const val SEAL = 48

    fun verify(public: ByteArray, message: ByteArray, signature: ByteArray) = signature.size == SIGNATURE_SIZE &&
        library.crypto_sign_verify_detached(signature, message, message.size.toLong(), public) == 0

    fun sign(seed: ByteArray, message: ByteArray): ByteArray {
        val public = ByteArray(32)
        val secret = ByteArray(64)
        check(library.crypto_sign_seed_keypair(public, secret, seed) == 0)
        return ByteArray(SIGNATURE_SIZE).also { check(library.crypto_sign_detached(it, null, message, message.size.toLong(), secret) == 0) }
    }

    fun xchachaSeal(key: ByteArray, nonce: ByteArray, associated: ByteArray, plain: ByteArray) = ByteArray(plain.size + TAG).also {
        val done = library.crypto_aead_xchacha20poly1305_ietf_encrypt(
            it, null, plain, plain.size.toLong(), associated, associated.size.toLong(), null, nonce, key,
        )
        check(done == 0)
    }

    fun xchachaOpen(key: ByteArray, nonce: ByteArray, associated: ByteArray, sealed: ByteArray): ByteArray? {
        if (sealed.size < TAG) return null
        val plain = ByteArray(sealed.size - TAG)
        val done = library.crypto_aead_xchacha20poly1305_ietf_decrypt(
            plain, null, null, sealed, sealed.size.toLong(), associated, associated.size.toLong(), nonce, key,
        )
        return plain.takeIf { done == 0 }
    }

    /** An anonymous box has no place for a context. This is why it cannot replace the slots as they are. */
    fun box(public: ByteArray, plain: ByteArray) = ByteArray(plain.size + SEAL).also {
        check(library.crypto_box_seal(it, plain, plain.size.toLong(), public) == 0)
    }

    fun unbox(public: ByteArray, secret: ByteArray, sealed: ByteArray): ByteArray? {
        val plain = ByteArray(sealed.size - SEAL)
        return plain.takeIf { library.crypto_box_seal_open(it, sealed, sealed.size.toLong(), public, secret) == 0 }
    }
}
