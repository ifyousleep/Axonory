package com.ifyou.axonory.views

import com.ifyou.axonory.forms.CardRules
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.projectKey
import com.ifyou.axonory.vault.FolderNames
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.nfc

/** A folder among the notes of a project. Notes counts those of the project in it and below.
 * The title is its name, and the whole path when it lies apart from the folder of the project. */
class FolderRow(val path: String, val title: String, val notes: Int)

/** Which folders of the vault a project shows. Only the property makes a note a part of the project, so folders help to sort its notes
 * and never add one. An empty folder names no project and is shown by its place: below the folder of the project. */
internal class ProjectFolders(
    registered: List<String>,
    descriptions: List<KnowledgeNote>,
    /** The only valid description of the project. */
    description: KnowledgeNote?,
    notes: List<KnowledgeNote>,
) {
    private val owners = descriptions.groupBy({ it.folder }, { projectKey(requireNotNull(it.project)) }).mapValues { it.value.toSet() }
    private val spelled = registered.associateBy(::folded)

    /** Where the folders of the project are proposed: next to its description. Projects that share a folder, or lie in the root of the
     * vault, get one with the name of the project there. It may not exist yet. Null without a description. */
    val root: String? = description?.let(::home)

    /** The places of other projects inside this one. Their empty folders are not ours. */
    private val foreign = if (root == null || description == null) {
        emptyList()
    } else {
        descriptions.filter { projectKey(requireNotNull(it.project)) != projectKey(requireNotNull(description.project)) }
            .map(::home).filter { it != root && it.inside(root) }.distinct()
    }

    /** The notes of the project at and below every folder that has them. */
    private val counts = HashMap<String, Int>().also { counts ->
        for (note in notes) {
            generateSequence(note.folder) { Paths.parent(it) }.takeWhile { it.isNotEmpty() }
                .forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
    }
    private val children = registered.filter { it in counts || reaches(it) }.groupBy { Paths.parent(it) }

    /** Folders with notes of the project that lie apart. Of two that lie in each other only the outer one. */
    private val apart = notes.mapTo(LinkedHashSet()) { it.folder }.let { all ->
        all.filter { folder ->
            val near = root != null && (folder == root || folder.inside(root) || root.inside(folder))
            folder.isNotEmpty() && !near && all.none { it.isNotEmpty() && folder.inside(it) }
        }
    }

    /** Whether the project would show an empty folder with this path. */
    fun reaches(path: String) = root != null && path.inside(root) && foreign.none { path == it || path.inside(it) }

    fun has(path: String) = children[Paths.parent(path)]?.contains(path) == true

    /** Null is the list of the project itself. */
    fun rows(folder: String?): List<FolderRow> {
        val own = (folder ?: root)?.let { children[it] }.orEmpty().sortedWith(byName)
            .map { FolderRow(it, it.substringAfterLast('/'), counts[it] ?: 0) }
        return if (folder != null) own else own + apart.sortedWith(byName).map { FolderRow(it, it, counts.getValue(it)) }
    }

    private fun home(note: KnowledgeNote): String {
        if (note.folder.isNotEmpty() && owners.getValue(note.folder).size == 1) return note.folder
        val name = FolderNames.portable(CardRules.cut(FolderNames.portable(requireNotNull(note.project))))
        return Paths.child(note.folder, name).let { spelled[folded(it)] ?: it }
    }
}

private val byName = compareBy<String>({ it.lowercase() }, { it })
private val KnowledgeNote.folder get() = version.address.folder
private fun String.inside(folder: String) = length > folder.length && startsWith(folder) && this[folder.length] == '/'

/** How the vault compares names. */
internal fun folded(path: String) = nfc(path).lowercase()
