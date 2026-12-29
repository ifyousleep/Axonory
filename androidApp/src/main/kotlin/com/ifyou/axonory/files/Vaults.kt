package com.ifyou.axonory.files

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.ifyou.axonory.AppStringResolver
import com.ifyou.axonory.android.storage.PrivateFiles
import com.ifyou.axonory.android.storage.demoRoot
import com.ifyou.axonory.notes.Contents
import com.ifyou.axonory.sample.Example
import com.ifyou.axonory.storage.ImportSource
import com.ifyou.axonory.storage.VaultFolder
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.texts.VaultNames
import com.ifyou.axonory.texts.report
import com.ifyou.axonory.window.Browser
import java.io.File
import java.util.UUID

/** Where a new private vault gets its notes from. */
internal sealed interface Source {
    data object Example : Source
    class Folder(val tree: Uri) : Source
}

/** A vault that leaves the list. Only a private one takes its contents along. */
internal class VaultLoss(
    val id: String,
    val name: String,
    val link: FolderLink?,
    val contents: Contents?,
    val drafts: Int,
    val open: Boolean,
    val text: String,
)

/** Abstraction over persisted URI permissions and folder opening for vault storage. */
internal interface FolderAccess {
    fun hasPermission(tree: Uri): Boolean
    fun hasAnyPermission(tree: Uri): Boolean
    fun keep(tree: Uri)
    fun release(tree: Uri)
    fun open(tree: Uri, drafts: File): Folders
}

private class SafFolderAccess(private val resolver: () -> ContentResolver, private val strings: AppStringResolver) : FolderAccess {
    override fun hasPermission(tree: Uri): Boolean =
        resolver().persistedUriPermissions.any { it.uri == tree && it.isReadPermission && it.isWritePermission }

    override fun hasAnyPermission(tree: Uri): Boolean = resolver().persistedUriPermissions.any { it.uri == tree }

    override fun keep(tree: Uri) = Folders.keep(resolver(), tree)

    override fun release(tree: Uri) = Folders.release(resolver(), tree)

    override fun open(tree: Uri, drafts: File): Folders = Folders.at(resolver(), tree, drafts, strings)
}

/** The vaults on this device: private ones, folders of the user and the demo.
 * The only place that makes, opens and removes them. Everything here runs on the writer's worker. */
internal class Vaults(
    private val prefs: VaultPreferences,
    private val home: File,
    private val resolver: () -> ContentResolver,
    private val example: ImportSource = Example,
    private val folderAccess: FolderAccess,
    private val strings: AppStringResolver,
    private val demo: (drafts: File) -> Browser,
) {
    constructor(
        prefs: VaultPreferences,
        home: File,
        resolver: () -> ContentResolver,
        example: ImportSource = Example,
        strings: AppStringResolver,
        demo: (drafts: File) -> Browser,
    ) : this(prefs, home, resolver, example, SafFolderAccess(resolver, strings), strings, demo)
    companion object {
        fun create(context: Context, prefs: VaultPreferences, strings: AppStringResolver): Vaults = Vaults(
            prefs = prefs,
            home = context.noBackupFilesDir,
            resolver = { context.contentResolver },
            strings = strings,
            demo = { Demo(demoRoot(context), it) },
        )
    }

    /** Private vaults by UUID and the ways to the folders. Everything else about a folder lies in it. */
    class Known(val names: Map<String, String>, val links: Map<String, FolderLink>)

    /** A vault that has just been made or found, with what the user should know about it. */
    class Entered(val browser: Browser, val report: String = "", val remembered: Boolean = false)

    private val roots get() = home.canonicalFile.resolve("Working")
    private val folderDrafts get() = home.canonicalFile.resolve("Folders")
    private val demoDrafts get() = home.resolve("Drafts")

    private fun write(change: MutableMap<String, Any?>.() -> Unit) = prefs.update(change)

    private fun privateName(id: String) = VaultNames.label(prefs.getString("origin.$id"))

    fun known(): Known {
        val ids = privateVaults(roots)
        val existing = ids.mapNotNull { id -> prefs.getString("origin.$id")?.let { id to it } }.toMap()
        val missing = VaultNames.legacyOrigins(ids, existing)
        if (missing.isNotEmpty()) {
            write { missing.forEach { (id, origin) -> put("origin.$id", origin) } }
        }
        return Known(ids.associateWith(::privateName), links())
    }

    private fun links() = prefs.all().filterKeys { it.startsWith("folder.") }.mapNotNull { (key, value) ->
        FolderLink.decode(value as? String)?.let { key.removePrefix("folder.") to it }
    }.sortedBy { it.second.name }.toMap()

    /** The vault or the demo that was open last. Null on the first start. */
    fun last(): Browser? {
        val id = prefs.getString("working")
        return if (id != null || prefs.getBoolean("demo")) open(id) else null
    }

    fun remember(browser: Browser) {
        val id = (browser as? WorkingBrowser)?.identity
        val demo = id == null
        if (prefs.getString("working") == id && prefs.getBoolean("demo") == demo) return
        write {
            if (id == null) remove("working") else put("working", id)
            put("demo", demo)
        }
    }

    /** Null opens the demo. */
    fun open(id: String?): Browser {
        if (id == null) return demo(demoDrafts)
        val link = links()[id]
        return if (link != null) {
            openFolder(id, link).browser()
        } else {
            val root = root(id)
            val vault = WorkingVault(PrivateFiles(root))
            WorkingBrowser(vault, label = privateName(id), privatePath = root.path)
        }
    }

    private fun root(id: String): File {
        require(UUID.fromString(id).toString() == id)
        check(roots == roots.canonicalFile)
        return roots.resolve(id)
    }

    /** A vault that was not filled completely is unusable and must not keep a copy of the data. */
    fun fill(source: Source): Entered {
        val root = root(UUID.randomUUID().toString())
        val from = when (source) {
            Source.Example -> example
            is Source.Folder -> Tree(resolver(), source.tree, demoDrafts)
        }
        check(root.mkdirs())
        try {
            val vault = WorkingVault(PrivateFiles(root))
            val report = vault.initialize(from).checked().report
            vault.list("").checked()
            val folder = (from as? Tree)?.folderName
            val origins = prefs.all().filterKeys { it.startsWith("origin.") }.values.filterIsInstance<String>()
            val origin = VaultNames.origin(folder, origins)
            val browser = WorkingBrowser(vault, label = VaultNames.label(origin), privatePath = root.path)
            write {
                put("origin.${vault.identity}", origin)
                put("working", vault.identity)
                put("demo", false)
            }
            return Entered(browser, report, remembered = true)
        } catch (e: Exception) {
            root.deleteRecursively()
            throw e
        }
    }

    private fun Folders.Opened.browser() = WorkingBrowser(vault, link)

    private fun openFolder(id: String, link: FolderLink): Folders.Opened {
        val tree = link.tree.toUri()
        if (!folderAccess.hasPermission(tree)) {
            throw Refusal(strings.folderNoAccess(link.displayPath(strings.internalStoragePrefix)))
        }
        val found = folderAccess.open(tree, folderDrafts).open(link.key)
        if (found.vault.identity != id) {
            throw Refusal(strings.vaultWrongFolder(link.displayPath(strings.internalStoragePrefix)))
        }
        return found
    }

    fun createIn(tree: Uri, name: String, copy: WorkingBrowser?) = enter(tree) { it.create(name, copy?.vault) }

    fun openIn(tree: Uri) = enter(tree) { folders ->
        val opened = folders.open()
        val known = links()[opened.vault.identity]
        // Two folders with one identity would share drafts and revisions.
        if (known != null && known.key != opened.link.key &&
            runCatching { openFolder(opened.vault.identity, known) }.isSuccess
        ) {
            throw Refusal(strings.vaultCopyAlreadyConnected(known.displayPath(strings.internalStoragePrefix)))
        }
        opened
    }

    private fun enter(tree: Uri, action: (Folders) -> Folders.Opened): Entered {
        val held = folderAccess.hasAnyPermission(tree)
        folderAccess.keep(tree)
        try {
            val opened = action(folderAccess.open(tree, folderDrafts))
            val browser = opened.browser()
            // Validate readability before updating persisted links or releasing the previous folder grant.
            browser.notes.list("").checked()
            val id = opened.vault.identity
            val before = links()[id]
            write {
                put("folder.$id", opened.link.encode())
                put("working", id)
                put("demo", false)
            }
            if (before != null) release(before)
            return Entered(browser, opened.report, remembered = true)
        } catch (e: Exception) {
            if (!held) folderAccess.release(tree)
            throw e
        }
    }

    /** Tells what was left out or renamed. Empty when everything went as it is. */
    fun export(browser: WorkingBrowser, to: Uri): String {
        val tree = Tree(resolver(), to, demoDrafts)
        check(tree.childrenAt("").isEmpty())
        val report = browser.vault.exportTo(tree).checked().report
        val renamed = tree.renamed
        val names = if (renamed.isEmpty()) {
            ""
        } else {
            strings.vaultExportRenamed(
                renamed.size,
                renamed.take(5).joinToString("; "),
                renamed.size > 5,
            )
        }
        return listOf(report, names).filter { it.isNotEmpty() }.joinToString(". ")
    }

    /** What the user loses with a vault, for the question before it. */
    fun loss(id: String, link: FolderLink?, open: Boolean): VaultLoss {
        val contents = if (link != null) {
            null
        } else {
            runCatching { WorkingVault(PrivateFiles(roots.resolve(id))).contents() }.getOrNull()
        }
        val waiting = folderDrafts.resolve(id).list().orEmpty().count { it.endsWith(".draft") }
        val text = when {
            link != null -> strings.vaultLossLinked(link.displayPath(strings.internalStoragePrefix), waiting)
            contents == null -> strings.vaultLossUnreadable
            else -> strings.vaultLossPrivate(contents.notes, contents.drafts, contents.attachments, contents.trashed)
        }
        return VaultLoss(id, link?.name ?: privateName(id), link, contents, waiting, open, text)
    }

    /** A vault in a folder is only forgotten. Its files are never touched, its drafts wait on the device. */
    fun remove(id: String, link: FolderLink?): Known {
        write {
            remove("folder.$id")
            remove("origin.$id")
            if (get("working") == id) remove("working")
        }
        // The copy has the words of the notes and can be made again. Drafts exist nowhere else.
        if (link == null) {
            eraseVault(roots, id)
        } else {
            folderDrafts.resolve(id).resolve(VaultFolder.COPY).delete()
            folderDrafts.resolve(id).resolve(VaultFolder.SEARCH).delete()
            release(link)
        }
        return known()
    }

    /** Several vaults may lie in one granted folder. */
    private fun release(link: FolderLink) {
        if (links().values.none { it.tree == link.tree }) folderAccess.release(link.tree.toUri())
    }
}
