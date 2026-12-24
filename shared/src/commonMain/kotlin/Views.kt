package com.ifyou.axonory.views

import com.ifyou.axonory.vault.nfc
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.WorkingVault
import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.workflow.*

class TaskRow(note: KnowledgeNote) {
    val label = listOfNotNull(note.priority?.token, note.title, note.path).joinToString(" · ")
    val change = ChangeStatus(note.version, if (note.status == TaskStatus.DONE) TaskStatus.OPEN else TaskStatus.DONE)
}

class InboxRow(note: KnowledgeNote) {
    val expected = note.version
    val text = requireNotNull(note.inboxPreview)
}

/** What a deletion of a project touches. Its cards stay unless the user moves them. */
class Impact(val project: String, val tasks: Int, val notes: Int, val targets: List<KnowledgeNote>) {
    val cards = tasks + notes
    /** Counters read well after a colon whatever the number is. */
    val summary = "В корзину переместится только описание проекта. Связанные задачи: $tasks, заметки: $notes. Они не удаляются" +
        if (targets.isEmpty()) " и останутся в проекте без описания." else ", выберите, что с ними сделать."
}

class Backlog(private val index: KnowledgeIndex, selected: String?, unread: List<Problem> = emptyList()) {
    /** Structured fields from this snapshot. Clients must not parse TaskRow.label. */
    fun note(id: String): KnowledgeNote? = index.get(id)

    private val notes = index.query()
    val projectNotes = notes.filter { it.type == "project" && it.project != null }
    private val byName = projectNotes.groupBy { projectKey(requireNotNull(it.project)) }
    val destinations = byName.values.mapNotNull { it.singleOrNull() }
        .filter { validProject(requireNotNull(it.project)) }
    /** Null for everything but the only description of a project. Deleting one of several leaves the project. */
    fun impact(noteId: String): Impact? {
        val note = index.get(noteId)?.takeIf { it.type == "project" } ?: return null
        val project = note.project?.takeIf { byName[projectKey(it)]?.size == 1 } ?: return null
        val cards = index.cards(project)
        val tasks = cards.count { it.type == "task" }
        return Impact(project, tasks, cards.size - tasks, destinations.filter { it.version != note.version }.sortedBy { it.project })
    }
    /** The description that a deletion of the project removes. */
    fun description(project: String) = projectNotes.singleOrNull { it.project == project }
    fun hasDescription(name: String) = projectKey(name) in byName
    private val paths by lazy { notes.mapTo(mutableSetOf()) { nfc(it.path).lowercase() } }
    fun containsPath(path: String) = nfc(path).lowercase() in paths

    /** What was found, for the user who opens a vault again. */
    val summary = "Проекты: ${projectNotes.size} · задачи: ${notes.count { it.type == "task" }} · " +
        "записи и заметки: ${notes.count { it.type != "task" && it.type != "project" }}"
    /** Nothing has been written yet, so the window offers the first step. */
    val blank = notes.isEmpty() && unread.isEmpty()

    val problems = unread.map { it.toString() } + notes.mapNotNull { note -> note.issue?.let { "${note.path} · $it" } }
    val projects = notes.filter { it.type == "task" || it.type == "project" }.mapNotNull { it.project }.distinct().sorted()
    val project = selected?.takeIf { it in projects } ?: projects.firstOrNull()
    val inbox = index.query(NoteQuery(type = "note")).filter { it.inboxPreview != null }.map(::InboxRow)
    private val descriptions = project?.let { byName[projectKey(it)] }.orEmpty()
    val destination = descriptions.singleOrNull()
        ?.takeIf { it.project == project && index.projectName(it.version) != null }?.version
    /** Why Inbox notes cannot be assigned to the selected project. */
    val destinationHint = when {
        destination != null -> null
        descriptions.size > 1 -> "У проекта несколько описаний: ${descriptions.joinToString { it.path }}. Оставьте одно."
        descriptions.isNotEmpty() && descriptions.none { it.project == project } ->
            "Имя совпадает с другим описанием: ${descriptions.first().path}. Проверьте свойство project."
        descriptions.any { it.project == project } ->
            "Имя проекта не подходит для разбора. Уберите / и \\, пробелы по краям и лишнюю длину."
        else -> "Создайте или выберите проект с описанием для разбора"
    }
    private val tasks = if (project == null) emptyList() else index.query(NoteQuery(project, "task"))
    val openTasks = tasks.filter { it.status != null && it.status != TaskStatus.DONE }.map(::TaskRow)
    val doneTasks = tasks.filter { it.status == TaskStatus.DONE }.map(::TaskRow)
}

class BoardAction(val label: String, val command: WorkflowCommand, val project: String)
class BoardResult(
    val board: Backlog?, val message: String, val actions: List<BoardAction> = emptyList(),
    val captured: Boolean = false,
    /** The note that keeps the board from loading, when it is known. */
    val problem: Problem? = null
)

/** Fixed demo inputs. Each button publishes at most one Markdown document. */
private fun demoActions(vault: String, index: KnowledgeIndex, board: Backlog) = buildList {
    fun destination(path: String) = checkNotNull(Paths.document(vault, path))
    val notes = index.query()
    for (name in listOf("Озеро", "Река")) {
        val projects = index.query(NoteQuery(name, "project"))
        if (projects.isEmpty()) {
            add(BoardAction("Создать проект $name", CreateProject(destination("$name.md"), name), name))
            continue
        }
        val project = projects.singleOrNull() ?: continue
        if (board.project != name) continue
        for ((title, priority) in listOf("Взять карту" to Priority.LOW, "Собрать рюкзак" to Priority.MEDIUM)) {
            val path = "$name — $title.md"
            val task = notes.singleOrNull { it.path == path }
            if (task == null) {
                if (notes.any { it.type == "task" && it.project == name && it.title == title }) continue
                add(BoardAction("Создать · $title", CreateTask(destination(path), project.version, title, priority), name))
            } else if (task.type == "task" && task.project == name && task.title == title &&
                task.issue == null && task.priority != Priority.HIGH) {
                add(BoardAction("P1 · $title", ChangePriority(task.version, Priority.HIGH), name))
            }
        }
    }
}

/** The board is read again after every attempt, so it is current even when the message reports a refusal. */
class Removed(val done: Boolean, val message: String, val result: BoardResult)

/** One instance per managed browser. Re-entering the board always scans committed files. */
class BoardController(private val vault: WorkingVault) {
    private val workspace = Workspace(vault)

    // A retry from either shell keeps the same UUID until confirmation.
    private var pending: Capture? = null
    fun capture(text: String): Capture =
        pending?.takeIf { it.text == text } ?: Capture(vault.identity, text).also { pending = it }

    fun trash(): TrashList = workspace.trash()

    fun remove(project: String?, command: Removal): Removed {
        val result = workspace.execute(command)
        return Removed(result.status == Status.OK, result.message, show(project, null))
    }

    fun show(project: String?, change: WorkflowCommand?): BoardResult {
        val status = when (change) {
            null -> workspace.rebuild()
            is ChangeStatus -> workspace.execute(change).status
            is ChangePriority -> workspace.execute(change).status
            is AssignProject -> workspace.execute(change).status
            is CreateProject -> workspace.execute(change).status
            is Capture -> workspace.execute(change).status
            // Keyboards append a space after a suggestion. The command itself accepts trimmed titles only.
            is Triage -> workspace.execute(change.copy(title = change.title.trim())).status
            is CreateTask -> workspace.execute(change).status
        }
        val inboxCommand = change is Capture || change is Triage
        val refreshed = status != Status.OK && inboxCommand && workspace.rebuild() == Status.OK
        if (status != Status.OK && !refreshed) {
            val problem = workspace.problem?.takeIf { change == null }
            if (problem != null) return BoardResult(null, "Бэклог недоступен. $problem. Откройте эту заметку и выберите версию.", problem = problem)
            return BoardResult(null, "Бэклог недоступен ($status). Проверьте файл, ревизию и черновик. Откройте бэклог снова.")
        }
        val index = checkNotNull(workspace.index)
        val board = Backlog(index, project, workspace.skipped)
        val captured = change is Capture && status == Status.OK
        if (captured && pending == change) pending = null
        val message = when {
            !refreshed -> ""
            change is Capture && index.get(change.noteId) != null ->
                "Нет подтверждения ($status). UUID уже занят. Проверьте Inbox и файлы. Другой текст создаст новую запись."
            else -> "Нет подтверждения ($status). Список перечитан. Проверьте поля, ревизию и черновик."
        }
        return BoardResult(board, message, demoActions(vault.identity, index, board), captured)
    }
}
