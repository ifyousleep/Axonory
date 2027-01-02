package com.ifyou.axonory.crypto

import kotlin.native.HiddenFromObjC

/** Why an object was not written or read. None of the reasons carries bytes of a key, a plaintext or an object. */
@HiddenFromObjC
enum class SyncRefusal {
    /** Larger than [SyncFormat.MAX_OBJECT_BYTES]. */
    TOO_LARGE,

    /** Not an object of this format at all. */
    MAGIC,
    VERSION,
    KIND,

    /** A truncated field, an identifier out of bounds or bytes that nothing declares. */
    MALFORMED,

    /** A well-formed object of another vault, another incarnation or another name. */
    CONTEXT,
    KDF,

    /** The tag does not fit: another key, changed bytes or changed associated data. These cannot be told apart. */
    AUTHENTICATION,

    /** The platform library failed while writing. */
    LIBRARY,
}

@HiddenFromObjC
class SyncCryptoException(val refusal: SyncRefusal) : Exception(refusal.name)

internal fun refuse(refusal: SyncRefusal): Nothing = throw SyncCryptoException(refusal)
