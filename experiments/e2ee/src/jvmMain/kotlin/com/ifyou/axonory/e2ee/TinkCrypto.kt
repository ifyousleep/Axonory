package com.ifyou.axonory.e2ee

import com.google.crypto.tink.Aead
import com.google.crypto.tink.HybridDecrypt
import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.Key
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.PublicKeySign
import com.google.crypto.tink.PublicKeyVerify
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.AesGcmKey
import com.google.crypto.tink.aead.AesGcmParameters
import com.google.crypto.tink.hybrid.HpkeParameters
import com.google.crypto.tink.hybrid.HpkePrivateKey
import com.google.crypto.tink.hybrid.HpkePublicKey
import com.google.crypto.tink.hybrid.HybridConfig
import com.google.crypto.tink.signature.Ed25519PrivateKey
import com.google.crypto.tink.signature.Ed25519PublicKey
import com.google.crypto.tink.signature.SignatureConfig
import com.google.crypto.tink.subtle.Ed25519Sign
import com.google.crypto.tink.subtle.Hkdf
import com.google.crypto.tink.subtle.X25519
import com.google.crypto.tink.util.Bytes
import com.google.crypto.tink.util.SecretBytes
import java.security.GeneralSecurityException

/** The artifact for Android on a desktop JVM. Its AES comes from the JDK here and from Conscrypt on a phone. */
object TinkCrypto : Crypto {
    override val name = "tink"

    init {
        AeadConfig.register()
        HybridConfig.register()
        SignatureConfig.register()
    }

    /** Raw output: the exact bytes of the specification without a Tink prefix. */
    private val hpke = hpkeParameters(HpkeParameters.AeadId.AES_256_GCM)
    private val gcm = AesGcmParameters.builder()
        .setKeySizeBytes(KEY_SIZE).setIvSizeBytes(12).setTagSizeBytes(16)
        .setVariant(AesGcmParameters.Variant.NO_PREFIX).build()

    fun hpkeParameters(aead: HpkeParameters.AeadId): HpkeParameters = HpkeParameters.builder()
        .setKemId(HpkeParameters.KemId.DHKEM_X25519_HKDF_SHA256)
        .setKdfId(HpkeParameters.KdfId.HKDF_SHA256)
        .setAeadId(aead)
        .setVariant(HpkeParameters.Variant.NO_PREFIX).build()

    fun secret(bytes: ByteArray): SecretBytes = SecretBytes.copyFrom(bytes, InsecureSecretKeyAccess.get())

    fun <T : Any> primitive(key: Key, type: Class<T>): T = KeysetHandle.newBuilder()
        .addEntry(KeysetHandle.importKey(key).withRandomId().makePrimary()).build()
        .getPrimitive(RegistryConfiguration.get(), type)

    inline fun <T> refusing(action: () -> T): T? = try {
        action()
    } catch (_: GeneralSecurityException) {
        null
    }

    override fun hkdfSha256(secret: ByteArray, salt: ByteArray, info: ByteArray, size: Int): ByteArray =
        Hkdf.computeHkdf("HMACSHA256", secret, salt, info, size)

    override fun agreementSecret(): ByteArray = X25519.generatePrivateKey()

    override fun agreementPublic(secret: ByteArray): ByteArray = X25519.publicFromPrivate(secret)

    override fun signingSeed(): ByteArray = Ed25519Sign.KeyPair.newKeyPair().privateKey

    override fun signingPublic(seed: ByteArray): ByteArray = Ed25519Sign.KeyPair.newKeyPairFromSeed(seed).publicKey

    override fun sign(seed: ByteArray, message: ByteArray): ByteArray {
        val public = Ed25519PublicKey.create(Bytes.copyFrom(signingPublic(seed)))
        return primitive(Ed25519PrivateKey.create(public, secret(seed)), PublicKeySign::class.java).sign(message)
    }

    override fun verify(public: ByteArray, message: ByteArray, signature: ByteArray) = refusing {
        primitive(Ed25519PublicKey.create(Bytes.copyFrom(public)), PublicKeyVerify::class.java).verify(signature, message)
    } != null

    override fun hpkeSeal(public: ByteArray, info: ByteArray, plain: ByteArray): ByteArray =
        primitive(HpkePublicKey.create(hpke, Bytes.copyFrom(public), null), HybridEncrypt::class.java).encrypt(plain, info)

    override fun hpkeOpen(secret: ByteArray, info: ByteArray, sealed: ByteArray) = hpkeOpen(hpke, secret, info, sealed)

    fun hpkeOpen(parameters: HpkeParameters, secret: ByteArray, info: ByteArray, sealed: ByteArray) = refusing {
        val public = HpkePublicKey.create(parameters, Bytes.copyFrom(agreementPublic(secret)), null)
        primitive(HpkePrivateKey.create(public, secret(secret)), HybridDecrypt::class.java).decrypt(sealed, info)
    }

    private fun aead(key: ByteArray) = primitive(AesGcmKey.builder().setParameters(gcm).setKeyBytes(secret(key)).build(), Aead::class.java)

    override fun gcmSeal(key: ByteArray, associated: ByteArray, plain: ByteArray): ByteArray = aead(key).encrypt(plain, associated)

    override fun gcmOpen(key: ByteArray, associated: ByteArray, sealed: ByteArray) = refusing { aead(key).decrypt(sealed, associated) }
}
