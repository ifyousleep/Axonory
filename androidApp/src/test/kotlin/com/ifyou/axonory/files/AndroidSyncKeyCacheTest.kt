package com.ifyou.axonory.files

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import com.ifyou.axonory.SyncKeyCacheState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** The key store itself runs only on a device, see androidApp/keys.sh. Here its keys are ordinary ones. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidSyncKeyCacheTest {
    @get:Rule val folder = TemporaryFolder()

    private class Keys : SyncCacheKeys {
        var key: SecretKey? = null
        var offers = 1
        var refusal: Exception? = null
        private var drawn = 0
        override fun existing(): SecretKey? {
            refusal?.let { throw it }
            return key
        }

        override fun fresh() = sequence {
            repeat(offers) { _ ->
                key = SecretKeySpec(ByteArray(32) { index -> (drawn + index).toByte() }, "AES")
                drawn++
                yield(checkNotNull(key))
            }
        }

        override fun delete() {
            key = null
        }
    }

    private val secret = "not a real key".toByteArray()
    private val keys = Keys()
    private var locked = false
    private lateinit var file: File
    private lateinit var cache: AndroidSyncKeyCache

    @Before fun open() {
        file = folder.root.resolve("no_backup/sync-keys")
        cache = AndroidSyncKeyCache(file, keys) { locked }
    }

    private fun state() = cache.load().state

    @Test fun comesBackAfterARestartAndOnlyEncrypted() {
        assertEquals(SyncKeyCacheState.ABSENT, state())
        assertTrue(cache.save(secret))
        assertFalse("not a real key" in file.readBytes().decodeToString())
        val restarted = AndroidSyncKeyCache(file, keys) { false }
        assertArrayEquals(secret, restarted.load().bytes)
        val first = file.readBytes()
        assertTrue(cache.save(secret))
        assertFalse(first.contentEquals(file.readBytes()))
        cache.clear()
        assertFalse(file.exists())
        assertNull(keys.key)
    }

    @Test fun withoutConfirmedHardwareThereIsNoFile() {
        keys.offers = 0
        assertFalse(cache.save(secret))
        assertFalse(file.exists())
        assertEquals(SyncKeyCacheState.ABSENT, state())
    }

    @Test fun aSecondKeyServesWhenTheFirstRefusesToWork() {
        val picky = object : SyncCacheKeys by keys {
            override fun fresh() = sequence<SecretKey> {
                yield(SecretKeySpec(ByteArray(5), "AES"))
                yieldAll(keys.fresh())
            }
        }
        assertTrue(AndroidSyncKeyCache(file, picky) { false }.save(secret))
        assertArrayEquals(secret, cache.load().bytes)
    }

    @Test fun aLockedDeviceKeepsTheCache() {
        cache.save(secret)
        locked = true
        for (error in listOf(
            UserNotAuthenticatedException(),
            GeneralSecurityException(),
            ProviderException(),
            KeyPermanentlyInvalidatedException(),
        )) {
            keys.refusal = error
            assertEquals(SyncKeyCacheState.LOCKED, state())
        }
        locked = false
        keys.refusal = null
        assertArrayEquals(secret, cache.load().bytes)
    }

    @Test fun whatCannotOpenAgainIsDeleted() {
        cache.save(secret)
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it.last().toInt() xor 1).toByte() })
        assertEquals(SyncKeyCacheState.ABSENT, state())
        assertFalse(file.exists())
        assertNull(keys.key)

        cache.save(secret)
        file.writeBytes(ByteArray(3))
        assertEquals(SyncKeyCacheState.ABSENT, state())
        assertFalse(file.exists())

        cache.save(secret)
        keys.refusal = KeyPermanentlyInvalidatedException()
        assertEquals(SyncKeyCacheState.ABSENT, state())
        assertFalse(file.exists())

        keys.refusal = null
        cache.save(secret)
        keys.key = null // a restored file without its alias
        assertEquals(SyncKeyCacheState.ABSENT, state())
        assertFalse(file.exists())
    }

    @Test fun aPassingFaultDeletesNothing() {
        cache.save(secret)
        for (error in listOf(ProviderException(), GeneralSecurityException())) {
            keys.refusal = error
            assertEquals(SyncKeyCacheState.ABSENT, state())
        }
        keys.refusal = null
        assertArrayEquals(secret, cache.load().bytes)
    }

    @Test fun onlyTwoLevelsAreHardware() {
        val levels = listOf(
            KeyProperties.SECURITY_LEVEL_SOFTWARE,
            KeyProperties.SECURITY_LEVEL_UNKNOWN,
            KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE,
            KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT,
            KeyProperties.SECURITY_LEVEL_STRONGBOX,
        )
        assertEquals(listOf(false, false, false, true, true), levels.map(::isConfirmedHardware))
    }
}
