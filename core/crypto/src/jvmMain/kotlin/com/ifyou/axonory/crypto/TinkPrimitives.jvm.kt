package com.ifyou.axonory.crypto

import com.google.crypto.tink.Aead
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.aead.AesGcmKey
import com.google.crypto.tink.aead.AesGcmParameters
import com.google.crypto.tink.subtle.AesGcmJce
import com.google.crypto.tink.subtle.Hkdf
import com.google.crypto.tink.util.SecretBytes
import java.security.GeneralSecurityException
import java.security.SecureRandom

/** Google Tink. Without a key ID in front, its sealed bytes are exactly those of CryptoKit. */
class TinkPrimitives : SyncPrimitives {
    private val random = SecureRandom()

    override fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    override fun hkdfSha256(secret: ByteArray, salt: ByteArray, info: ByteArray, size: Int): ByteArray? =
        orNull { Hkdf.computeHkdf("HMACSHA256", secret, salt, info, size) }

    override fun seal(key: ByteArray, plain: ByteArray, associated: ByteArray): ByteArray? = orNull { aead(key).encrypt(plain, associated) }

    override fun open(key: ByteArray, sealed: ByteArray, associated: ByteArray): ByteArray? =
        orNull { aead(key).decrypt(sealed, associated) }

    private fun aead(key: ByteArray): Aead = AesGcmJce.create(
        AesGcmKey.builder()
            .setParameters(parameters)
            .setKeyBytes(SecretBytes.copyFrom(key, InsecureSecretKeyAccess.get()))
            .build(),
    )

    private inline fun orNull(work: () -> ByteArray): ByteArray? = try {
        work()
    } catch (_: GeneralSecurityException) {
        null
    }

    private companion object {
        val parameters: AesGcmParameters = AesGcmParameters.builder()
            .setKeySizeBytes(32)
            .setIvSizeBytes(12)
            .setTagSizeBytes(16)
            .setVariant(AesGcmParameters.Variant.NO_PREFIX)
            .build()
    }
}
