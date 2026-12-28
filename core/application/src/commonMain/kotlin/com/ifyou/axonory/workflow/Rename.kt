package com.ifyou.axonory.workflow

import com.ifyou.axonory.knowledge.FileRef
import com.ifyou.axonory.knowledge.KnowledgeIndex
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.LinkIndex
import com.ifyou.axonory.knowledge.NoteLink
import com.ifyou.axonory.knowledge.Resolution
import com.ifyou.axonory.vault.DocumentId
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version

/** New targets for links of one note, by their place in KnowledgeNote.links. */
data class Relink(val note: Version, val targets: Map<Int, String>)

/** Everything that a rename is going to write, so that it can be shown before. It names the version of every note that it touches,
 * and what takes it back is a plan, too. */
data class RenamePlan(
    val note: Version,
    val path: String,
    val links: List<Relink>,
    /** Links that lead to a file only because of the rename that this plan takes back. They may lose it again. */
    val open: Set<LinkPlace> = emptySet(),
)

/** One link by its place in KnowledgeNote.links. */
data class LinkPlace(val note: Version, val at: Int)

/** The problem names the note that keeps the rename from being planned. Strays are links of the note itself that lead to nothing
 * the vault knows and would say another path from the new folder. They stay as they are: a file that was added past the app looks
 * the same here as a mere text in brackets, and only the user can tell. */
class RenamePreview(
    val status: Status,
    val plan: RenamePlan? = null,
    val problem: Problem? = null,
    val strays: List<NoteLink> = emptyList(),
)

/** Saved is the note under its new path. Undo takes back what has been written, also after a refusal halfway.
 * It is null when nothing has been written. */
class RenameResult(val status: Status, val saved: Version? = null, val undo: RenamePlan? = null, val problem: Problem? = null)

/** The notes before and after a rename, and where their links lead. */
internal class RenameCheck(
    private val index: KnowledgeIndex,
    private val files: List<FileRef>,
    private val note: KnowledgeNote,
    to: DocumentId,
) {
    private val moved = note.copy(version = note.version.copy(address = to))
    private val before = LinkIndex(index, files)

    /** Links that would lead elsewhere get new targets. Those that lead nowhere or to several notes stay as they are. */
    fun plan(): RenamePreview {
        val after = LinkIndex(index.updated(listOf(moved), emptySet()), files)
        val links = mutableListOf<Relink>()
        for (source in index.query()) {
            val own = source.version == note.version
            val from = if (own) moved.path else source.path
            val targets = mutableMapOf<Int, String>()
            for ((i, link) in source.links.withIndex()) {
                val file = before.resolve(link, source.path).found
                if (file == null || after.resolve(link, from).found?.id == file.id) continue
                val now = if (file.id == note.version.noteId) file.copy(path = moved.path) else file
                // The text is written before the note moves, so its own links have to be right in both folders.
                targets[i] = after.target(link, from, now, steady = own)
                    ?: return RenamePreview(Status.FAILED, problem = Problem(source.path, Reason.BAD_NAME, now.path))
            }
            if (targets.isNotEmpty()) links += Relink(source.version, targets)
        }
        return RenamePreview(Status.OK, RenamePlan(note.version, moved.path, links), strays = note.links.filter(::strays))
    }

    private fun strays(link: NoteLink): Boolean {
        val place = before.place(link, note.path)
        return place != null && place != before.place(link, moved.path) && before.resolve(link, note.path).resolution == Resolution.MISSING
    }

    /** Every link that leads to one file now still leads to it afterwards, unless the plan takes back what gave it the file. */
    fun keeps(plan: RenamePlan): Boolean {
        val changed = plan.links.associate { it.note.noteId to checkNotNull(index.get(it.note.noteId)).relinked(it.targets) }
        val own = moved.copy(links = (changed[note.version.noteId] ?: note).links)
        val next = index.updated(changed.values + own, emptySet())
        val after = LinkIndex(next, files)
        return index.query().all { source ->
            val now = checkNotNull(next.get(source.version.noteId))
            source.links.indices.all { i ->
                val file = before.resolve(source.links[i], source.path).found
                file == null || LinkPlace(source.version, i) in plan.open || after.resolve(now.links[i], now.path).found?.id == file.id
            }
        }
    }
}

/** Links that lead to one file now and did not before. Those of a note that somebody else has changed since are not among them. */
internal fun newlyFound(old: KnowledgeIndex, now: KnowledgeIndex, files: List<FileRef>): Set<LinkPlace> {
    val before = LinkIndex(old, files)
    val after = LinkIndex(now, files)
    return buildSet {
        for (note in now.query()) {
            val source = old.get(note.version.noteId) ?: continue
            for ((i, link) in note.links.withIndex()) {
                val same = source.links.getOrNull(i) == link && before.resolve(link, source.path).found == null
                if (same && after.resolve(link, note.path).found != null) add(LinkPlace(note.version, i))
            }
        }
    }
}

internal fun KnowledgeNote.relinked(targets: Map<Int, String>) =
    copy(links = links.mapIndexed { i, link -> targets[i]?.let { link.copy(target = it) } ?: link })
