package com.ifyou.axonory.workflow

import com.ifyou.axonory.knowledge.KnowledgeIndex
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.cards
import com.ifyou.axonory.knowledge.knowledgeIndex
import com.ifyou.axonory.knowledge.projectName
import com.ifyou.axonory.knowledge.projects
import com.ifyou.axonory.knowledge.validLabel
import com.ifyou.axonory.knowledge.validProject
import com.ifyou.axonory.vault.DocumentId
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import kotlin.native.HiddenFromObjC

/** Confined with its store to one serial worker. Hand immutable projections to the UI. */
@RunsCommands
@HiddenFromObjC
class Workspace(private val store: NoteStore) {
    var index: KnowledgeIndex? = null
        private set
    var problem: Problem? = null
        private set

    /** Notes that the last scan could not read while the rest of the vault stayed usable. */
    var skipped = emptyList<Problem>()
        private set

    /** The last scan was stopped. It has changed nothing here. */
    var stopped = false
        private set

    /** The last single-note change applied by finish(), bound to its predecessor index for safe incremental views. */
    internal class SingleChange(val from: KnowledgeIndex, val previous: KnowledgeNote?, val current: KnowledgeNote)
    internal var lastChange: SingleChange? = null

    fun rebuild(watch: ((done: Int, total: Int) -> Boolean)? = null): Status {
        val notes = mutableListOf<KnowledgeNote>()
        val result = store.scan(watch) { notes += it }
        stopped = result.problem?.reason == Reason.STOPPED
        if (stopped) return result.status
        begun = true
        lastChange = null
        index = if (result.status == Status.OK) knowledgeIndex(notes) else null
        problem = result.problem
        skipped = result.skipped
        return result.status
    }

    /** As of the last reading. */
    fun folders(): List<String> = store.folders().orEmpty()

    private val currentIndex get() = checkNotNull(index)
    private var begun = false

    /** Nobody has read the notes yet, and there is nothing to recall them from. Only a scan helps, which may take long. */
    fun unread(): Boolean {
        if (begun) return false
        val notes = mutableListOf<KnowledgeNote>()
        if (!store.recall { notes += it }) return true
        begun = true
        lastChange = null
        index = knowledgeIndex(notes)
        return false
    }

    /** The index with everything that the store itself has changed, by any way. Edits from outside are met by the store:
     * it compares every note that a command touches, and the next scan shows the others. */
    fun refresh(): Status {
        val snapshot = index ?: if (begun || unread()) return rebuild() else currentIndex
        val changed = mutableListOf<KnowledgeNote>()
        val gone = mutableSetOf<String>()
        val result = store.update({ changed += it }, { gone += it })
        if (result.status != Status.OK) return rebuild()
        lastChange = null
        index = snapshot.updated(changed, gone)
        skipped = result.skipped
        return Status.OK
    }

    /** Before a command that refers to a project. Whatever looks outdated is read again. */
    private fun prepare(project: Version? = null, note: Version? = null): Status {
        val status = refresh()
        if (status != Status.OK) return status
        val known = (project == null || (resolve(project) != null && store.holds(project))) &&
            (note == null || currentIndex.get(note.noteId)?.version == note)
        return if (known) status else rebuild()
    }

    // The name of a new project must be free among all notes, also those that were edited outside a moment ago.
    fun execute(command: CreateProject): WriteResult {
        val name = command.name
        if (!validProject(name)) return WriteResult(Status.FAILED)
        val status = rebuild()
        if (status != Status.OK) return WriteResult(status)
        if (currentIndex.projects(name).isNotEmpty()) return WriteResult(Status.CONFLICT)
        return create(command.destination, command.noteId, NewNote.Project(name))
    }

    fun execute(command: CreateTask): WriteResult {
        if (!validLabel(command.title)) return WriteResult(Status.FAILED)
        val status = prepare(command.project)
        if (status != Status.OK) return WriteResult(status)
        val project = resolve(command.project) ?: return WriteResult(Status.CONFLICT)
        return create(command.destination, command.noteId, NewNote.Task(command.title, project, command.priority))
    }

    fun execute(command: CreateNote): WriteResult {
        if (!validLabel(command.title)) return WriteResult(Status.FAILED)
        val status = prepare(command.project)
        if (status != Status.OK) return WriteResult(status)
        val project = resolve(command.project) ?: return WriteResult(Status.CONFLICT)
        return create(command.destination, command.noteId, NewNote.Filed(command.title, project))
    }

    fun execute(command: Capture): WriteResult {
        if (command.vaultId != store.identity) return WriteResult(Status.CONFLICT)
        if (command.text.isBlank()) return WriteResult(Status.FAILED)
        val address = Paths.document(store.identity, "Inbox-${command.noteId}.md") ?: return WriteResult(Status.FAILED)
        // A thought refers to no other note, so it does not wait until all of them are read.
        val status = if (unread()) Status.OK else prepare()
        if (status != Status.OK) return WriteResult(status)
        return create(address, command.noteId, NewNote.Thought(command.text))
    }

    private fun KnowledgeNote.canTriage(): Boolean {
        val hasInvalidProp = properties.values.any { it == Property.Invalid }
        val badPriority = property("priority") != Property.Missing && priority == null
        val badProject = property("project") != Property.Missing && project == null
        val badTitle = property("title") != Property.Missing && title == null
        return inboxPreview != null && !hasInvalidProp && !badPriority && !badProject && !badTitle
    }

    fun execute(command: Triage): WriteResult {
        val task = command.kind == Classification.TASK
        if (!validLabel(command.title) || (!task && command.priority != null)) return WriteResult(Status.FAILED)
        val status = prepare(command.project, command.expected)
        if (status != Status.OK) return WriteResult(status)
        val project = resolve(command.project) ?: return WriteResult(Status.CONFLICT)
        val note = currentIndex.get(command.expected.noteId)
        if (note?.version != command.expected) return WriteResult(Status.CONFLICT)
        if (!note.canTriage()) return WriteResult(Status.FAILED)

        val changes = buildMap {
            if (task) put(NoteField.TYPE, "task")
            put(NoteField.STATUS, if (task) "open" else "filed")
            put(NoteField.PROJECT, project)
            put(NoteField.TITLE, command.title)
            command.priority?.let { put(NoteField.PRIORITY, it.token) }
        }
        val path = command.path?.takeIf { it != note.path } ?: return replace(note, changes)
        if (!validPath(path) || !store.accepts(note, changes)) return WriteResult(Status.FAILED)
        // The name goes first. Whatever stops the command after it, the thought is still in the Inbox and can be sent again.
        val moved = store.move(note.version, path)
        val renamed = moved.note
        if (moved.status != Status.OK || renamed == null) return finish(moved)
        return replace(renamed, changes)
    }

    fun execute(command: UndoTriage): WriteResult {
        // The note already had this name, so the stricter rules for new names do not apply.
        if (Paths.document(store.identity, command.path) == null) return WriteResult(Status.FAILED)
        val status = prepare(note = command.expected)
        if (status != Status.OK) return WriteResult(status)
        val note = currentIndex.get(command.expected.noteId)
        if (note?.version != command.expected) return WriteResult(Status.CONFLICT)
        // The text goes first. A refusal leaves the filed note as it was, and the same command can be sent again.
        val result = finish(store.unfile(note.version, command.path))
        val saved = result.saved ?: return result
        if (saved.address.path == command.path) return result
        val moved = finish(store.move(saved, command.path))
        if (moved.status == Status.OK) return moved
        // The thought is back in the Inbox, only its file has kept the later name.
        val _ = rebuild()
        return WriteResult(Status.OK, index?.get(saved.noteId)?.version ?: saved)
    }

    /** What a rename or a move to another folder would write, so that every link still leads where it leads now. Nothing changes yet. */
    fun plan(expected: Version, path: String): RenamePreview {
        val status = rebuild()
        if (status != Status.OK) return RenamePreview(status, problem = problem)
        unknownLinks()?.let { return RenamePreview(Status.FAILED, problem = it) }
        val note = currentIndex.get(expected.noteId)?.takeIf { it.version == expected } ?: return RenamePreview(Status.CONFLICT)
        val to = Paths.document(store.identity, path)?.takeIf { validPath(path) } ?: return RenamePreview(Status.FAILED)
        val free = store.vacant(expected, path)
        if (free.status != Status.OK) return RenamePreview(free.status, problem = free.problem)
        val files = store.attachments() ?: return RenamePreview(Status.FAILED)
        return RenameCheck(currentIndex, files, note, to).plan()
    }

    /** Carries out exactly this plan, or refuses it before the first write when the vault is not the one that it was made for.
     * The links go first and the name last: if the work stops in between, the same rename can be planned again and does the rest. */
    fun execute(plan: RenamePlan): RenameResult {
        refusal(plan)?.let { return it }
        val done = mutableListOf<Relink>()
        var note = plan.note
        val before = currentIndex
        fun undo(): RenamePlan? {
            if (done.isEmpty() && note.address == plan.note.address) return null
            val links = done.map { if (it.note.noteId == note.noteId) it.copy(note = note) else it }
            // There is no index when the vault has become unreadable on the way.
            val open = index?.let { newlyFound(before, it, store.attachments().orEmpty()) }.orEmpty()
            return RenamePlan(note, plan.note.address.path, links, open)
        }

        for (step in plan.links.sortedBy { it.note.noteId == note.noteId }) {
            val source = checkNotNull(index?.get(step.note.noteId))
            val result = finish(store.relink(source, step.targets))
            val why = problem
            val links = source.relinked(step.targets).links
            val saved = settled(result, step.note.noteId) { it.links == links }
                ?: return RenameResult(result.status, undo = undo(), problem = why)
            done += Relink(saved, step.targets.mapValues { source.links[it.key].target })
            if (saved.noteId == note.noteId) note = saved
        }
        if (plan.path != note.address.path) {
            val result = finish(store.move(note, plan.path))
            val why = problem
            note = settled(result, note.noteId) { it.path == plan.path }
                ?: return RenameResult(result.status, undo = undo(), problem = why)
        }
        return RenameResult(Status.OK, note, undo())
    }

    /** An unconfirmed write may still be there. Only the notes themselves can tell. */
    private fun settled(result: WriteResult, noteId: String, fits: (KnowledgeNote) -> Boolean): Version? =
        result.saved ?: if (rebuild() == Status.OK) index?.get(noteId)?.takeIf(fits)?.version else null

    /** A note that cannot be read may have links to anything. One that is gone has none. */
    private fun unknownLinks() = skipped.find { it.reason == Reason.FILE_UNREADABLE }

    private fun refusal(plan: RenamePlan): RenameResult? {
        val status = rebuild()
        if (status != Status.OK) return RenameResult(status, problem = problem)
        unknownLinks()?.let { return RenameResult(Status.FAILED, problem = it) }
        val touched = plan.links.map { it.note } + plan.note
        val note = currentIndex.get(plan.note.noteId)
        if (note == null || touched.any { currentIndex.get(it.noteId)?.version != it }) return RenameResult(Status.CONFLICT)
        val drafts = store.drafts()
        val files = store.attachments()
        // The note may have had this name before, so the stricter rules for new names do not apply.
        val to = Paths.document(store.identity, plan.path)
        if (drafts == null || files == null || to == null) return RenameResult(Status.FAILED)
        touched.find { it.noteId in drafts }?.let {
            return RenameResult(Status.CONFLICT, problem = Problem(it.address.path, Reason.HAS_DRAFT))
        }
        val free = if (plan.path == note.path) null else store.vacant(plan.note, plan.path)
        if (free != null && free.status != Status.OK) return RenameResult(free.status, problem = free.problem)
        val sound = RenameCheck(currentIndex, files, note, to).keeps(plan) && touched.all(store::holds)
        return if (sound) null else RenameResult(Status.CONFLICT)
    }

    private fun validPath(path: String) = Paths.document(store.identity, path)?.let { validLabel(it.name.dropLast(3)) } == true

    fun execute(command: Removal): RemovalResult = when (command) {
        is Delete -> delete(command)

        is Restore -> restore(command)

        is Purge -> store.purge(command.expected).let {
            if (it.status == Status.OK) {
                RemovalResult(Status.OK, RemovalOutcome.Purged)
            } else {
                RemovalResult(it.status, RemovalOutcome.NotPurged(it.problem))
            }
        }
    }

    private fun delete(command: Delete): RemovalResult {
        val moved = command.target?.let { target ->
            val status = rebuild()
            if (status != Status.OK) return RemovalResult(status, RemovalOutcome.CardsUnread)
            // A project that is gone was deleted by this very command, or the vault will refuse.
            val listed = currentIndex.get(command.expected.noteId) ?: return@let null
            val project = listed.takeIf { it.version == command.expected && it.kind == NoteKind.PROJECT }
            val destination = resolve(target)
            val name = project?.project
            if (name == null || destination == null || destination == name) {
                return RemovalResult(Status.CONFLICT, RemovalOutcome.ProjectChanged)
            }
            val cards = currentIndex.cards(name)
            for ((done, card) in cards.withIndex()) {
                val result = replace(card, mapOf(NoteField.PROJECT to destination))
                if (result.status != Status.OK) {
                    return RemovalResult(
                        result.status,
                        RemovalOutcome.CardNotMoved(card.path, done, cards.size),
                    )
                }
            }
            if (cards.isEmpty()) null else Moved(destination, cards.size)
        }
        val result = store.delete(command.expected)
        if (result.status != Status.OK) {
            index = null
            lastChange = null
        } else if (begun) {
            index = index?.updated(emptyList(), setOf(command.expected.noteId))
            lastChange = null
        }
        return if (result.status == Status.OK) {
            RemovalResult(Status.OK, RemovalOutcome.Deleted(moved))
        } else {
            RemovalResult(result.status, RemovalOutcome.NotDeleted(result.problem, moved))
        }
    }

    /** Reads the vault only, the index stays as it is. */
    fun trash(): TrashList {
        val items = mutableListOf<Trashed>()
        val result = store.trash { version, removed, note -> items += Trashed(version, removed, note) }
        return TrashList(items.takeIf { result.status == Status.OK })
    }

    private fun restore(command: Restore): RemovalResult {
        // Whether the note describes a project is known only from the trash.
        val items = trash().items ?: return RemovalResult(Status.FAILED, RemovalOutcome.NamesUnread)
        val project = items.find { it.version == command.expected }?.project
        val status = if (project == null) {
            Status.OK
        } else {
            rebuild()
        }
        if (status != Status.OK) return RemovalResult(status, RemovalOutcome.NamesUnread)
        if (project != null && currentIndex.projects(project).isNotEmpty()) {
            return RemovalResult(Status.CONFLICT, RemovalOutcome.ProjectExists(project))
        }
        val result = store.restore(command.expected)
        if (result.status != Status.OK) {
            index = null
            lastChange = null
        } else if (begun) {
            refresh()
        }
        val path = result.note?.path
        if (result.status != Status.OK || path == null) {
            return RemovalResult(
                result.status.takeIf { it != Status.OK } ?: Status.FAILED,
                RemovalOutcome.NotRestored(result.problem, command.expected.address.folder),
            )
        }
        return RemovalResult(Status.OK, RemovalOutcome.Restored(path, path != command.expected.address.path))
    }

    private fun resolve(version: Version) = currentIndex.projectName(version)

    private fun create(id: DocumentId, noteId: String, content: NewNote): WriteResult {
        if (id.vault != store.identity) return WriteResult(Status.CONFLICT)
        if (!validLabel(id.name.dropLast(3))) return WriteResult(Status.FAILED)
        return finish(store.create(noteId, id.path, content))
    }

    fun execute(command: AssignProject): WriteResult {
        val status = prepare(command.project, command.expected)
        if (status != Status.OK) return WriteResult(status)
        val target = resolve(command.project) ?: return WriteResult(Status.CONFLICT)
        return edit(command.expected, NoteField.PROJECT, target)
    }

    private fun ensureKnown(expected: Version): Status =
        if (index?.get(expected.noteId)?.version == expected) Status.OK else prepare(note = expected)

    fun execute(command: ChangePriority): WriteResult {
        val status = ensureKnown(command.expected)
        if (status != Status.OK) return WriteResult(status)
        val note = index?.get(command.expected.noteId)
        if (note?.version == command.expected && note.priority == command.target) return WriteResult(Status.FAILED)
        return edit(command.expected, NoteField.PRIORITY, command.target?.token)
    }

    fun execute(command: ChangeStatus): StatusChangeResult {
        val status = ensureKnown(command.expected)
        if (status != Status.OK) return StatusChangeResult(status)
        val previous = index?.get(command.expected.noteId)?.status
        val result = edit(command.expected, NoteField.STATUS, command.target.token)
        return StatusChangeResult(result.status, result.saved?.let { StatusChanged(command, checkNotNull(previous), it) })
    }

    private fun KnowledgeNote.canEdit(field: NoteField, target: String?): Boolean {
        val fits = taskSnapshot != null || (field == NoteField.PROJECT && assignable)
        val unchanged = property(field.key) == (target?.let { Property.Scalar(it) } ?: Property.Missing)
        val badPriority = field == NoteField.PRIORITY && priority == null && property(field.key) != Property.Missing
        val badProject = field == NoteField.PROJECT && oddProject
        return fits && !unchanged && !badPriority && !badProject
    }

    private fun edit(expected: Version, field: NoteField, target: String?): WriteResult {
        val snapshot = index ?: return WriteResult(Status.FAILED)
        val note = snapshot.get(expected.noteId)
        if (note?.version != expected) return WriteResult(Status.CONFLICT)
        if (!note.canEdit(field, target)) return WriteResult(Status.FAILED)

        return replace(note, mapOf(field to target))
    }

    private fun replace(note: KnowledgeNote, changes: Map<NoteField, String?>) = finish(store.change(note, changes))

    private fun finish(result: Written): WriteResult {
        val note = result.note
        if (result.status != Status.OK || note == null) {
            // Publication may have stopped halfway, so nothing read before counts any more.
            index = null
            lastChange = null
            problem = result.problem
            return WriteResult(if (result.status == Status.OK) Status.FAILED else result.status)
        }
        // The write is confirmed, whether or not the lists can follow it.
        val current = index
        val prev = current?.get(note.version.noteId)
        if (begun && current != null && prev != null) {
            index = current.updated(listOf(note), emptySet())
            lastChange = SingleChange(current, prev, note)
        } else if (begun) {
            refresh()
        }
        return WriteResult(Status.OK, note.version)
    }
}
