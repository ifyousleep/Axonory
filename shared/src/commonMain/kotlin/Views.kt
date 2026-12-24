package com.ifyou.axonory.views

import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.WorkingVault
import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.workflow.*

class TaskRow(note: KnowledgeNote) {
    val label = listOfNotNull(note.priority?.token, note.title, note.path).joinToString(" · ")
    val change = ChangeStatus(note.version, if (note.status == TaskStatus.DONE) TaskStatus.OPEN else TaskStatus.DONE)
}

class Backlog(index: KnowledgeIndex, selected: String?) {
    private val notes = index.query()
    val problems = notes.mapNotNull { note -> note.issue?.let { "${note.path} · $it" } }
    val projects = notes.filter { it.type == "task" || it.type == "project" }.mapNotNull { it.project }.distinct().sorted()
    val project = selected?.takeIf { it in projects } ?: projects.firstOrNull()
    private val tasks = if (project == null) emptyList() else index.query(NoteQuery(project, "task"))
    val openTasks = tasks.filter { it.status != null && it.status != TaskStatus.DONE }.map(::TaskRow)
    val doneTasks = tasks.filter { it.status == TaskStatus.DONE }.map(::TaskRow)
}

class BoardAction(val label: String, val command: WorkflowCommand, val project: String)
class BoardResult(val board: Backlog?, val message: String, val actions: List<BoardAction> = emptyList())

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

/** One instance per managed browser. Re-entering the board always scans committed files. */
class BoardController(private val vault: WorkingVault) {
    private val workspace = Workspace(vault)

    fun show(project: String?, change: WorkflowCommand?): BoardResult {
        val status = when (change) {
            null -> workspace.rebuild()
            is ChangeStatus -> workspace.execute(change).status
            is ChangePriority -> workspace.execute(change).status
            is AssignProject -> workspace.execute(change).status
            is CreateProject -> workspace.execute(change).status
            is CreateTask -> workspace.execute(change).status
        }
        if (status != Status.OK) {
            val problem = workspace.problem?.takeIf { change == null }
            if (problem != null) return BoardResult(null, "Бэклог недоступен. $problem. Откройте эту заметку и выберите версию.")
            return BoardResult(null, "Бэклог недоступен ($status). Проверьте файл, ревизию и черновик. Откройте бэклог снова.")
        }
        val index = checkNotNull(workspace.index)
        val board = Backlog(index, project)
        return BoardResult(board, "", demoActions(vault.identity, index, board))
    }
}
