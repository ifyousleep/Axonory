package com.ifyou.axonory.files

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import com.ifyou.axonory.SyncKeyCache
import com.ifyou.axonory.SyncKeyCacheLoad
import com.ifyou.axonory.SyncKeyCacheState
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

private const val PROVIDER = "AndroidKeyStore"

/** The wrapping key of the cache. It never leaves the key store. */
internal interface SyncCacheKeys {
    fun existing(): SecretKey?

    /** New keys whose hardware was confirmed, the best first. Each takes the place of the one before it. */
    fun fresh(): Sequence<SecretKey>

    fun delete()
}

/**
 * Vault keys between two starts of the app, as ADR 0010 proposes: a file without backup, encrypted under a key that
 * hardware holds and nobody can export. Without confirmed hardware there is no file at all.
 */
internal class AndroidSyncKeyCache(private val file: File, private val keys: SyncCacheKeys, private val deviceLocked: () -> Boolean) :
    SyncKeyCache {
    constructor(context: Context) : this(
        File(context.noBackupFilesDir, FILE_NAME),
        KeystoreCacheKeys(context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)),
        { context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true },
    )

    @Synchronized
    override fun load(): SyncKeyCacheLoad {
        if (!file.exists()) return absent()
        return try {
            val key = keys.existing() ?: return broken()
            SyncKeyCacheLoad(SyncKeyCacheState.PRESENT, open(key, file.readBytes()))
        } catch (error: GeneralSecurityException) {
            failed(error)
        } catch (error: ProviderException) {
            failed(error)
        } catch (_: IOException) {
            absent()
        }
    }

    /** Every save has a key of its own, so nothing that an old file held can be opened again. */
    @Synchronized
    override fun save(bytes: ByteArray): Boolean {
        for (key in keys.fresh()) {
            val sealed = try {
                seal(key, bytes)
            } catch (_: GeneralSecurityException) {
                continue // StrongBox may accept a key and refuse to work with it
            } catch (_: ProviderException) {
                continue
            }
            return file.replaceWith(sealed)
        }
        return false
    }

    @Synchronized
    override fun clear() {
        file.delete()
        keys.delete()
    }

    /** A locked device is no reason to ask for the recovery key. Of the rest only what can never open again is deleted. */
    private fun failed(error: Exception): SyncKeyCacheLoad = when {
        deviceLocked() -> SyncKeyCacheLoad(SyncKeyCacheState.LOCKED)
        error is BadPaddingException || error is KeyPermanentlyInvalidatedException -> broken()
        else -> absent()
    }

    private fun broken(): SyncKeyCacheLoad {
        clear()
        return absent()
    }

    private fun absent() = SyncKeyCacheLoad(SyncKeyCacheState.ABSENT)

    private fun seal(key: SecretKey, bytes: ByteArray): ByteArray = Cipher.getInstance(TRANSFORMATION).run {
        init(Cipher.ENCRYPT_MODE, key) // the key store draws the nonce itself
        updateAAD(label)
        iv + doFinal(bytes)
    }

    private fun open(key: SecretKey, sealed: ByteArray): ByteArray {
        if (sealed.size < NONCE_BYTES + TAG_BITS / 8) throw BadPaddingException()
        return Cipher.getInstance(TRANSFORMATION).run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES))
            updateAAD(label)
            doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
        }
    }

    private companion object {
        const val FILE_NAME = "sync-keys"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        val label = "axonory-sync-cache/v1".toByteArray()
    }
}

internal class KeystoreCacheKeys(
    private val strongBox: Boolean,
    /** Only the check on an emulator, which has no hardware of its own, puts something else here. */
    private val accepted: (SecretKey) -> Boolean = ::isHardwareBacked,
) : SyncCacheKeys {
    private val store by lazy { KeyStore.getInstance(PROVIDER).apply { load(null) } }

    override fun existing(): SecretKey? = store.getKey(ALIAS, null) as? SecretKey

    override fun fresh(): Sequence<SecretKey> = sequence {
        val choices = if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) listOf(true, false) else listOf(false)
        for (inStrongBox in choices) {
            val key = try {
                generate(inStrongBox).takeIf(accepted)
            } catch (_: GeneralSecurityException) {
                null
            } catch (_: ProviderException) {
                null // StrongBoxUnavailableException among others
            }
            if (key != null) yield(key)
        }
    }

    override fun delete() {
        try {
            store.deleteEntry(ALIAS)
        } catch (_: GeneralSecurityException) {
            // The file is gone already, and the next key takes the same alias.
        }
    }

    private fun generate(inStrongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        if (inStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) spec.setIsStrongBoxBacked(true)
        // Before Android 15 this flag loses keys or does nothing for symmetric ones.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) spec.setUnlockedDeviceRequired(true)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec.build()) }.generateKey()
    }

    private companion object {
        const val ALIAS = "axonory-sync-cache"
    }
}

private fun isHardwareBacked(key: SecretKey): Boolean {
    val info = SecretKeyFactory.getInstance(key.algorithm, PROVIDER).getKeySpec(key, KeyInfo::class.java) as KeyInfo
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        isConfirmedHardware(info.securityLevel)
    } else {
        @Suppress("DEPRECATION")
        info.isInsideSecureHardware
    }
}

/** Only the two levels that Android names as secure hardware. An unknown level is not a confirmation. */
internal fun isConfirmedHardware(securityLevel: Int): Boolean =
    securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT || securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX
