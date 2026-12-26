package com.ifyou.axonory.storage

import com.ifyou.axonory.forms.CardRules
import com.ifyou.axonory.vault.FolderNames
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status

/** Names that are in use. Filled once, so that many new ones can be checked against it. */
internal class Names(private val files: RowFiles, rows: List<Entry> = emptyList()) {
    private val paths = mutableMapOf<String, String>()
    private val folders = mutableSetOf<String>()
    init {
        rows.forEach(::add)
    }
    fun add(row: Entry) {
        if (!row.live) return
        if (row.name !in paths) paths[row.name] = row.path
        if (row.kind == "dir") folders += row.path
    }
    fun taken(path: String) = paths[nameKey(path)]
    fun folder(path: String) = path.isEmpty() || path in folders

    // Checked for new names only. Older vaults that already hold such twins must stay readable.
    fun ensureFree(path: String) {
        taken(path)?.let { throw Rejected(Status.CONFLICT, Problem(it, Reason.PATH_TAKEN)) }
        if (!files.visible) return
        if (!path.split('/').all(FolderNames::valid)) {
            throw Rejected(Status.FAILED, Problem(path, Reason.NOT_PORTABLE))
        }
        val parent = Paths.parent(path)
        if (!folder(parent)) {
            throw Rejected(Status.CONFLICT, Problem(parent, Reason.FOLDER_MISSING))
        }
        // Files that the vault does not know belong to the user.
        // A system that ignores case refuses to read a file under another spelling of its name.
        if (runCatching { files.get("/$path") }.getOrDefault("") != null) throw Rejected(Status.CONFLICT, Problem(path, Reason.FILE_EXISTS))
    }

    fun vacant(path: String): String {
        val stem = path.substringAfterLast('/').dropLast(3)
        val names = listOf(
            path.substringAfterLast('/'),
            "$stem (restored).md",
            "$stem (${uuid().take(8)}).md",
            "restored-${uuid().take(8)}.md",
        )
        var taken: Rejected? = null
        for (name in names) {
            val next = Paths.child(Paths.parent(path), name)
            if (Paths.document(files.identity, next) == null) continue
            try {
                ensureFree(next)
                return next
            } catch (e: Rejected) {
                taken = e
            }
        }
        throw checkNotNull(taken)
    }

    /** Different names may become the same one. The later gets a number. */
    fun place(row: Entry, folders: Map<String, String>): String {
        // The folder of a deleted note may be gone.
        val parent = Paths.parent(row.path).let { folders[it] ?: it.split('/').joinToString("/", transform = FolderNames::portable) }
        val name = row.portable
        val path = Paths.child(parent, name)
        if (!row.live || taken(path) == null) return path
        val dot = if (row.kind == "dir") -1 else name.lastIndexOf('.')
        val end = if (dot > 0) name.substring(dot) else ""
        return generateSequence(2) { it + 1 }.map { " $it$end" }
            .map { Paths.child(parent, CardRules.cut(name.removeSuffix(end), 120 - it.encodeToByteArray().size).trim() + it) }
            .first { taken(it) == null }
    }
}

/** The closest name that a folder accepts. A name keeps telling notes from attachments. */
internal val Entry.portable get() = FolderNames.portable(path.substringAfterLast('/')).let {
    if (kind == "bin" && it.endsWith(".md", true)) "$it-" else it
}
