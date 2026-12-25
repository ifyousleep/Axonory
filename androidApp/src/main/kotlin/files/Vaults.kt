package com.ifyou.axonory.files

import android.app.Application
import android.content.ContentResolver
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.net.toUri
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.sample.Example
import com.ifyou.axonory.storage.*
import com.ifyou.axonory.texts.report
import com.ifyou.axonory.vault.*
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
    val id: String, val name: String, val link: FolderLink?, val contents: Contents?, val drafts: Int, val open: Boolean
) {
    val text get() = when {
        link != null -> "Хранилище исчезнет из списка. Файлы не изменятся и останутся в папке «${link.path}». " +
            "Чтобы вернуть его, нажмите «Открыть существующее» и укажите эту папку." +
            if (drafts == 0) "" else " Несохранённые черновики ($drafts) останутся в приложении и появятся вместе с ним."
        contents == null -> "Содержимое не читается, поэтому неизвестно, что будет стёрто. Вернуть его будет нельзя."
        else -> "Будут стёрты заметки: ${contents.notes}, несохранённые черновики: ${contents.drafts}, " +
            "вложения: ${contents.attachments}, записи в корзине: ${contents.trashed}. Вернуть их будет нельзя. " +
            "Папки, из которых вы импортировали или куда экспортировали, не изменятся."
    }
}

/** The vaults on this device: private ones, folders of the user and the demo.
 * The only place that makes, opens and removes them. Everything here runs on the writer's worker. */
internal class Vaults(
    private val prefs: SharedPreferences, private val home: File, private val resolver: () -> ContentResolver,
    private val example: ImportSource = Example, private val demo: (drafts: File) -> Browser
) {
    constructor(app: Application) : this(app.getSharedPreferences("vault", 0), app.noBackupFilesDir,
        { app.contentResolver }, demo = { Demo(demoRoot(app), it) })

    /** Private vaults by UUID and the ways to the folders. Everything else about a folder lies in it. */
    class Known(val ids: List<String>, val links: Map<String, FolderLink>)

    /** A vault that has just been made or found, with what the user should know about it. */
    class Entered(val browser: Browser, val report: String = "")

    private val roots get() = home.canonicalFile.resolve("Working")
    private val folderDrafts get() = home.canonicalFile.resolve("Folders")
    private val demoDrafts get() = home.resolve("Drafts")

    private fun write(change: SharedPreferences.Editor.() -> Unit) = check(prefs.edit().apply(change).commit())

    fun known() = Known(privateVaults(roots), links())

    private fun links() = prefs.all.filterKeys { it.startsWith("folder.") }.mapNotNull { (key, value) ->
        FolderLink.decode(value as? String)?.let { key.removePrefix("folder.") to it }
    }.sortedBy { it.second.name }.toMap()

    /** The vault or the demo that was open last. Null on the first start. */
    fun last(): Browser? {
        val id = prefs.getString("working", null)
        return if (id != null || prefs.getBoolean("demo", false)) open(id) else null
    }

    fun remember(browser: Browser) {
        val id = (browser as? WorkingBrowser)?.identity
        write { putString("working", id).putBoolean("demo", id == null) }
    }

    /** Null opens the demo. */
    fun open(id: String?): Browser {
        if (id == null) return demo(demoDrafts)
        val link = links()[id]
        return if (link != null) openFolder(id, link).browser() else WorkingBrowser(WorkingVault(PrivateFiles(root(id))))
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
            return Entered(WorkingBrowser(vault), vault.initialize(from).checked().report)
        } catch (e: Exception) {
            root.deleteRecursively()
            throw e
        }
    }

    private fun Folders.Opened.browser() = WorkingBrowser(vault, link)

    private fun openFolder(id: String, link: FolderLink): Folders.Opened {
        val found = Folders.at(resolver(), link.tree.toUri(), folderDrafts).open(link.key)
        if (found.vault.identity != id) throw Refusal("В папке «${link.path}» теперь другое хранилище. Нажмите «Открыть существующее» и укажите нужную.")
        return found
    }

    fun createIn(tree: Uri, name: String, copy: WorkingBrowser?) = enter(tree) { it.create(name, copy?.vault) }

    fun openIn(tree: Uri) = enter(tree) { folders ->
        val opened = folders.open()
        val known = links()[opened.vault.identity]
        // Two folders with one identity would share drafts and revisions.
        if (known != null && known.key != opened.link.key &&
            runCatching { openFolder(opened.vault.identity, known) }.isSuccess) {
            throw Refusal("Это копия хранилища, которое уже подключено: ${known.path}. Копия не открыта и не изменена.")
        }
        opened
    }

    private fun enter(tree: Uri, action: (Folders) -> Folders.Opened): Entered {
        val resolver = resolver()
        val held = resolver.persistedUriPermissions.any { it.uri == tree }
        Folders.keep(resolver, tree)
        try {
            val opened = action(Folders.at(resolver, tree, folderDrafts))
            val before = links()[opened.vault.identity]
            write { putString("folder." + opened.vault.identity, opened.link.encode()) }
            if (before != null) release(before)
            return Entered(opened.browser(), opened.report)
        } catch (e: Exception) {
            if (!held) Folders.release(resolver, tree)
            throw e
        }
    }

    /** Tells what was left out or renamed. Empty when everything went as it is. */
    fun export(browser: WorkingBrowser, to: Uri): String {
        val tree = Tree(resolver(), to, demoDrafts)
        check(tree.childrenAt("").isEmpty())
        val report = browser.vault.exportTo(tree).checked().report
        val renamed = tree.renamed
        val names = if (renamed.isEmpty()) "" else "Система заменила имена: ${renamed.size}. " +
            renamed.take(5).joinToString("; ") + if (renamed.size > 5) "; …" else ""
        return listOf(report, names).filter { it.isNotEmpty() }.joinToString(". ")
    }

    /** What the user loses with a vault, for the question before it. */
    fun loss(id: String, link: FolderLink?, open: Boolean): VaultLoss {
        val contents = if (link != null) null
            else runCatching { WorkingVault(PrivateFiles(roots.resolve(id))).contents() }.getOrNull()
        val waiting = folderDrafts.resolve(id).list().orEmpty().count { it.endsWith(".draft") }
        return VaultLoss(id, link?.name ?: privateName(id), link, contents, waiting, open)
    }

    /** A vault in a folder is only forgotten. Its files are never touched, its drafts wait on the device. */
    fun remove(id: String, link: FolderLink?): Known {
        val last = prefs.getString("working", null) == id
        // The copy has the words of the notes and can be made again. Drafts exist nowhere else.
        if (link == null) eraseVault(roots, id) else folderDrafts.resolve(id).resolve(VaultFolder.COPY).delete()
        write {
            remove("folder.$id")
            if (last) remove("working")
        }
        if (link != null) release(link)
        return known()
    }

    /** Several vaults may lie in one granted folder. */
    private fun release(link: FolderLink) {
        if (links().values.none { it.tree == link.tree }) Folders.release(resolver(), link.tree.toUri())
    }
}
