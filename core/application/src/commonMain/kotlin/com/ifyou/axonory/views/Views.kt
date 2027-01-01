package com.ifyou.axonory.views

import com.ifyou.axonory.knowledge.KnowledgeIndex
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.knowledge.ProjectKey
import com.ifyou.axonory.knowledge.TaskSnapshot
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.knowledge.cards
import com.ifyou.axonory.knowledge.projectKey
import com.ifyou.axonory.knowledge.projectName
import com.ifyou.axonory.knowledge.projects
import com.ifyou.axonory.knowledge.validProject
import com.ifyou.axonory.search.MatchSource
import com.ifyou.axonory.search.SearchAnswer
import com.ifyou.axonory.search.SearchQuery
import com.ifyou.axonory.search.SearchSnapshot
import com.ifyou.axonory.search.normalizeSearch
import com.ifyou.axonory.search.searchTerms
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.nfc
import com.ifyou.axonory.workflow.AssignProject
import com.ifyou.axonory.workflow.Capture
import com.ifyou.axonory.workflow.ChangePriority
import com.ifyou.axonory.workflow.ChangeStatus
import com.ifyou.axonory.workflow.CreateNote
import com.ifyou.axonory.workflow.CreateProject
import com.ifyou.axonory.workflow.CreateTask
import com.ifyou.axonory.workflow.NoteStore
import com.ifyou.axonory.workflow.Removal
import com.ifyou.axonory.workflow.RemovalOutcome
import com.ifyou.axonory.workflow.RunsCommands
import com.ifyou.axonory.workflow.ThoughtDraft
import com.ifyou.axonory.workflow.TrashList
import com.ifyou.axonory.workflow.Triage
import com.ifyou.axonory.workflow.UndoTriage
import com.ifyou.axonory.workflow.WorkflowCommand
import com.ifyou.axonory.workflow.Workspace
import com.ifyou.axonory.workflow.captureAgain
import kotlin.concurrent.Volatile
import kotlin.native.HiddenFromObjC

class TaskRow(val task: TaskSnapshot) {
    val note get() = task.note
    val change: ChangeStatus get() = ChangeStatus(note.version, if (task.open) TaskStatus.DONE else TaskStatus.OPEN)
}

class InboxRow(note: KnowledgeNote) {
    val expected = note.version
    val text = requireNotNull(note.inboxPreview)

    /** What the entry calls itself. Null when nothing in it can serve as a title. */
    val heading = note.heading

    /** The title that somebody has already given to it. */
    val title = note.title

    /** Triage without a choice keeps the priority that the entry has. */
    val keepsPriority = note.priority != null
}

/** Tasks that are still to be done, and notes. */
class Extent(val open: Int, val notes: Int)

private val byHeading = compareBy<KnowledgeNote>({ it.heading == null }, { it.heading?.lowercase().orEmpty() }, { it.path })
private val byTaskOrder = compareBy<KnowledgeNote>({ it.priority?.ordinal ?: Int.MAX_VALUE }, { it.path })

/** What a deletion of a project touches. Its cards stay unless the user moves them. */
class Impact(val project: String, val tasks: Int, val notes: Int, val targets: List<KnowledgeNote>) {
    val cards = tasks + notes
}

/** What the lists of all projects have in common. Made once for a state of the vault, so another project is only a choice from it. */
internal class Overview private constructor(
    val index: KnowledgeIndex,
    val isEmpty: Boolean,
    val taskCount: Int,
    val noteCount: Int,
    val projectNotes: List<KnowledgeNote>,
    val byName: Map<ProjectKey, List<KnowledgeNote>>,
    val destinations: List<KnowledgeNote>,
    private val pathSet: Lazy<Set<String>>,
    val invalid: List<KnowledgeNote>,
    val projects: List<String>,
    val inbox: List<InboxRow>,
    val tasksByProject: Map<String?, List<KnowledgeNote>>,
    val plain: Map<String?, List<KnowledgeNote>>,
    val loose: List<KnowledgeNote>,
    val openCount: Map<String?, Int>,
) {
    val paths: Set<String> get() = pathSet.value

    constructor(index: KnowledgeIndex) : this(index, index.query())

    private constructor(index: KnowledgeIndex, notes: List<KnowledgeNote>) : this(
        index = index,
        notes = notes,
        projectNotes = notes.filter { it.kind == NoteKind.PROJECT && it.project != null },
        tasks = notes.filter { it.kind == NoteKind.TASK },
    )

    private constructor(
        index: KnowledgeIndex,
        notes: List<KnowledgeNote>,
        projectNotes: List<KnowledgeNote>,
        tasks: List<KnowledgeNote>,
    ) : this(
        index = index,
        notes = notes,
        projectNotes = projectNotes,
        tasks = tasks,
        byName = projectNotes.groupBy { projectKey(requireNotNull(it.project)) },
        plain = notes.filter { it.plain }.groupBy { it.project },
    )

    private constructor(
        index: KnowledgeIndex,
        notes: List<KnowledgeNote>,
        projectNotes: List<KnowledgeNote>,
        tasks: List<KnowledgeNote>,
        byName: Map<ProjectKey, List<KnowledgeNote>>,
        plain: Map<String?, List<KnowledgeNote>>,
    ) : this(
        index = index,
        isEmpty = notes.isEmpty(),
        taskCount = tasks.size,
        noteCount = notes.size - tasks.size - projectNotes.size,
        projectNotes = projectNotes,
        byName = byName,
        destinations = byName.values.mapNotNull { it.singleOrNull() }.filter { validProject(requireNotNull(it.project)) },
        pathSet = lazy { notes.mapTo(mutableSetOf()) { nfc(it.path).lowercase() } },
        invalid = notes.filter { it.issue != null },
        projects = notes.filter { it.inboxPreview == null }.mapNotNull { it.project }.distinct().sorted(),
        inbox = notes.filter { it.type == "note" && it.inboxPreview != null }.map(::InboxRow),
        tasksByProject = tasks.groupBy { it.project },
        plain = plain,
        loose = plain[null].orEmpty().sortedWith(byHeading),
        openCount = tasks.filter { it.status != null && it.status != TaskStatus.DONE }.groupingBy { it.project }.eachCount(),
    )

    private fun canUpdateTask(previous: KnowledgeNote?, current: KnowledgeNote): Boolean {
        if (previous == null || previous.kind != NoteKind.TASK || current.kind != NoteKind.TASK) return false
        if (previous.issue != null || current.issue != null) return false
        if (previous.inboxPreview != null || current.inboxPreview != null) return false
        return previous.project != null && previous.project == current.project && previous.path == current.path
    }

    /** Fast incremental update for in-place status/priority changes of a valid task card. */
    fun updated(nextIndex: KnowledgeIndex, previous: KnowledgeNote?, current: KnowledgeNote): Overview? {
        if (!canUpdateTask(previous, current)) return null
        val prev = requireNotNull(previous)
        val project = requireNotNull(prev.project)
        val id = prev.version.noteId
        val nextProjectTasks = tasksByProject[project].orEmpty().map {
            if (it.version.noteId == id) current else it
        }.sortedWith(byTaskOrder)
        val nextTasksByProject = HashMap(tasksByProject).apply { put(project, nextProjectTasks) }
        val wasOpen = prev.status != null && prev.status != TaskStatus.DONE
        val isOpen = current.status != null && current.status != TaskStatus.DONE
        val delta = (if (isOpen) 1 else 0) - (if (wasOpen) 1 else 0)
        val nextOpenCount = if (delta == 0) {
            openCount
        } else {
            HashMap(openCount).apply {
                val count = (get(project) ?: 0) + delta
                if (count == 0) remove(project) else put(project, count)
            }
        }
        return Overview(
            index = nextIndex,
            isEmpty = isEmpty,
            taskCount = taskCount,
            noteCount = noteCount,
            projectNotes = projectNotes,
            byName = byName,
            destinations = destinations,
            pathSet = pathSet,
            invalid = invalid,
            projects = projects,
            inbox = inbox,
            tasksByProject = nextTasksByProject,
            plain = plain,
            loose = loose,
            openCount = nextOpenCount,
        )
    }
}

class Backlog internal constructor(
    private val all: Overview,
    selected: String?,
    val unread: List<Problem>,
    /** Paths of all folders of the vault but the root. */
    val folders: List<String>,
) {
    constructor(
        index: KnowledgeIndex,
        selected: String?,
        unread: List<Problem> = emptyList(),
        folders: List<String> = emptyList(),
    ) : this(Overview(index), selected, unread, folders)

    private val index get() = all.index

    /** Structured fields from this snapshot. */
    fun note(id: String): KnowledgeNote? = index.get(id)

    /** The indexed files of a few cached folders, as a group rather than per-folder queries. */
    @HiddenFromObjC
    fun folderNotes(folders: Set<String>) = index.folderNotes(folders)

    val projectNotes get() = all.projectNotes
    private val byName get() = all.byName
    val destinations get() = all.destinations

    /** Null for everything but the only description of a project. Deleting one of several leaves the project. */
    fun impact(noteId: String): Impact? {
        val note = index.get(noteId)?.takeIf { it.kind == NoteKind.PROJECT } ?: return null
        val project = note.project?.takeIf { byName[projectKey(it)]?.size == 1 } ?: return null
        val cards = index.cards(project)
        val tasks = cards.count { it.kind == NoteKind.TASK }
        return Impact(project, tasks, cards.size - tasks, destinations.filter { it.version != note.version }.sortedBy { it.project })
    }

    /** The description that a deletion of the project removes. */
    fun description(project: String) = projectNotes.singleOrNull { it.project == project }
    fun hasDescription(name: String) = projectKey(name) in byName
    fun containsPath(path: String) = nfc(path).lowercase() in all.paths

    val taskCount get() = all.taskCount

    /** Tasks of all projects that are still to be done. */
    val openCount get() = all.openCount.entries.sumOf { if (it.key == null) 0 else it.value }

    /** Everything that is neither a project nor a task, also a description without a name. */
    val noteCount get() = all.noteCount

    /** Nothing has been written yet, so the window offers the first step. */
    val blank get() = all.isEmpty && unread.isEmpty()

    /** Notes with a property that must be fixed by hand. */
    val invalid get() = all.invalid

    /** Every name that a description, a task or a note gives. Nothing with a project may drop out of sight. */
    val projects get() = all.projects
    val project = selected?.takeIf { it in projects } ?: projects.firstOrNull()
    val inbox get() = all.inbox

    /** Notes that describe the selected project, whatever the spelling. More than one must be sorted out as files. */
    val descriptions = project?.let { byName[projectKey(it)] }.orEmpty()
    val destination = descriptions.singleOrNull()
        ?.takeIf { it.project == project && index.projectName(it.version) != null }?.version

    /** Why Inbox notes cannot be assigned to the selected project. */
    val obstacle = when {
        destination != null -> null
        descriptions.size > 1 -> Obstacle.SEVERAL_DESCRIPTIONS
        descriptions.isEmpty() -> Obstacle.NO_DESCRIPTION
        descriptions.single().project == project -> Obstacle.BAD_NAME
        else -> Obstacle.OTHER_SPELLING
    }
    val openTasks: List<TaskRow>
    val doneTasks: List<TaskRow>
    val totalTasks: Int get() = openTasks.size + doneTasks.size

    init {
        val open = mutableListOf<TaskRow>()
        val done = mutableListOf<TaskRow>()
        for (note in project?.let { all.tasksByProject[it] }.orEmpty()) {
            val task = note.taskSnapshot ?: continue
            (if (task.open) open else done).add(TaskRow(task))
        }
        openTasks = open
        doneTasks = done
    }

    /** Notes that name no project. They get one only from the user. */
    val loose get() = all.loose
    private val filed = project?.let { all.plain[it] }.orEmpty().sortedWith(byHeading)
    val filedCount = filed.size
    val tags = filed.flatMap { it.tags }.distinct().sorted()

    /** All notes of the selected project in every folder, by what they call themselves. With a tag only the notes that have it. */
    fun filed(tag: String?) = filed.filter { tag == null || tag in it.tags }

    /** The notes of the selected project that lie in this very folder. */
    fun filedIn(folder: String) = filed.filter { it.version.address.folder == folder }
    private val projectFolders by lazy {
        ProjectFolders(folders, projectNotes, destination?.let { index.get(it.noteId) }, filed)
    }

    /** Where a new folder of the selected project is proposed. Null while the project takes no notes. It may not exist yet. */
    val folderRoot get() = projectFolders.root

    /** The folders of the selected project, or those of them that lie in this one. */
    fun folderRows(folder: String?) = projectFolders.rows(folder)
    fun hasFolder(path: String) = projectFolders.has(path)

    /** Whether the selected project would show a new folder with this path while it is empty. */
    fun reaches(path: String) = projectFolders.reaches(path)
    fun extent(project: String) = Extent(all.openCount[project] ?: 0, all.plain[project]?.size ?: 0)
}

enum class Obstacle { NO_DESCRIPTION, SEVERAL_DESCRIPTIONS, OTHER_SPELLING, BAD_NAME }

/** DONE is the only confirmation. */
enum class BoardReply {
    DONE,

    /** Not confirmed. The lists are read again and show what is there. */
    REFUSED,

    /** Not confirmed, yet a note with the key of the thought exists. */
    TAKEN,

    /** Neither the command nor the lists can be trusted, there is no board. */
    UNREAD,

    /** The notes have not been read yet, or not all of them. A check goes on with it. */
    PENDING,
}

class BoardResult(
    val board: Backlog?,
    val reply: BoardReply,
    val status: Status,
    /** The note that keeps the board from loading, when it is known. */
    val problem: Problem? = null,
    val captured: Boolean = false,
    /** Why the vault refused the command, when it is known. */
    val refusal: Problem? = null,
) {
    val confirmed get() = reply == BoardReply.DONE
    val pending get() = reply == BoardReply.PENDING
}

/** The board is read again after every attempt, so it is current even after a refusal. */
class Removed(val done: Boolean, val outcome: RemovalOutcome, val result: BoardResult)

/** One instance per open vault. Show without a command looks for edits from outside in all files, as does check.
 * Everything else knows only what the app itself has changed, which hardly takes longer in a large vault. */
@RunsCommands
@HiddenFromObjC
class BoardController(private val store: NoteStore) {
    private val workspace = Workspace(store)

    // A retry from either shell keeps the same UUID until confirmation.
    // The window writes requested/acknowledgedId while the worker writes confirmed/capturedOnWorker/restoredDraft.
    @Volatile private var requested: Capture? = null

    @Volatile private var acknowledgedId: String? = null

    @Volatile private var confirmed: String? = null

    @Volatile private var capturedOnWorker: Capture? = null

    @Volatile private var restoredDraft: Capture? = null
    fun capture(text: String): Capture {
        acknowledgedId = capturedOnWorker?.noteId
        val active = (requested ?: restoredDraft)?.takeIf { it.noteId != confirmed }
        return captureAgain(store.identity, text, active).also { requested = it }
    }

    fun acknowledgeCapture(noteId: String) {
        acknowledgedId = noteId
    }

    /** The last state of the vault that the window has seen. Used on the worker only. */
    private var overview: Overview? = null
    private fun board(index: KnowledgeIndex, project: String?): Backlog {
        val current = overview
        val change = workspace.lastChange
        workspace.lastChange = null
        val all = when {
            current != null && current.index === index -> current

            current != null && change != null && current.index === change.from ->
                current.updated(index, change.previous, change.current) ?: Overview(index)

            else -> Overview(index)
        }.also { overview = it }
        return Backlog(all, project, workspace.skipped, workspace.folders())
    }

    private val pathfinder = Pathfinder { store.attachments().orEmpty() }

    /** Where the links in the text of this note lead, as the board that the window has just got knows it. */
    fun ways(text: String, path: String): LinkWays =
        (overview?.index ?: workspace.index)?.let { pathfinder.ways(it, text, path) } ?: LinkWays()

    fun trash(): TrashList = workspace.trash()

    /** Cached pre-normalized search metadata for the latest [KnowledgeIndex]. Used on the worker only. */
    private var searchSnapshot: SearchSnapshot? = null

    /** Searches the current index and derived body index without triggering a full vault scan. */
    fun search(
        query: SearchQuery,
        recentIds: List<String> = emptyList(),
        currentProject: String? = null,
        isCurrent: () -> Boolean = { true },
    ): SearchAnswer {
        if (workspace.unread() || workspace.refresh() != Status.OK) {
            return SearchAnswer(emptyList(), 0, partial = true, indexed = 0, count = 0)
        }
        val index = workspace.index ?: return SearchAnswer(emptyList(), 0, partial = true, indexed = 0, count = 0)
        val snapshot = searchSnapshot?.takeIf { it.index === index } ?: SearchSnapshot(index).also { searchSnapshot = it }
        val terms = searchTerms(query.text)
        val phrase = normalizeSearch(query.text).trim()
        val preliminary = snapshot.search(
            query = query,
            matchBodies = { qTerms, partial -> store.matchBodies(qTerms, partial) },
            snippets = emptyMap(),
            recentIds = recentIds,
            currentProject = currentProject,
        )
        fun containsPhrase(snippet: String) = phrase in normalizeSearch(snippet)

        val bodyIds = preliminary.hits.asSequence()
            .filter { it.source == MatchSource.BODY && it.snippet?.let(::containsPhrase) != true }
            .map { it.version.noteId }
            .take(25)
            .toList()
        if (bodyIds.isEmpty()) return preliminary
        val snippets = store.bodySnippets(bodyIds, terms, phrase, isCurrent)
        if (snippets.isEmpty()) return preliminary
        return preliminary.copy(
            hits = preliminary.hits.map { hit ->
                val snippet = snippets[hit.version.noteId] ?: return@map hit
                // Keep a useful lead unless the body supplies the exact phrase.
                if (hit.snippet == null || containsPhrase(snippet)) hit.copy(snippet = snippet) else hit
            },
        )
    }

    /** Incrementally fills the derived body search index in cancellable chunks. */
    fun indexSearch(watch: (done: Int, total: Int) -> Boolean): Boolean = store.indexBodies(watch)

    /** Project names for the current index without allocating a full [Backlog]. */
    fun projects(): List<String> {
        val index = workspace.index ?: return overview?.projects.orEmpty()
        return overview?.takeIf { it.index === index }?.projects
            ?: index.query().filter { it.inboxPreview == null }.mapNotNull { it.project }.distinct().sorted()
    }

    /** Current indexed note for [noteId], without re-reading files or allocating a [Backlog]. */
    fun note(noteId: String): KnowledgeNote? = workspace.index?.get(noteId)

    /** Refreshes the workspace and returns the note only if its current file version is still held on disk. */
    fun verify(noteId: String): KnowledgeNote? {
        if (workspace.refresh() != Status.OK) return null
        val note = workspace.index?.get(noteId) ?: return null
        return note.takeIf { store.holds(it.version) }
    }

    /** Notes with unsaved text, by their ids. Null when it cannot be told. */
    fun drafts(): Set<String>? = store.drafts()

    fun thoughtDraft(): ThoughtDraft? {
        val draft = store.thoughtDraft() ?: return null
        if (draft.noteId != null) {
            restoredDraft = Capture(store.identity, draft.text, draft.noteId)
        }
        return draft
    }

    fun keepThoughtDraft(text: String?): Boolean {
        val value = text?.takeIf { it.isNotBlank() }
        val lastCaptured = capturedOnWorker
        val unacknowledged = value != null && lastCaptured?.text == value
        if (unacknowledged && lastCaptured.noteId != acknowledgedId) return store.keepThoughtDraft(null)
        val active = (requested ?: restoredDraft)?.takeIf { it.noteId != confirmed && it.text == value }
        return store.keepThoughtDraft(value?.let { ThoughtDraft(it, active?.noteId) })
    }

    fun keepThoughtDraft(command: Capture): Boolean = store.keepThoughtDraft(ThoughtDraft(command.text, command.noteId))

    fun remove(project: String?, command: Removal): Removed {
        val result = workspace.execute(command)
        return Removed(result.status == Status.OK, result.outcome, glance(project))
    }

    /** The lists without a look at the files, so a check has to follow for edits from outside.
     * Pending when the notes were never read on this device. */
    fun glance(project: String?): BoardResult = if (workspace.unread()) {
        BoardResult(null, BoardReply.PENDING, Status.OK)
    } else {
        read(project, workspace.refresh())
    }

    /** Reads what has changed outside, or everything that was never read. Null when the lists stay as they are.
     * Pending when watch has stopped it. */
    fun check(project: String?, watch: (done: Int, total: Int) -> Boolean): BoardResult? {
        val before = if (workspace.unread()) null else workspace.index
        val skipped = workspace.skipped
        val folders = workspace.folders()
        val status = workspace.rebuild(watch)
        val index = workspace.index
        return when {
            workspace.stopped -> BoardResult(null, BoardReply.PENDING, status)

            status == Status.OK && before != null && checkNotNull(index).same(before) && workspace.skipped == skipped &&
                workspace.folders() == folders -> null

            else -> read(project, status)
        }
    }

    private fun read(project: String?, status: Status) = if (status != Status.OK) {
        BoardResult(null, BoardReply.UNREAD, status, workspace.problem)
    } else {
        BoardResult(board(checkNotNull(workspace.index), project), BoardReply.DONE, status)
    }

    private fun runCommand(change: WorkflowCommand?): Status = when (change) {
        null -> workspace.rebuild()

        is ChangeStatus -> workspace.execute(change).status

        is ChangePriority -> workspace.execute(change).status

        is AssignProject -> workspace.execute(change).status

        is CreateProject -> workspace.execute(change).status

        is Capture -> workspace.execute(change).status

        // Keyboards append a space after a suggestion. The command itself accepts trimmed titles only.
        is Triage -> workspace.execute(change.copy(title = change.title.trim())).status

        is UndoTriage -> workspace.execute(change).status

        is CreateTask -> workspace.execute(change).status

        is CreateNote -> workspace.execute(change).status
    }

    fun show(project: String?, change: WorkflowCommand?): BoardResult {
        val status = runCommand(change)
        val refusal = workspace.problem.takeIf { status != Status.OK && change != null }
        // A first reading takes long, and here nobody could stop it.
        val refreshed = status != Status.OK && change != null && !workspace.unread() && workspace.rebuild() == Status.OK
        if (status != Status.OK && !refreshed) {
            return BoardResult(null, BoardReply.UNREAD, status, workspace.problem?.takeIf { change == null })
        }
        val captured = change is Capture && status == Status.OK
        if (captured) {
            confirmed = change.noteId
            capturedOnWorker = change
        }
        // The command is confirmed, but its file could not be read again.
        val index = workspace.index ?: return BoardResult(null, BoardReply.DONE, status, workspace.problem, captured)
        val reply = when {
            !refreshed -> BoardReply.DONE
            change is Capture && index.get(change.noteId) != null -> BoardReply.TAKEN
            else -> BoardReply.REFUSED
        }
        return BoardResult(board(index, project), reply, status, captured = captured, refusal = refusal)
    }
}
