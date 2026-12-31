package com.ifyou.axonory.e2ee

import java.util.Base64

/** Everything follows from 256 random bits that stay on paper. */
class RecoverySecret(private val crypto: Crypto, private val secret: ByteArray) {
    private fun derive(purpose: String, size: Int = KEY_SIZE) = crypto.hkdfSha256(secret, ByteArray(0), joined("recovery-$purpose"), size)

    val seed = derive("signing")
    val agreement = derive("agreement")
    val signingPublic = Id(crypto.signingPublic(seed))
    val agreementPublic = Id(crypto.agreementPublic(agreement))
    val vault = alias(derive("vault-alias", 16))
    val incarnation = alias(derive("incarnation-alias", 16))
}

/** Random or derived names from the alphabet that SYNC_DESIGN allows for objects. */
fun alias(bytes: ByteArray = randomBytes(16)): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
