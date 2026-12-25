package com.ifyou.axonory.ui.projects

import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.forms.CardRules
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.workflow.*
import java.util.UUID

internal data class ProjectChoice(val name: String, val description: Version)

internal fun Backlog.choices(): List<ProjectChoice> = destinations
    .map { ProjectChoice(requireNotNull(it.project), it.version) }.sortedBy { it.name }

internal val KnowledgeNote.isCard get() = type == "task" && project != null && status != null

/** The path override and UUID belong to this creation form, including unconfirmed retries. */
internal data class NewCard(
    val project: ProjectChoice? = null,
    val title: String = "",
    val priority: Priority? = null,
    val customPath: String? = null,
    val id: String = UUID.randomUUID().toString(),
    /** A note of the project, not a task. */
    val note: Boolean = false,
    /** The note that goes to the new project right after its creation. */
    val assign: Version? = null
) {
    val task get() = project != null && !note
    val path get() = customPath ?: CardRules.suggestedName(title, project?.name.takeIf { task })

    fun titleError(board: Backlog?) = CardRules.titleFlaw(title, project == null, board)?.text
    fun pathError(vaultId: String, board: Backlog?) =
        CardRules.pathFlaw(vaultId, path, strict = true, portable = true, board, moving = null)?.text

    /** An unconfirmed attempt may still have published the file. Its UUID blocks every further attempt. */
    fun created(board: Backlog?): KnowledgeNote? = board?.note(id)

    fun command(vaultId: String): WorkflowCommand? {
        val destination = Paths.document(vaultId, path) ?: return null
        val label = CardRules.label(title)
        if (label.isEmpty() || titleError(null) != null) return null
        return if (project == null) {
            CreateProject(destination, label, id)
        } else if (note) CreateNote(destination, project.description, label, id)
        else CreateTask(destination, project.description, label, priority ?: return null, id)
    }
}

internal data class TaskDetails(val note: KnowledgeNote, val body: String, val locked: Boolean)
internal data class ProjectResult(
    val board: Backlog?, val task: TaskDetails?, val error: String, val confirmed: Boolean,
    /** The notes have to be read first. */
    val pending: Boolean = false
)

/** Called only on the vault worker. Resolve the selected UUID again after every command or edit. */
internal fun BoardController.loadProject(
    store: WorkingBrowser, name: String, taskId: String?, command: WorkflowCommand? = null
): ProjectResult {
    val result = if (command == null) glance(name) else show(name, command)
    if (result.pending) return ProjectResult(null, null, "", confirmed = false, pending = true)
    val confirmed = result.confirmed
    val snapshot = result.board ?: if (command != null) show(name, null).board else null
    val createdId = (command as? CreateTask)?.noteId ?: (command as? CreateProject)?.noteId ?: (command as? CreateNote)?.noteId
    val created = createdId?.let { snapshot?.note(it) }
    val error = when {
        confirmed -> ""
        created != null -> "Файл уже создан · ${created.path}. Повтор не нужен, откройте его."
        command == null -> result.message
        result.refusal != null -> result.message
        command is CreateTask || command is CreateProject || command is CreateNote ->
            "Создание не подтверждено. Проверьте имя, папку и список файлов перед повтором."
        else -> "Изменение не подтверждено. Проверьте актуальные свойства и черновик."
    }
    if (snapshot == null || taskId == null) return ProjectResult(snapshot, null, error, confirmed)
    val note = snapshot.note(taskId)
    if (note?.isCard != true) {
        return ProjectResult(snapshot, null, "Задачи больше нет в этом проекте. Возможно, файл изменён вне приложения.", confirmed)
    }
    // Opening accepts an edit from outside, so the lists come after it.
    val doc = runCatching { store.open(note.path) }.getOrNull()
    val board = glance(note.project).board
    val fresh = board?.note(taskId)
    if (fresh?.isCard != true || fresh.project != note.project) {
        return ProjectResult(board, null, "Карточка изменилась. Откройте её заново.", confirmed)
    }
    if (doc == null || doc.version != fresh.version || doc.conflict) {
        return ProjectResult(board, null, "Проверьте файл ${note.path} в разделе «Файлы».", confirmed)
    }
    val preview = when {
        doc.source -> ""
        doc.body.length <= 2048 -> doc.body
        else -> doc.body.take(if (doc.body[2048].isLowSurrogate()) 2047 else 2048) + "…"
    }
    return ProjectResult(board, TaskDetails(fresh, preview, doc.initial != doc.body || doc.source), error, confirmed)
}
