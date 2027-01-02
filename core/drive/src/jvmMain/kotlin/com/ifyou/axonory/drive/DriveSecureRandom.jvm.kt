package com.ifyou.axonory.drive

import java.security.SecureRandom

private val driveSecureRandom = SecureRandom()

internal actual fun secureRandomBytes(size: Int): ByteArray {
    require(size > 0)
    return ByteArray(size).also(driveSecureRandom::nextBytes)
}
