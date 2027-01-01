package com.ifyou.axonory.texts

import com.ifyou.axonory.forms.FolderFlaw
import com.ifyou.axonory.forms.PathFlaw
import com.ifyou.axonory.knowledge.Issue
import com.ifyou.axonory.knowledge.TitleFlaw
import com.ifyou.axonory.notes.OpenNotice
import com.ifyou.axonory.notes.SaveReply
import com.ifyou.axonory.search.SearchKind
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.views.LinkState
import kotlin.concurrent.Volatile

/** Localized user-facing strings produced by the shared KMP core. */
internal interface TextBundle {
    val sampleVault: String
    val importedVault: String
    val privateVault: String
    val untitled: String
    val root: String
    val kindProject: String
    val kindInbox: String
    val kindTaskPrefix: String
    val kindNotePrefix: String
    val noProject: String
    val unrecognizedProject: String
    val skipped: String
    val renamed: String
    val notAssigned: String
    val stillReading: String
    val readingNotes: String
    val deletedDraftFailed: String
    val listReloadedSuffix: String
    val boardTaken: String
    val boardUnreadPrefix: String
    val boardUnreadSuffix: String
    val statusAccessHint: String
    val statusConflictHint: String
    val changedSince: String
    val filesUnwritten: String
    val listsUnread: String
    val deletedToTrash: String
    val notDeleted: String
    val cardsUnread: String
    val projectChanged: String
    val purged: String
    val notPurged: String
    val checkVaultAccess: String
    val checkVaultRetry: String
    val namesUnread: String
    val trashKindProject: String
    val trashKindTask: String
    val trashKindNote: String
    val headerUnreadable: String
    val projectUnrecognized: String
    val statusUnrecognized: String
    val priorityUnrecognized: String
    val obstacleNoDescription: String
    val obstacleBadName: String

    fun reasonWords(reason: Reason, target: String?): String
    fun extent(open: Int, notes: Int): String
    fun notesCount(count: Int): String
    fun openCount(count: Int): String
    fun discoveredFiles(count: Int): String
    fun waitingCount(count: Int): String
    fun doneCount(done: Int, total: Int): String
    fun assignHint(bare: Boolean): String
    fun assigned(project: String, bare: Boolean): String
    fun filed(task: Boolean, project: String, bare: Boolean): String
    fun returned(name: String?): String
    fun unreturned(reason: String): String
    fun openNotice(notice: OpenNotice): String
    fun saveReply(reply: SaveReply): String
    fun reading(done: Int, total: Int, stopped: Boolean): String
    fun boardRefused(refusalText: String?, statusHint: String): String
    fun movedCards(project: String, cards: Int): String
    fun cardNotMoved(done: Int, total: Int, path: String): String
    fun restored(path: String, renamed: Boolean): String
    fun notRestored(problemText: String?, folder: String): String
    fun projectExists(project: String): String
    fun impactSummary(tasks: Int, notes: Int, hasTargets: Boolean): String
    fun backlogSummary(projects: Int, tasks: Int, notes: Int): String
    fun issueText(issue: Issue?): String
    fun linkSign(state: LinkState): String?
    fun linkObstacle(state: LinkState, name: String, paths: String): String
    fun noSection(heading: String): String
    fun obstacleSeveralDescriptions(paths: String): String
    fun obstacleOtherSpelling(path: String): String
    fun titleFlaw(flaw: TitleFlaw): String
    fun pathFlaw(flaw: PathFlaw): String
    fun folderFlaw(flaw: FolderFlaw): String
    fun folderParents(paths: List<String>): String
    fun folderApart(project: String): String
    fun folderCreated(path: String): String
    fun searchPartialHint(indexed: Int, total: Int): String
    fun searchStale(path: String): String
    fun searchResultCount(shown: Int, total: Int): String
    fun searchKindLabel(kind: SearchKind): String
}

internal object EnglishTextBundle : TextBundle {
    override val sampleVault = "Sample vault"
    override val importedVault = "Imported copy"
    override val privateVault = "Private vault"
    override val untitled = "Untitled"
    override val root = "Root"
    override val kindProject = "Project description"
    override val kindInbox = "Inbox"
    override val kindTaskPrefix = "Task · "
    override val kindNotePrefix = "Note · "
    override val noProject = "no project"
    override val unrecognizedProject = "Unrecognized project"
    override val skipped = "Skipped"
    override val renamed = "Renamed"
    override val notAssigned = "Project change not confirmed. The file may have changed or have an unsaved draft. Check it and retry."
    override val stillReading = "Notes are still loading. Retry once the lists appear."
    override val readingNotes = "Reading notes…"
    override val deletedDraftFailed = " Could not delete draft."
    override val listReloadedSuffix = ". List reloaded."
    override val boardTaken = "Entry not confirmed, though it may already be saved. Check Inbox. Different text will create a new entry."
    override val boardUnreadPrefix = "Could not read lists. "
    override val boardUnreadSuffix = ". Open this note and choose a version."
    override val statusAccessHint = "Access to files denied. "
    override val statusConflictHint = "Files have changed. "
    override val changedSince = "the entry has been changed or deleted since"
    override val filesUnwritten = "files could not be written"
    override val listsUnread = "lists could not be read"
    override val deletedToTrash = "Moved to trash."
    override val notDeleted = "Not deleted"
    override val cardsUnread = "Could not read project cards. Nothing changed."
    override val projectChanged = "Project changed while the dialog was open. Nothing changed."
    override val purged = "Deleted permanently"
    override val notPurged = "Deletion not confirmed"
    override val checkVaultAccess = ". Check access to the vault and retry."
    override val checkVaultRetry = "Check the vault and retry."
    override val namesUnread = "Could not check for existing project names. Nothing changed."
    override val trashKindProject = "Project"
    override val trashKindTask = "Task"
    override val trashKindNote = "Note"
    override val headerUnreadable = "Frontmatter properties cannot be read"
    override val projectUnrecognized = "Project not recognized; check the project property"
    override val statusUnrecognized = "Status not recognized; check the status property"
    override val priorityUnrecognized = "Priority not recognized; check the priority property"
    override val obstacleNoDescription = "Create or select a project with a description for triage"
    override val obstacleBadName = "Project name is invalid for triage. Remove / and \\, leading/trailing spaces, and excess length."

    override fun reasonWords(reason: Reason, target: String?) = when (reason) {
        Reason.FOLDER_MISSING -> "folder missing"
        Reason.FOLDER_UNREADABLE -> "folder unreadable"
        Reason.FILE_MISSING -> "file deleted"
        Reason.FILE_UNREADABLE -> "file unreadable"
        Reason.FILE_CHANGED -> "file modified outside the app"
        Reason.HAS_DRAFT -> "unsaved draft present"
        Reason.DRAFT_DIFFERS -> "previous draft differs from file"
        Reason.PATH_TAKEN -> "path already taken"
        Reason.FILE_EXISTS -> "file already exists in folder"
        Reason.BAD_NAME -> "invalid name"
        Reason.LONG_NAME -> "name exceeds 120 bytes"
        Reason.NOT_PORTABLE -> "name must not start with a dot or contain \" * : < > ? |"
        Reason.CASE_COLLISION -> "names differ only by case"
        Reason.TOO_DEEP -> "nesting too deep"
        Reason.NOT_A_FILE -> "symlink or special file"
        Reason.BAD_TEXT -> "not UTF-8, larger than 4 MiB, or inaccessible"
        Reason.BAD_ATTACHMENT -> "attachment larger than 4 MiB or inaccessible"
        Reason.NOT_COPIED -> "could not copy to new folder"
        Reason.NOT_EXPORTED -> "could not export to target folder"
        Reason.NOT_ERASED -> "file unreadable. If you have access to the folder, delete it manually and retry"
        Reason.RENAMED -> target?.let { "saved as $it" } ?: "renamed"
        Reason.STOPPED -> "reading stopped"
    }

    private fun count(n: Int, singular: String, plural: String) = "$n " + if (n == 1) singular else plural

    override fun extent(open: Int, notes: Int) = openCount(open) + " · " + notesCount(notes)

    override fun notesCount(count: Int) = if (count == 0) "no notes" else count(count, "note", "notes")

    override fun openCount(count: Int) = if (count == 0) "No open tasks" else count(count, "open task", "open tasks")

    override fun discoveredFiles(count: Int) = count(count, "new file", "new files") + " in the folder"

    override fun waitingCount(count: Int) =
        if (count == 0) "Everything is triaged" else count(count, "entry waits", "entries wait") + " for triage"

    override fun doneCount(done: Int, total: Int) = if (total == 0) "No tasks yet" else "$done of $total done"

    private fun added(bare: Boolean) = if (bare) ". A properties header was added at the top of the file." else ""

    override fun assignHint(bare: Boolean) = (
        if (bare) {
            "A properties header with the project name will be added at the top of the file."
        } else {
            "Only the project property will be updated in the file."
        }
        ) + " The text and folder stay the same."

    override fun assigned(project: String, bare: Boolean) = "Moved to project \"$project\"" + added(bare)

    override fun filed(task: Boolean, project: String, bare: Boolean) = (if (task) "Task" else "Note") + " in \"$project\"" + added(bare)

    override fun returned(name: String?) = "Entry is back in Inbox" +
        if (name == null) "" else ". Its file could not be renamed and is still \"$name\"."

    override fun unreturned(reason: String) = "Triage not undone: $reason. The entry has not been moved to Inbox."

    override fun openNotice(notice: OpenNotice) = when (notice) {
        OpenNotice.DRAFT_RESTORED -> "Draft restored"
        OpenNotice.DRAFT_LEFT -> "Could not remove applied draft"
        OpenNotice.FILE_MISSING -> "Conflict. File was deleted on disk. Choose what to keep."
        OpenNotice.FILE_CHANGED -> "Conflict. File was modified outside the app. Choose which version to keep."
        OpenNotice.CONFLICT_COPY -> "Conflict. Draft restored; edits will be saved separately."
    }

    override fun saveReply(reply: SaveReply) = when (reply) {
        SaveReply.SAVED -> "Saved"
        SaveReply.UNCHANGED -> "No changes"
        SaveReply.DRAFT_FAILED -> "Could not write draft. Keep the editor open."
        SaveReply.NOT_WRITTEN -> "Write failed or permission denied. Draft kept."
        SaveReply.NO_ACCESS -> "Access denied. Check permissions and retry."
        SaveReply.UNCONFIRMED -> "Could not confirm save. Reopen the note."
        SaveReply.TOO_LARGE -> "Text exceeds 4 MiB. Draft kept; split the note."
        SaveReply.UNSUPPORTED -> "Available only in a working vault."
        SaveReply.CONFLICT -> "Conflict. Draft kept. Choose which version to keep."
        SaveReply.REJECTED -> "Vault rejected the write. Draft kept."
        SaveReply.ADOPTED -> "Accepted disk version"
        SaveReply.NOT_ADOPTED -> "Could not accept disk version. Retry."
        SaveReply.REMOVED -> "File no longer exists on disk. Entry removed from vault."
        SaveReply.DISCARDED -> "Unsaved changes discarded"
        SaveReply.NOT_DISCARDED -> "Could not discard the changes. Draft kept."
        SaveReply.COPIED -> "Your text was saved as a separate note. The original keeps the disk version."
        SaveReply.COPIED_REMOVED -> "Your text was saved as a separate note. The original file is gone and its entry was removed."
        SaveReply.COPIED_UNSETTLED -> "Your text was saved as a separate note. Check the original note."
        SaveReply.NOT_COPIED -> "Could not create a copy. Copy the text manually."
        SaveReply.COPY_ONLY -> "Saved as a separate copy; original unchanged."
        SaveReply.CONFLICT_COPY -> "Conflict. Opened a separate copy."
        SaveReply.COPY_UNCONFIRMED -> "Could not confirm the copy. Draft kept."
        SaveReply.CONFLICT_COPY_UNCONFIRMED -> "Conflict. Could not confirm the copy. Draft kept."
    }

    override fun reading(done: Int, total: Int, stopped: Boolean) = when {
        stopped -> "Reading stopped" + (if (total > 0) " · $done of $total." else ".") + " Lists will appear once all notes are read."
        total > 0 -> "Reading notes · $done of $total"
        else -> readingNotes
    }

    override fun boardRefused(refusalText: String?, statusHint: String) = refusalText?.let { "Not confirmed: $it$listReloadedSuffix" }
        ?: "Change not confirmed. ${statusHint}List reloaded; check fields and draft."

    override fun movedCards(project: String, cards: Int) = " Cards moved to \"$project\": $cards."

    override fun cardNotMoved(done: Int, total: Int, path: String) =
        "Moved cards: $done of $total. Could not update $path; check the file and draft. Project was not deleted."

    override fun restored(path: String, renamed: Boolean) =
        if (renamed) "Previous name was taken. Restored as $path" else "Restored · $path"

    override fun notRestored(problemText: String?, folder: String) = "Not restored" + (
        problemText?.let { ". $it" }
            ?: (". Check access to the vault" + if (folder.isEmpty()) "." else " and folder \"$folder\".")
        )

    override fun projectExists(project: String) =
        "Project \"$project\" already exists. A second description would conflict with it. Nothing changed."

    override fun impactSummary(tasks: Int, notes: Int, hasTargets: Boolean) =
        "Only the project description will be moved to trash. Linked tasks: $tasks, notes: $notes. They will not be deleted" +
            if (!hasTargets) " and will remain in the project without a description." else "; choose what to do with them."

    override fun backlogSummary(projects: Int, tasks: Int, notes: Int) = "Projects: $projects · tasks: $tasks · inbox & notes: $notes"

    override fun issueText(issue: Issue?) = when (issue) {
        Issue.HEADER, null -> headerUnreadable
        Issue.PROJECT -> projectUnrecognized
        Issue.STATUS -> statusUnrecognized
        Issue.PRIORITY -> priorityUnrecognized
    }

    override fun linkSign(state: LinkState) = when (state) {
        LinkState.NOTE, LinkState.SECTION -> null
        LinkState.ATTACHMENT -> "attachment"
        LinkState.MISSING -> "not found"
        LinkState.AMBIGUOUS -> "several files"
        LinkState.WEB -> "web link"
        LinkState.EXTERNAL -> "unsupported link"
    }

    override fun linkObstacle(state: LinkState, name: String, paths: String) = when (state) {
        LinkState.ATTACHMENT -> "$paths is an attachment. Axonory cannot show it yet."
        LinkState.AMBIGUOUS -> "Several files fit the link \"$name\": $paths. Write the path in the link to choose one."
        LinkState.WEB -> "Could not open the link. Check your default browser."
        LinkState.EXTERNAL -> "Invalid or unsupported link. Only HTTP and HTTPS web links are allowed."
        LinkState.MISSING, LinkState.NOTE, LinkState.SECTION -> "No file in the vault fits the link \"$name\"."
    }

    override fun noSection(heading: String) = if (heading.contains('^')) {
        "Links to single paragraphs are not supported yet. The note is shown from its beginning."
    } else {
        "Section \"$heading\" cannot be shown here. The note is shown from its beginning."
    }

    override fun obstacleSeveralDescriptions(paths: String) = "Multiple descriptions found: $paths. Keep only one."
    override fun obstacleOtherSpelling(path: String) = "Name conflicts with another description: $path. Check the project property."

    override fun titleFlaw(flaw: TitleFlaw) = when (flaw) {
        TitleFlaw.BLANK -> "Enter a title"
        TitleFlaw.LONG -> "Maximum 1024 characters"
        TitleFlaw.SEVERAL_LINES -> "Use a single line"
        TitleFlaw.BAD_SYMBOL -> "Remove invisible characters"
        TitleFlaw.SEPARATOR -> "Project name cannot contain / or \\"
        TitleFlaw.BAD_NAME -> "Invalid project name"
        TitleFlaw.PROJECT_EXISTS -> "A project with this name already exists"
    }

    override fun pathFlaw(flaw: PathFlaw) = when (flaw) {
        PathFlaw.NO_NAME -> "Enter a filename"
        PathFlaw.LONG_NAME -> "Filename is too long"
        PathFlaw.NOT_A_PATH -> "Provide a path from root ending with .md"
        PathFlaw.BAD_NAME -> "Invalid filename"
        PathFlaw.TRAILING_SPACE -> "Remove space before .md"
        PathFlaw.NOT_PORTABLE -> "Name must not start with a dot or contain \" * : < > ? |"
        PathFlaw.SEPARATOR -> "Filename cannot contain / or \\"
        PathFlaw.ONLY_CASE -> "Cannot change only letter case in this folder. Choose a different name."
        PathFlaw.TAKEN -> "This path is already taken. Change the filename."
    }

    override fun folderFlaw(flaw: FolderFlaw) = when (flaw) {
        FolderFlaw.SEPARATOR -> "Folder name cannot contain / or \\"
        FolderFlaw.LONG_NAME -> "Folder name is too long"
        FolderFlaw.TOO_DEEP -> "Too many folders inside each other. Choose another location."
        FolderFlaw.NOT_PORTABLE -> "Some systems refuse this name. Avoid dots and spaces at the edges, names like CON, and \" * : < > ? |"
        FolderFlaw.TAKEN -> "This name is already taken here. Choose a different name."
    }

    override fun folderParents(paths: List<String>) =
        (if (paths.size == 1) "Also creates this folder" else "Also creates these folders") + ": ${paths.joinToString()}"

    override fun folderApart(project: String) =
        "This place is outside the folder of project “$project”. Until the folder holds its notes, only Files shows it."

    override fun folderCreated(path: String) = "Folder created: $path"

    override fun searchPartialHint(indexed: Int, total: Int) =
        "Indexing note text in background ($indexed of $total). Titles and properties are ready."

    override fun searchStale(path: String) = "“$path” was moved or deleted. Results refreshed."

    override fun searchResultCount(shown: Int, total: Int) =
        if (total > shown) "Showing $shown of $total" else count(total, "result", "results")

    override fun searchKindLabel(kind: SearchKind) = when (kind) {
        SearchKind.PROJECT -> "Project"
        SearchKind.TASK -> "Task"
        SearchKind.NOTE -> "Note"
        SearchKind.INBOX -> "Inbox"
    }
}

internal object RussianTextBundle : TextBundle {
    override val sampleVault = "Учебное хранилище"
    override val importedVault = "Импортированная копия"
    override val privateVault = "Внутреннее хранилище"
    override val untitled = "Без названия"
    override val root = "Корень"
    override val kindProject = "Описание проекта"
    override val kindInbox = "Inbox"
    override val kindTaskPrefix = "Задача · "
    override val kindNotePrefix = "Заметка · "
    override val noProject = "без проекта"
    override val unrecognizedProject = "Неизвестный проект"
    override val skipped = "Пропущено"
    override val renamed = "Переименовано"
    override val notAssigned = "Смена проекта не подтверждена. Возможно, файл изменился или есть черновик. Проверьте и повторите."
    override val stillReading = "Заметки ещё читаются. Повторите, когда списки появятся."
    override val readingNotes = "Чтение заметок…"
    override val deletedDraftFailed = " Не удалось удалить черновик."
    override val listReloadedSuffix = ". Список перечитан."
    override val boardTaken = "Запись не подтверждена, но могла сохраниться. Проверьте Inbox. Другой текст создаст новую запись."
    override val boardUnreadPrefix = "Не удалось прочитать списки. "
    override val boardUnreadSuffix = ". Откройте заметку и выберите версию."
    override val statusAccessHint = "Нет доступа к файлам. "
    override val statusConflictHint = "Файлы изменились. "
    override val changedSince = "запись с тех пор изменена или удалена"
    override val filesUnwritten = "не удалось записать файлы"
    override val listsUnread = "не удалось прочитать списки"
    override val deletedToTrash = "Перемещено в корзину."
    override val notDeleted = "Не удалено"
    override val cardsUnread = "Не удалось прочитать карточки проекта. Ничего не изменилось."
    override val projectChanged = "Проект изменился, пока диалог был открыт. Ничего не изменилось."
    override val purged = "Удалено навсегда"
    override val notPurged = "Удаление не подтверждено"
    override val checkVaultAccess = ". Проверьте доступ к хранилищу и повторите."
    override val checkVaultRetry = "Проверьте хранилище и повторите."
    override val namesUnread = "Не удалось проверить имена проектов. Ничего не изменилось."
    override val trashKindProject = "Проект"
    override val trashKindTask = "Задача"
    override val trashKindNote = "Заметка"
    override val headerUnreadable = "Свойства в заголовке не читаются"
    override val projectUnrecognized = "Проект не распознан; проверьте свойство project"
    override val statusUnrecognized = "Статус не распознан; проверьте свойство status"
    override val priorityUnrecognized = "Приоритет не распознан; проверьте свойство priority"
    override val obstacleNoDescription = "Создайте или выберите проект с описанием для разбора"
    override val obstacleBadName = "Имя проекта не подходит для разбора. Уберите / и \\, пробелы по краям и лишнюю длину."

    override fun reasonWords(reason: Reason, target: String?) = when (reason) {
        Reason.FOLDER_MISSING -> "папка отсутствует"
        Reason.FOLDER_UNREADABLE -> "папка не читается"
        Reason.FILE_MISSING -> "файл удалён"
        Reason.FILE_UNREADABLE -> "файл не читается"
        Reason.FILE_CHANGED -> "файл изменён вне приложения"
        Reason.HAS_DRAFT -> "есть несохранённый черновик"
        Reason.DRAFT_DIFFERS -> "прошлый черновик отличается от файла"
        Reason.PATH_TAKEN -> "путь уже занят"
        Reason.FILE_EXISTS -> "файл уже существует в папке"
        Reason.BAD_NAME -> "недопустимое имя"
        Reason.LONG_NAME -> "имя длиннее 120 байт"
        Reason.NOT_PORTABLE -> "имя не должно начинаться с точки или содержать \" * : < > ? |"
        Reason.CASE_COLLISION -> "имена различаются только регистром"
        Reason.TOO_DEEP -> "слишком глубокая вложенность"
        Reason.NOT_A_FILE -> "ссылка или особый файл"
        Reason.BAD_TEXT -> "не UTF-8, больше 4 МиБ или нет доступа"
        Reason.BAD_ATTACHMENT -> "вложение больше 4 МиБ или нет доступа"
        Reason.NOT_COPIED -> "не удалось скопировать в новую папку"
        Reason.NOT_EXPORTED -> "не удалось экспортировать в папку"
        Reason.NOT_ERASED -> "файл не читается. Если есть доступ к папке, удалите его вручную и повторите"
        Reason.RENAMED -> target?.let { "сохранено как $it" } ?: "переименовано"
        Reason.STOPPED -> "чтение остановлено"
    }

    private fun pluralRu(n: Int, one: String, few: String, many: String): String {
        val mod100 = n % 100
        val mod10 = n % 10
        val word = when {
            mod100 in 11..14 -> many
            mod10 == 1 -> one
            mod10 in 2..4 -> few
            else -> many
        }
        return "$n $word"
    }

    override fun extent(open: Int, notes: Int) = openCount(open) + " · " + notesCount(notes)

    override fun notesCount(count: Int) = if (count == 0) "нет заметок" else pluralRu(count, "заметка", "заметки", "заметок")

    override fun openCount(count: Int) =
        if (count == 0) "Нет открытых задач" else pluralRu(count, "открытая задача", "открытые задачи", "открытых задач")

    override fun discoveredFiles(count: Int) = "В папке есть " + pluralRu(count, "новый файл", "новых файла", "новых файлов")

    override fun waitingCount(count: Int) =
        if (count == 0) "Всё разобрано" else pluralRu(count, "запись ждёт", "записи ждут", "записей ждут") + " разбора"

    override fun doneCount(done: Int, total: Int) = if (total == 0) "Задач пока нет" else "Готово $done из $total"

    private fun added(bare: Boolean) = if (bare) ". В начало файла добавлен заголовок со свойствами." else ""

    override fun assignHint(bare: Boolean) = (
        if (bare) {
            "В начало файла добавится заголовок со свойством project."
        } else {
            "В файле обновится только свойство project."
        }
        ) + " Текст и папка останутся прежними."

    override fun assigned(project: String, bare: Boolean) = "Перенесено в проект «$project»" + added(bare)

    override fun filed(task: Boolean, project: String, bare: Boolean) = (if (task) "Задача" else "Заметка") + " в «$project»" + added(bare)

    override fun returned(name: String?) = "Запись возвращена в Inbox" +
        if (name == null) "" else ". Файл не удалось переименовать, он по-прежнему называется «$name»."

    override fun unreturned(reason: String) = "Разбор не отменён: $reason. Запись не перенесена в Inbox."

    override fun openNotice(notice: OpenNotice) = when (notice) {
        OpenNotice.DRAFT_RESTORED -> "Черновик восстановлен"
        OpenNotice.DRAFT_LEFT -> "Не удалось убрать применённый черновик"
        OpenNotice.FILE_MISSING -> "Конфликт. Файл удалён на диске. Выберите, что оставить."
        OpenNotice.FILE_CHANGED -> "Конфликт. Файл изменён вне приложения. Выберите версию."
        OpenNotice.CONFLICT_COPY -> "Конфликт. Черновик восстановлен; правки сохранятся отдельно."
    }

    override fun saveReply(reply: SaveReply) = when (reply) {
        SaveReply.SAVED -> "Сохранено"
        SaveReply.UNCHANGED -> "Без изменений"
        SaveReply.DRAFT_FAILED -> "Не удалось записать черновик. Не закрывайте редактор."
        SaveReply.NOT_WRITTEN -> "Ошибка записи или нет доступа. Черновик сохранён."
        SaveReply.NO_ACCESS -> "Нет доступа. Проверьте права и повторите."
        SaveReply.UNCONFIRMED -> "Сохранение не подтверждено. Откройте заметку заново."
        SaveReply.TOO_LARGE -> "Текст больше 4 МиБ. Черновик сохранён; разделите заметку."
        SaveReply.UNSUPPORTED -> "Доступно только в рабочем хранилище."
        SaveReply.CONFLICT -> "Конфликт. Черновик сохранён. Выберите версию."
        SaveReply.REJECTED -> "Хранилище отклонило запись. Черновик сохранён."
        SaveReply.ADOPTED -> "Принята версия с диска"
        SaveReply.NOT_ADOPTED -> "Не удалось принять версию с диска. Повторите."
        SaveReply.REMOVED -> "Файла больше нет на диске. Запись удалена из хранилища."
        SaveReply.DISCARDED -> "Правка отменена"
        SaveReply.NOT_DISCARDED -> "Не удалось отменить правку. Черновик сохранён."
        SaveReply.COPIED -> "Текст сохранён отдельной заметкой. В исходном файле осталась версия с диска."
        SaveReply.COPIED_REMOVED -> "Текст сохранён отдельной заметкой. Исходный файл исчез, запись удалена."
        SaveReply.COPIED_UNSETTLED -> "Текст сохранён отдельной заметкой. Проверьте исходную заметку."
        SaveReply.NOT_COPIED -> "Не удалось создать копию. Скопируйте текст вручную."
        SaveReply.COPY_ONLY -> "Сохранено отдельной копией; оригинал не изменён."
        SaveReply.CONFLICT_COPY -> "Конфликт. Открыта отдельная копия."
        SaveReply.COPY_UNCONFIRMED -> "Копия не подтверждена. Черновик сохранён."
        SaveReply.CONFLICT_COPY_UNCONFIRMED -> "Конфликт. Копия не подтверждена. Черновик сохранён."
    }

    override fun reading(done: Int, total: Int, stopped: Boolean) = when {
        stopped -> "Чтение остановлено" + (if (total > 0) " · $done из $total." else ".") + " Списки появятся после чтения всех заметок."
        total > 0 -> "Чтение заметок · $done из $total"
        else -> readingNotes
    }

    override fun boardRefused(refusalText: String?, statusHint: String) = refusalText?.let { "Не подтверждено: $it$listReloadedSuffix" }
        ?: "Изменение не подтверждено. ${statusHint}Список перечитан; проверьте поля и черновик."

    override fun movedCards(project: String, cards: Int) = " Перенесено карточек в «$project»: $cards."

    override fun cardNotMoved(done: Int, total: Int, path: String) =
        "Перенесено карточек: $done из $total. Не удалось обновить $path; проверьте файл и черновик. Проект не удалён."

    override fun restored(path: String, renamed: Boolean) =
        if (renamed) "Прежнее имя занято. Восстановлено как $path" else "Восстановлено · $path"

    override fun notRestored(problemText: String?, folder: String) = "Не восстановлено" + (
        problemText?.let { ". $it" }
            ?: (". Проверьте доступ к хранилищу" + if (folder.isEmpty()) "." else " и папке «$folder».")
        )

    override fun projectExists(project: String) =
        "Проект «$project» уже существует. Второе описание вызовет конфликт. Ничего не изменилось."

    override fun impactSummary(tasks: Int, notes: Int, hasTargets: Boolean) =
        "В корзину уйдёт только описание проекта. Связанные задачи: $tasks, заметки: $notes. Они не удаляются" +
            if (!hasTargets) " и останутся в проекте без описания." else "; выберите, что с ними сделать."

    override fun backlogSummary(projects: Int, tasks: Int, notes: Int) = "Проекты: $projects · задачи: $tasks · Inbox и заметки: $notes"

    override fun issueText(issue: Issue?) = when (issue) {
        Issue.HEADER, null -> headerUnreadable
        Issue.PROJECT -> projectUnrecognized
        Issue.STATUS -> statusUnrecognized
        Issue.PRIORITY -> priorityUnrecognized
    }

    override fun linkSign(state: LinkState) = when (state) {
        LinkState.NOTE, LinkState.SECTION -> null
        LinkState.ATTACHMENT -> "вложение"
        LinkState.MISSING -> "не найдено"
        LinkState.AMBIGUOUS -> "несколько файлов"
        LinkState.WEB -> "веб-ссылка"
        LinkState.EXTERNAL -> "неподдерживаемая ссылка"
    }

    override fun linkObstacle(state: LinkState, name: String, paths: String) = when (state) {
        LinkState.ATTACHMENT -> "$paths — вложение. Axonory пока не умеет его показывать."
        LinkState.AMBIGUOUS -> "Ссылке «$name» подходит несколько файлов: $paths. Укажите в ссылке путь, чтобы выбрать один."
        LinkState.WEB -> "Не удалось открыть ссылку. Проверьте браузер по умолчанию."
        LinkState.EXTERNAL -> "Недопустимая ссылка. Из внешних ссылок поддерживаются только HTTP и HTTPS."
        LinkState.MISSING, LinkState.NOTE, LinkState.SECTION -> "Для ссылки «$name» в хранилище нет файла."
    }

    override fun noSection(heading: String) = if (heading.contains('^')) {
        "Ссылки на отдельные абзацы пока не поддерживаются. Запись показана с начала."
    } else {
        "Раздел «$heading» здесь показать нельзя. Запись показана с начала."
    }

    override fun obstacleSeveralDescriptions(paths: String) = "Найдено несколько описаний: $paths. Оставьте одно."
    override fun obstacleOtherSpelling(path: String) = "Имя конфликтует с другим описанием: $path. Проверьте свойство project."

    override fun titleFlaw(flaw: TitleFlaw) = when (flaw) {
        TitleFlaw.BLANK -> "Введите заголовок"
        TitleFlaw.LONG -> "Не более 1024 символов"
        TitleFlaw.SEVERAL_LINES -> "Используйте одну строку"
        TitleFlaw.BAD_SYMBOL -> "Уберите невидимые символы"
        TitleFlaw.SEPARATOR -> "Имя проекта не должно содержать / или \\"
        TitleFlaw.BAD_NAME -> "Недопустимое имя проекта"
        TitleFlaw.PROJECT_EXISTS -> "Проект с таким именем уже существует"
    }

    override fun pathFlaw(flaw: PathFlaw) = when (flaw) {
        PathFlaw.NO_NAME -> "Введите имя файла"
        PathFlaw.LONG_NAME -> "Имя файла слишком длинное"
        PathFlaw.NOT_A_PATH -> "Укажите путь от корня с окончанием .md"
        PathFlaw.BAD_NAME -> "Недопустимое имя файла"
        PathFlaw.TRAILING_SPACE -> "Уберите пробел перед .md"
        PathFlaw.NOT_PORTABLE -> "Имя не должно начинаться с точки или содержать \" * : < > ? |"
        PathFlaw.SEPARATOR -> "Имя файла не должно содержать / или \\"
        PathFlaw.ONLY_CASE -> "Нельзя менять только регистр в этой папке. Выберите другое имя."
        PathFlaw.TAKEN -> "Путь уже занят. Измените имя файла."
    }

    override fun folderFlaw(flaw: FolderFlaw) = when (flaw) {
        FolderFlaw.SEPARATOR -> "Имя папки не должно содержать / или \\"
        FolderFlaw.LONG_NAME -> "Имя папки слишком длинное"
        FolderFlaw.TOO_DEEP -> "Слишком глубокая вложенность. Выберите другое расположение."
        FolderFlaw.NOT_PORTABLE -> "Не все системы примут это имя. Уберите точки и пробелы по краям, имена вроде CON и \" * : < > ? |"
        FolderFlaw.TAKEN -> "Это имя здесь уже занято. Выберите другое."
    }

    override fun folderParents(paths: List<String>) =
        (if (paths.size == 1) "Вместе с ней будет создана папка" else "Вместе с ней будут созданы папки") + ": ${paths.joinToString()}"

    override fun folderApart(project: String) =
        "Это место вне папки проекта «$project». Пока в новой папке нет его заметок, она видна только в «Файлах»."

    override fun folderCreated(path: String) = "Папка создана: $path"

    override fun searchPartialHint(indexed: Int, total: Int) =
        "Текст заметок индексируется в фоне ($indexed из $total). Названия и свойства уже доступны."

    override fun searchStale(path: String) = "«$path» перемещён или удалён. Результаты обновлены."

    override fun searchResultCount(shown: Int, total: Int) =
        if (total > shown) "Показано $shown из $total" else pluralRu(total, "результат", "результата", "результатов")

    override fun searchKindLabel(kind: SearchKind) = when (kind) {
        SearchKind.PROJECT -> "Проект"
        SearchKind.TASK -> "Задача"
        SearchKind.NOTE -> "Заметка"
        SearchKind.INBOX -> "Inbox"
    }
}

/** Active localization bundle for strings produced by `:shared`. Defaults to English. */
object AxonoryTexts {
    @Volatile
    internal var current: TextBundle = EnglishTextBundle

    fun useLanguage(code: String) {
        val lower = code.lowercase()
        current = if (lower == "ru" || lower.startsWith("ru-") || lower.startsWith("ru_")) RussianTextBundle else EnglishTextBundle
    }
}
