package com.ifyou.axonory.views

import com.ifyou.axonory.forms.CardRules
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.ProjectKey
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

    /** The place of the project of every description, by the note. Two projects never share one: portable names may be equal, and
     * a project may already live in the folder that has the name of another one. */
    private val homes = HashMap<String, String>().also { homes ->
        val taken = HashMap<String, ProjectKey>()
        fun take(note: KnowledgeNote, places: Sequence<String>) {
            val key = projectKey(requireNotNull(note.project))
            homes[note.version.noteId] = places.first { taken.getOrPut(folded(it)) { key } == key }
        }
        val (own, shared) = descriptions.partition { it.folder.isNotEmpty() && owners.getValue(it.folder).size == 1 }
        for (note in own) take(note, sequenceOf(note.folder))
        // The name goes to the description whose file has it, too, so that another project cannot take it later.
        val order = compareBy<KnowledgeNote>({ folded(it.version.address.path) != folded(named(it) + ".md") }, { it.version.address.path })
        for (note in shared.sortedWith(order)) {
            val name = named(note)
            take(note, generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name $it" }.map { spelled[folded(it)] ?: it })
        }
    }

    /** Where the folders of the project are proposed: next to its description. Projects that share a folder, or lie in the root of the
     * vault, get one with the name of the project there, and with a number if it is taken. It may not exist yet. Null without a
     * description. */
    val root: String? = description?.let { homes.getValue(it.version.noteId) }

    /** The places of other projects inside this one. Their empty folders are not ours. */
    private val foreign = if (root == null || description == null) {
        emptyList()
    } else {
        descriptions.filter { projectKey(requireNotNull(it.project)) != projectKey(requireNotNull(description.project)) }
            .map { homes.getValue(it.version.noteId) }.filter { it != root && it.inside(root) }.distinct()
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

    /** The folder with the name of the project next to its description. */
    private fun named(note: KnowledgeNote) =
        Paths.child(note.folder, FolderNames.portable(CardRules.cut(FolderNames.portable(requireNotNull(note.project)))))
}

private val byName = compareBy<String>({ it.lowercase() }, { it })
private val KnowledgeNote.folder get() = version.address.folder
private fun String.inside(folder: String) = length > folder.length && startsWith(folder) && this[folder.length] == '/'

/** How the vault compares names. */
internal fun folded(path: String) = nfc(path).lowercase()
