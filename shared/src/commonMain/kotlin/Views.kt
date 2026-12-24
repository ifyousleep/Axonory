package com.ifyou.axonory.views

import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.WorkingVault
import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.workflow.*

class TaskRow(note: KnowledgeNote) {
    val label = listOfNotNull(note.priority?.name, note.title, note.path).joinToString(" · ")
    val change = ChangeStatus(note.version, if (note.status == TaskStatus.DONE) TaskStatus.OPEN else TaskStatus.DONE)
}

class Backlog(index: KnowledgeIndex, selected: String?) {
    private val notes = index.query()
    val problems = notes.mapNotNull { note -> note.issue?.let { "${note.path} · $it" } }
    val projects = notes.filter { it.type == "task" }.mapNotNull { it.project }.distinct().sorted()
    val project = selected?.takeIf { it in projects } ?: projects.firstOrNull()
    private val tasks = if (project == null) emptyList() else index.query(NoteQuery(project, "task"))
    val openTasks = tasks.filter { it.status != null && it.status != TaskStatus.DONE }.map(::TaskRow)
    val doneTasks = tasks.filter { it.status == TaskStatus.DONE }.map(::TaskRow)
}

class BoardResult(val board: Backlog?, val message: String)

/** One instance per managed browser. Re-entering the board always scans committed files. */
class BoardController(vault: WorkingVault) {
    private val workspace = Workspace(vault)

    fun show(project: String?, change: ChangeStatus?): BoardResult {
        val status = if (change == null) workspace.rebuild() else workspace.execute(change).status
        if (status != Status.OK) {
            val problem = workspace.problem?.takeIf { change == null }
            if (problem != null) return BoardResult(null, "Бэклог недоступен. $problem. Откройте эту заметку и выберите версию.")
            return BoardResult(null, "Бэклог недоступен ($status). Проверьте файл, ревизию и черновик. Откройте бэклог снова.")
        }
        return BoardResult(Backlog(checkNotNull(workspace.index), project), "")
    }
}
