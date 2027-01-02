package com.ifyou.axonory

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Environment
import android.provider.DocumentsContract
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import com.ifyou.axonory.android.storage.PrivateFiles
import com.ifyou.axonory.contract.FolderContract
import com.ifyou.axonory.contract.LargeVault
import com.ifyou.axonory.contract.SyncCryptoContract
import com.ifyou.axonory.contract.VaultBenchmark
import com.ifyou.axonory.crypto.TinkPrimitives
import com.ifyou.axonory.files.AndroidSyncKeyCache
import com.ifyou.axonory.files.FolderFiles
import com.ifyou.axonory.files.FolderStore
import com.ifyou.axonory.files.Folders
import com.ifyou.axonory.files.KeystoreCacheKeys
import com.ifyou.axonory.files.Saf
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/** Measures the core behind the document provider, see bench.sh, or checks on it what a new folder means, see folders.sh.
 * Also checks the library of the sync format and the key store of the system, see keys.sh.
 * Needs no test library.
 * The folder is made here, chosen in the system picker and removed by the script. */
class Benchmark : Instrumentation() {
    private lateinit var options: Bundle

    override fun onCreate(arguments: Bundle) {
        options = arguments
        start()
    }

    override fun onStart() {
        val result = Bundle()
        val done = runCatching {
            when (options.getString("check")) {
                "folders" -> checkFolders()
                "keys" -> checkKeys()
                else -> measure()
            }
        }
        result.putString("stream", done.getOrElse { Log.getStackTraceString(it) } + "\n")
        finish(if (done.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
    }

    private fun measure(): String {
        val size = options.getString("notes", "1000").toInt()
        val rounds = options.getString("rounds", "3").toInt()
        val words = options.getString("words", "0").toInt()
        val name = newName()
        val remoteHome = remote(name)
        val drafts = targetContext.cacheDir.canonicalFile.resolve("bench")
        // The shell copies from here, and it cannot look into the private files of the app. It takes no quotes either.
        val staging = checkNotNull(targetContext.externalCacheDir).resolve("bench-seed")
        drafts.deleteRecursively()
        staging.deleteRecursively()
        check(drafts.mkdirs() && staging.mkdirs())
        val resolver = targetContext.contentResolver
        val tree = granted(name)
        try {
            val folders = Folders.at(resolver, tree, drafts, ResourceAppStrings(targetContext))
            val root = staging.resolve("Большое")
            seed(root, size, words)
            // Copy through shell so Scoped Storage restrictions on targetSdk 37 are respected.
            shell("cp -r ${root.absolutePath} $remoteHome/")
            Thread.sleep(3500) // files that have just been written are always read again
            val report = VaultBenchmark(rounds, ::heap) { folders.open("primary:${place(name)}/Большое").vault }.run()
            val memory = Debug.MemoryInfo().also(Debug::getMemoryInfo)
            val peak = File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmHWM") } ?: "unknown"
            return "notes: $size, own words: $words, rounds: $rounds. Median and p95, ms\n$report\n" +
                "PSS at the end: ${memory.totalPss / 1024} MiB, " +
                "peak: $peak"
        } finally {
            Folders.release(resolver, tree)
            drafts.deleteRecursively()
            staging.deleteRecursively()
        }
    }

    private fun newName() = "AxonoryBench-${System.currentTimeMillis()}" // the system remembers owners of removed files by path

    /** The picker of Android 9 and older gives Documents another address, which the app does not take. */
    private fun place(name: String) = if (Build.VERSION.SDK_INT <
        Build.VERSION_CODES.Q
    ) {
        name
    } else {
        "${Environment.DIRECTORY_DOCUMENTS}/$name"
    }
    private fun remote(name: String) = "/sdcard/${place(name)}"

    /** Makes the folder and lets the user of the picker give access to it. */
    private fun granted(name: String): Uri {
        shell("mkdir -p ${remote(name)}")
        val tree = DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:${place(name)}")
        askFor(tree)
        for (attempt in 1..100) {
            if (runCatching { Folders.keep(targetContext.contentResolver, tree) }.isSuccess) break
            check(attempt < 100) { "no access to $tree" }
            press()
            Thread.sleep(200)
        }
        return tree
    }

    /** Synthetic bytes only. What the security level is depends on the system image, and the check says what it found. */
    private fun checkKeys(): String {
        SyncCryptoContract.verify(TinkPrimitives())
        val file = targetContext.noBackupFilesDir.resolve("sync-keys-check")
        val strongBox = targetContext.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        val secret = ByteArray(300) { it.toByte() }
        // First what the app does here, then the key store itself, whatever holds its keys.
        val kept = KeystoreCacheKeys(strongBox).let { keys ->
            val cache = AndroidSyncKeyCache(file, keys) { false }
            cache.save(secret).also { kept ->
                check(kept == file.isFile)
                check((cache.load().state == SyncKeyCacheState.PRESENT) == kept)
                cache.clear()
            }
        }
        fun keys() = KeystoreCacheKeys(strongBox) { true }
        fun cache() = AndroidSyncKeyCache(file, keys()) { false }
        try {
            repeat(2) {
                check(cache().save(secret))
                check(cache().load().bytes.contentEquals(secret))
            }
            val sealed = file.readBytes()
            file.writeBytes(sealed.also { it[20] = (it[20].toInt() xor 1).toByte() })
            check(cache().load().state == SyncKeyCacheState.ABSENT && !file.exists() && keys().existing() == null)
            check(cache().save(secret))
            keys().delete()
            check(cache().load().state == SyncKeyCacheState.ABSENT && !file.exists())
        } finally {
            cache().clear()
        }
        val found = if (kept) "kept under confirmed hardware" else "not kept, because no hardware was confirmed"
        return "Keys OK on Android ${Build.VERSION.SDK_INT}: $found, StrongBox feature $strongBox"
    }

    /** The contract of the unit tests, on the real provider. The stranger is the shell. */
    private fun checkFolders(): String {
        val name = newName()
        val drafts = targetContext.cacheDir.canonicalFile.resolve("folders")
        drafts.deleteRecursively()
        check(drafts.mkdirs())
        val resolver = targetContext.contentResolver
        val tree = granted(name)
        try {
            shell("mkdir ${remote(name)}/.axonory")
            val id = UUID.randomUUID().toString()
            FolderContract.verify({
                FolderFiles(
                    FolderStore(Saf(resolver, tree), "primary:${place(name)}", ::sha),
                    PrivateFiles(
                        drafts.resolve(id).also {
                            it.mkdirs()
                        },
                    ),
                )
            }) { shell("mkdir ${remote(name)}/$it") }
            return "Folder contract OK on Android ${Build.VERSION.SDK_INT}"
        } finally {
            Folders.release(resolver, tree)
            drafts.deleteRecursively()
        }
    }

    /** A function of its own, so that the texts do not take the memory of what is measured. */
    private fun seed(root: File, size: Int, words: Int) {
        val large = LargeVault(size, words)
        check(root.resolve(".axonory").mkdirs())
        for (folder in large.directories) check(root.resolve(folder).mkdirs())
        for ((file, text) in large.files(UUID.randomUUID().toString(), ::sha)) {
            val target = root.resolve(if (file.startsWith('/')) file.drop(1) else ".axonory/$file")
            target.writeBytes(if (file.endsWith(".bin")) Base64.getDecoder().decode(text) else text.encodeToByteArray())
        }
    }

    private fun heap(): Long {
        repeat(3) {
            Runtime.getRuntime().gc()
            Thread.sleep(100)
        }
        return Runtime.getRuntime().run { totalMemory() - freeMemory() }
    }

    private fun shell(command: String) {
        val stream = uiAutomation.executeShellCommand(command)
        val _ = android.os.ParcelFileDescriptor.AutoCloseInputStream(stream).use { it.readBytes() }
    }

    /** The way of the user: the system picker, opened at the folder. */
    private fun askFor(tree: Uri) {
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val place = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        runOnMainSync {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(DocumentsContract.EXTRA_INITIAL_URI, place),
                99,
            )
        }
    }

    /** First "Use this folder", then "Allow". Both are the main button of their window. */
    private fun press() {
        val window = uiAutomation.rootInActiveWindow ?: return
        if ("documentsui" !in window.packageName.toString()) return
        window.findAccessibilityNodeInfosByViewId("android:id/button1").firstOrNull { it.isEnabled }
            ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun sha(text: String) = sha(text.encodeToByteArray())
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
}
