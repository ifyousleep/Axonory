package com.ifyou.axonory.drive

/** Cryptographically strong random bytes for PKCE verifiers and OAuth state. */
internal expect fun secureRandomBytes(size: Int): ByteArray
