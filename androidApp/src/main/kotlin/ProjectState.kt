package com.ifyou.axonory

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.workflow.*
import java.util.UUID

internal data class ProjectChoice(val name: String, val description: Version)

internal fun Backlog.choices(): List<ProjectChoice> = destinations
    .map { ProjectChoice(requireNotNull(it.project), it.version) }.sortedBy { it.name }

internal val KnowledgeNote.displayTitle get() = title ?: version.address.name

/** The path override and UUID belong to this creation form, including unconfirmed retries. */
internal data class NewCard(
    val project: ProjectChoice? = null,
    val title: String = "",
    val priority: Priority? = null,
    val customPath: String? = null,
    val id: String = UUID.randomUUID().toString()
) {
    val task get() = project != null
    val path get() = customPath ?: if (title.isBlank()) "" else
        (if (task) "${project!!.name} — " else "") + title.trim().replace('/', '-').replace('\\', '-') + ".md"

    val titleError get() = when {
        title.isEmpty() -> null
        title.isBlank() -> "Введите название"
        title.trim().length > 1024 -> "Не более 1024 символов"
        title.trim().any { it.isISOControl() } -> "Введите одну строку"
        !task && !Paths.validName(title.trim()) -> "Недопустимое имя проекта"
        else -> null
    }

    fun pathError(vaultId: String, board: Backlog?) = when {
        path.isEmpty() -> null
        path.substringAfterLast('/').encodeToByteArray().size > 120 -> "Имя файла длиннее 120 байт"
        Paths.document(vaultId, path) == null -> "Нужен путь от корня с расширением .md"
        board?.containsPath(path) == true -> "Этот путь занят. Измените имя файла."
        else -> null
    }

    /** An unconfirmed attempt may still have published the file. Its UUID blocks every further attempt. */
    fun created(board: Backlog?): KnowledgeNote? = board?.note(id)

    fun command(vaultId: String): WorkflowCommand? {
        val destination = Paths.document(vaultId, path) ?: return null
        val label = title.trim()
        if (label.isBlank() || titleError != null) return null
        return if (project == null) {
            CreateProject(destination, label, id)
        } else CreateTask(destination, project.description, label, priority ?: return null, id)
    }
}

internal data class TaskDetails(val note: KnowledgeNote, val body: String, val locked: Boolean)
internal data class ProjectResult(
    val board: Backlog?, val task: TaskDetails?, val error: String, val confirmed: Boolean
)

/** Called only on the vault worker. Resolve the selected UUID again after every command or edit. */
internal fun BoardController.loadProject(
    store: WorkingBrowser, name: String, taskId: String?, command: WorkflowCommand? = null
): ProjectResult {
    val result = show(name, command)
    val confirmed = result.board != null && result.message.isEmpty()
    val snapshot = result.board ?: if (command != null) show(name, null).board else null
    val createdId = (command as? CreateTask)?.noteId ?: (command as? CreateProject)?.noteId
    val created = createdId?.let { snapshot?.note(it) }
    val error = when {
        confirmed -> ""
        created != null -> "Файл уже создан · ${created.path}. Повтор не нужен, откройте его."
        command == null -> result.message
        command is CreateTask || command is CreateProject ->
            "Создание не подтверждено. Проверьте имя, папку и список файлов перед повтором."
        else -> "Изменение не подтверждено. Проверьте актуальные свойства и черновик."
    }
    if (snapshot == null || taskId == null) return ProjectResult(snapshot, null, error, confirmed)
    val note = snapshot.note(taskId)
    if (note?.type != "task" || note.project == null || note.status == null) {
        return ProjectResult(snapshot, null, "Задача больше не входит в бэклог.", confirmed)
    }
    val board = if (snapshot.project == note.project) snapshot else show(note.project, null).board
    val fresh = board?.note(taskId)
    if (fresh == null || fresh.version != note.version) {
        return ProjectResult(board, null, "Карточка изменилась. Откройте её заново.", confirmed)
    }
    val doc = runCatching { store.open(note.path) }.getOrNull()
    if (doc == null || doc.version != note.version || doc.conflict) {
        return ProjectResult(board, null, "Проверьте файл в заметках · ${note.path}", confirmed)
    }
    val preview = when {
        doc.source -> ""
        doc.body.length <= 2048 -> doc.body
        else -> doc.body.take(if (doc.body[2048].isLowSurrogate()) 2047 else 2048) + "…"
    }
    return ProjectResult(board, TaskDetails(note, preview, doc.initial != doc.body || doc.source), error, confirmed)
}
