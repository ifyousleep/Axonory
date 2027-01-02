package com.ifyou.axonory.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val VAULT = "vault"
private const val INCARNATION = "inc"

class SyncCipherTest {
    private val primitives = TinkPrimitives()
    private val cipher = SyncCipher(primitives)
    private val key = VaultKey.generate(primitives)
    private val recovery = RecoveryKey.generate(primitives)
    private val plain = "synthetic".encodeToByteArray()

    private fun note(id: String = "obj", publication: String = "pub", parents: List<String> = listOf("parent")) =
        EnvelopeHeader(VAULT, INCARNATION, id, publication, parents)

    private fun wrap(
        id: String,
        generation: Long,
        secret: RecoveryKey = recovery,
        vaultKey: VaultKey = key,
        incarnation: String = INCARNATION,
    ) = FoundObject(id, cipher.wrap(vaultKey, secret, VAULT, incarnation, id, generation))

    private fun refusal(work: () -> Unit) = assertFailsWith<SyncCryptoException> { work() }.refusal

    @Test fun everyFieldIsAuthenticated() {
        // Each header is well formed, so only the associated data and the derived key can notice the change.
        val headers = listOf(
            EnvelopeHeader("other", INCARNATION, "obj", "pub", listOf("parent")),
            EnvelopeHeader(VAULT, "other", "obj", "pub", listOf("parent")),
            note(id = "other"),
            note(publication = "other"),
            note(parents = listOf("other")),
            note(parents = emptyList()),
            note(parents = listOf("parent", "parent")),
            BlobHeader(VAULT, INCARNATION, "obj", "pub"),
        )
        val sealed = cipher.seal(key, note(), plain)
        val body = sealed.copyOfRange(note().encode().size, sealed.size)
        for (header in headers) {
            val moved = header.encode() + body
            assertEquals(
                SyncRefusal.AUTHENTICATION,
                refusal { cipher.open(key, header.vault, header.incarnation, header.objectId, moved) },
            )
        }
    }

    @Test fun everyFieldOfAWrapIsAuthenticated() {
        val bytes = wrap("w", 7).bytes
        val header = parseObject(bytes).header as WrappedKeyHeader
        val sealed = bytes.copyOfRange(header.encode().size, bytes.size)
        val salt = header.salt
        val other = salt.copyOf().also { it[0] = (it[0] + 1).toByte() }
        for (changed in listOf(
            WrappedKeyHeader("other", INCARNATION, "w", 7, header.kdf, salt),
            WrappedKeyHeader(VAULT, "other", "w", 7, header.kdf, salt),
            WrappedKeyHeader(VAULT, INCARNATION, "other", 7, header.kdf, salt),
            WrappedKeyHeader(VAULT, INCARNATION, "w", 8, header.kdf, salt),
            WrappedKeyHeader(VAULT, INCARNATION, "w", 7, header.kdf, other),
        )) {
            val moved = changed.encode() + sealed
            assertEquals(
                SyncRefusal.AUTHENTICATION,
                refusal { cipher.unwrap(recovery, changed.vault, changed.incarnation, changed.objectId, moved) },
            )
        }
        val weaker = WrappedKeyHeader(VAULT, INCARNATION, "w", 7, "pbkdf2", salt).encode() + sealed
        assertEquals(SyncRefusal.KDF, refusal { cipher.unwrap(recovery, VAULT, INCARNATION, "w", weaker) })
    }

    @Test fun associatedDataAloneStopsAChange() {
        // Distinct lists of fields must never give the same bytes, or one header could stand for another.
        val headers = listOf(
            note(publication = "ab", parents = listOf("c")),
            note(publication = "a", parents = listOf("bc")),
            note(publication = "ab", parents = listOf("c", "d")),
            note(publication = "ab", parents = listOf("cd")),
            BlobHeader(VAULT, INCARNATION, "obj", "ab"),
            WrappedKeyHeader(VAULT, INCARNATION, "obj", 1, SyncFormat.KDF_HKDF_SHA256, ByteArray(32)),
        )
        assertEquals(headers.size, headers.map { it.associatedData().toList() }.toSet().size)
        assertEquals(headers.size, headers.map { it.encode().toList() }.toSet().size)
    }

    @Test fun headerRefusesWhatItDoesNotKnow() {
        val sealed = cipher.seal(key, note(), plain)
        fun refusalWith(index: Int, value: Int) =
            refusal { cipher.open(key, VAULT, INCARNATION, "obj", sealed.copyOf().also { it[index] = value.toByte() }) }
        assertEquals(SyncRefusal.MAGIC, refusalWith(0, 'B'.code))
        assertEquals(SyncRefusal.VERSION, refusalWith(5, 2))
        // Snapshot kinds wait for Stage 3.
        for (kind in listOf(0, 3, 5, 6, 255)) assertEquals(SyncRefusal.KIND, refusalWith(6, kind))
        assertEquals(SyncRefusal.MALFORMED, refusalWith(7, 0x7F))
        assertEquals(SyncRefusal.KIND, refusal { cipher.unwrap(recovery, VAULT, INCARNATION, "obj", sealed) })
        assertEquals(SyncRefusal.KIND, refusal { cipher.open(key, VAULT, INCARNATION, "w", wrap("w", 1).bytes) })
        assertEquals(SyncRefusal.MAGIC, refusal { cipher.open(key, VAULT, INCARNATION, "obj", """{"kind":"plain"}""".encodeToByteArray()) })
    }

    @Test fun identifiersAndParentsHaveBounds() {
        val longest = "x".repeat(SyncFormat.MAX_ID_BYTES)
        cipher.open(key, VAULT, INCARNATION, longest, cipher.seal(key, note(id = longest), plain))
        for (bad in listOf("", longest + "x", "я".repeat(65), "\uD800")) {
            assertEquals(SyncRefusal.MALFORMED, refusal { cipher.seal(key, note(id = bad), plain) })
            assertEquals(SyncRefusal.MALFORMED, refusal { cipher.seal(key, note(parents = listOf(bad)), plain) })
        }
        cipher.seal(key, note(parents = List(SyncFormat.MAX_PARENTS) { "p$it" }), plain)
        assertEquals(SyncRefusal.MALFORMED, refusal { cipher.seal(key, note(parents = List(SyncFormat.MAX_PARENTS + 1) { "p" }), plain) })
        for (generation in listOf(0L, -1L, SyncFormat.MAX_GENERATION + 1)) {
            assertEquals(
                SyncRefusal.MALFORMED,
                refusal {
                    wrap("w", generation)
                },
            )
        }
    }

    @Test fun sealingAgainIsAnotherObjectAndKeptBytesAreNot() {
        val first = cipher.seal(key, note(), plain)
        assertFalse(first.contentEquals(cipher.seal(key, note(), plain)))
        repeat(2) { assertContentEquals(plain, cipher.open(key, VAULT, INCARNATION, "obj", first.copyOf()).plain) }
    }

    @Test fun nothingReadableIsSealed() {
        val text = "synthetic note that nobody may read".repeat(20).encodeToByteArray()
        val sealed = cipher.seal(key, note(), text).decodeToString()
        assertFalse("nobody" in sealed)
        val wrapped = wrap("w", 1).bytes.toList()
        assertFalse(wrapped.windowed(8).any { it == key.exportForCache().toList().take(8) || it == recovery.secret().toList().take(8) })
        assertEquals("VaultKey", "$key")
    }

    @Test fun aFailingLibraryNeverWrites() {
        val broken = listOf(
            object : SyncPrimitives by primitives {
                override fun randomBytes(size: Int): ByteArray? = null
            },
            object : SyncPrimitives by primitives {
                override fun randomBytes(size: Int) = ByteArray(size - 1)
            },
            object : SyncPrimitives by primitives {
                override fun hkdfSha256(secret: ByteArray, salt: ByteArray, info: ByteArray, size: Int): ByteArray? = null
            },
            object : SyncPrimitives by primitives {
                override fun seal(key: ByteArray, plain: ByteArray, associated: ByteArray) = plain
            },
        )
        for (library in broken) {
            assertEquals(SyncRefusal.LIBRARY, refusal { SyncCipher(library).seal(key, note(), plain) })
            assertEquals(SyncRefusal.LIBRARY, refusal { SyncCipher(library).wrap(key, recovery, VAULT, INCARNATION, "w", 1) })
        }
        assertNull(primitives.seal(ByteArray(31), plain, plain))
        assertNull(primitives.open(ByteArray(32), ByteArray(5), plain))
    }

    private fun keys(vararg found: FoundObject) = WrappedKeys.among(found.toList(), VAULT, INCARNATION)

    @Test fun highestGenerationWinsAndNothingFallsBack() {
        val new = RecoveryKey.generate(primitives)
        val changed = keys(wrap("w1", 1), wrap("w2", 2, new))
        val opened = assertIs<WrapSelection.Opened>(changed.select(cipher, new))
        assertTrue(opened.vault.key.sameAs(key))
        assertEquals(setOf("w2"), opened.vault.wrapIds)
        assertEquals(setOf("w1"), opened.leftovers)
        assertIs<WrapSelection.CannotOpen>(changed.select(cipher, recovery))
        assertIs<WrapSelection.NoWraps>(keys().select(cipher, recovery))
    }

    @Test fun oneGenerationMayRepeatAKeyButNotHaveTwo() {
        assertIs<WrapSelection.Opened>(keys(wrap("a", 1), wrap("b", 1)).select(cipher, recovery))
        assertIs<WrapSelection.Ambiguous>(
            keys(wrap("a", 1), wrap("b", 1, vaultKey = VaultKey.generate(primitives))).select(cipher, recovery),
        )
        assertIs<WrapSelection.CannotOpen>(keys(wrap("a", 1), wrap("b", 1, RecoveryKey.generate(primitives))).select(cipher, recovery))
    }

    @Test fun foreignObjectsAreNotWrapsButDamagedOnesStop() {
        val good = wrap("w", 1)
        val later = good.bytes.copyOf().also { it[5] = 2 }
        val found = keys(
            good,
            wrap("x", 9, incarnation = "other"),
            FoundObject("note", cipher.seal(key, note("note"), plain)),
            FoundObject("later", later),
        )
        assertIs<WrapSelection.Opened>(found.select(cipher, recovery))
        assertEquals(SyncRefusal.MALFORMED, refusal { keys(good, FoundObject("cut", good.bytes.copyOf(40))) })
        assertEquals(SyncRefusal.MAGIC, refusal { keys(good, FoundObject("junk", ByteArray(40))) })
        // A wrap that was copied to another name does not open there, and it still counts.
        assertIs<WrapSelection.CannotOpen>(keys(good, FoundObject("copy", good.bytes)).select(cipher, recovery))
    }

    @Test fun aHeldKeyGoesOnOnlyWithWrapsItHasSeen() {
        val first = wrap("w1", 1)
        val held = (keys(first).select(cipher, recovery) as WrapSelection.Opened).vault
        assertEquals(WrapCheck.CURRENT, keys(first).check(held))
        assertEquals(WrapCheck.NO_WRAPS, keys().check(held))
        assertEquals(WrapCheck.RECOVERY_KEY_NEEDED, keys(first, wrap("w2", 2)).check(held))
        assertEquals(WrapCheck.RECOVERY_KEY_NEEDED, keys(first, wrap("w1b", 1)).check(held))
        // The same name with other bytes, whatever they claim, is not the wrap that was confirmed.
        for (other in listOf(wrap("w1", 1), wrap("w1", 2), FoundObject("w1", first.bytes.copyOf().also { it[it.size - 1]++ }))) {
            assertEquals(WrapCheck.CHANGED, keys(other).check(held))
            assertEquals(WrapCheck.CHANGED, keys(other, wrap("w9", 9)).check(held))
        }
        assertTrue(held.covers(held))
        assertFalse(held.covers((keys(wrap("w1", 1)).select(cipher, recovery) as WrapSelection.Opened).vault))
        val newer = (keys(wrap("w2", 2)).select(cipher, recovery) as WrapSelection.Opened).vault
        assertEquals(WrapCheck.INCOMPLETE, keys(first).check(newer))
        assertNull(VaultKey.restore(ByteArray(16)))
    }

    @Test fun heldKeysComeBackWholeOrNotAtAll() {
        val vaults = listOf(
            UnlockedVault("one", key, 1, mapOf("a" to byteArrayOf(1, 2), "b" to ByteArray(0))),
            UnlockedVault("two", VaultKey.generate(primitives), SyncFormat.MAX_GENERATION, mapOf("c" to ByteArray(600) { 7 })),
        )
        val bytes = HeldKeys("account", vaults).encode()
        val back = assertNotNull(HeldKeys.decode(bytes))
        assertEquals("account", back.account)
        for ((expected, found) in vaults.zip(back.vaults)) {
            assertTrue(expected.key.sameAs(found.key))
            assertEquals(
                listOf(expected.incarnation, expected.generation, expected.wrapIds),
                listOf(found.incarnation, found.generation, found.wrapIds),
            )
            assertTrue(expected.covers(found))
        }
        for (size in bytes.indices) assertNull(HeldKeys.decode(bytes.copyOf(size)))
        assertNull(HeldKeys.decode(bytes + 0))
        for (index in 0 until 6) assertNull(HeldKeys.decode(bytes.copyOf().also { it[index] = 9 }))
    }
}
