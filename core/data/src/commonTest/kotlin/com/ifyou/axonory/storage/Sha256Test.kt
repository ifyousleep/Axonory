package com.ifyou.axonory.storage

import kotlin.test.Test
import kotlin.test.assertEquals

class Sha256Test {
    /** The examples of FIPS 180 and the lengths around the end of a block. */
    @Test fun knownDigests() {
        for ((text, digest) in listOf(
            "" to "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            "abc" to "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq" to
                "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            "a".repeat(55) to "9f4390f8d30c2dd92ec9f095b65e2b9ae9b0a925a5258e241c9f1e910f734318",
            "a".repeat(64) to "ffe054fe7ae0cb6dc65c3af9b61d5209f439851db43d0ba5997337df154668eb",
            "a".repeat(1_000_000) to "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0",
        )) {
            assertEquals(digest, sha256(text.encodeToByteArray()), "${text.length}")
        }
    }
}
