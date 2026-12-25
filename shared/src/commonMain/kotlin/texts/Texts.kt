package com.ifyou.axonory.texts

import com.ifyou.axonory.forms.PathFlaw
import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.views.*
import com.ifyou.axonory.workflow.*

// Russian words for what the core reports. An app may use its own words for any of these values.
// No decision may depend on a text, the typed values are there for that.

val Problem.text get() = "$path · $words"
private val Problem.words get() = when (reason) {
    Reason.FOLDER_MISSING -> "папки нет"
    Reason.FOLDER_UNREADABLE -> "папка не читается"
    Reason.FILE_MISSING -> "файл удалён"
    Reason.FILE_UNREADABLE -> "файл не читается"
    Reason.FILE_CHANGED -> "файл изменён вне приложения"
    Reason.HAS_DRAFT -> "есть несохранённый черновик"
    Reason.DRAFT_DIFFERS -> "прежний черновик расходится с файлом"
    Reason.PATH_TAKEN -> "путь занят"
    Reason.FILE_EXISTS -> "в папке уже есть такой файл"
    Reason.BAD_NAME -> "недопустимое имя"
    Reason.LONG_NAME -> "имя длиннее 120 байт"
    Reason.NOT_PORTABLE -> "имя не начинается с точки и не содержит \" * : < > ? |"
    Reason.CASE_COLLISION -> "имена различаются только регистром"
    Reason.TOO_DEEP -> "слишком глубокая вложенность"
    Reason.NOT_A_FILE -> "ссылка или особый файл"
    Reason.BAD_TEXT -> "не UTF-8, больше 4 МиБ или нет доступа"
    Reason.BAD_ATTACHMENT -> "вложение больше 4 МиБ или нет доступа"
    Reason.NOT_COPIED -> "не записан в новую папку"
    Reason.NOT_EXPORTED -> "не записан в папку экспорта"
    Reason.NOT_ERASED -> "файл не читается. Если доступ к папке есть, удалите его сами и повторите"
    Reason.RENAMED -> "сохранён как $target"
    Reason.STOPPED -> "чтение остановлено"
}

private const val UNTITLED = "Без названия"

/** The title for every list, card and question. The technical name of a file never stands in for it. */
val KnowledgeNote.displayTitle get() = heading ?: UNTITLED
val Trashed.displayTitle get() = heading ?: UNTITLED

/** The title of an open note whose text cannot be described, as in the demo or during a conflict. */
fun fileTitle(name: String) = FileNames.readable(name) ?: UNTITLED

/** What a file is. A person who looks for a card in the folders sees which one it is. */
private val KnowledgeNote.kind get() = when {
    invalidHeader -> null
    type == "project" -> "Описание проекта"
    inboxPreview != null -> "Inbox"
    else -> (if (type == "task") "Задача · " else "Заметка · ") + (project ?: "без проекта")
}

/** A row of a folder. The detail has the name of the file, when the title alone would hide or confuse something,
 * and what the file is. */
class FileRow(val item: Item, val title: String, val detail: String?)

/** A technical name tells nothing. A disk may keep the same letters in another Unicode form. */
private fun tells(title: String, name: String) = FileNames.readable(name).let { it == null || nfc(it) == nfc(title) }

fun fileRows(items: List<Item>): List<FileRow> {
    val titles = items.map { if (it.directory) it.name else it.heading ?: fileTitle(it.name) }
    val twins = items.indices.filter { !items[it].directory }.groupingBy { titles[it] }.eachCount()
    return items.mapIndexed { i, item ->
        val told = item.directory || twins.getValue(titles[i]) == 1 && tells(titles[i], item.name)
        FileRow(item, titles[i], listOfNotNull(item.name.takeUnless { told }, item.note?.kind).joinToString(" · ").ifEmpty { null })
    }
}

/** A note among notes of the same project, or among those without one. */
class NoteRow(val note: KnowledgeNote, val title: String, val detail: String?)

/** The group tells the folder, so the detail is only a name of a file that the title does not tell. */
fun noteRows(notes: List<KnowledgeNote>): List<NoteRow> {
    val twins = notes.groupingBy { it.displayTitle }.eachCount()
    return notes.map { note ->
        val told = twins.getValue(note.displayTitle) == 1 && tells(note.displayTitle, note.version.address.name)
        NoteRow(note, note.displayTitle, note.version.address.name.takeUnless { told })
    }
}

/** Without groups the detail tells the folder, and the whole path when the title is not enough. */
fun looseRows(notes: List<KnowledgeNote>) = noteRows(notes).map { row ->
    val place = if (row.detail == null) folderTitle(row.note.version.address.folder) else row.note.path
    NoteRow(row.note, row.title, if (row.note.oddProject) "$place · Проект не распознан" else place)
}

fun folderTitle(folder: String) = if (folder.isEmpty()) "Корень" else folder.replace("/", " / ")

private fun count(n: Int, one: String, few: String, many: String) = "$n " + when {
    n % 10 == 1 && n % 100 != 11 -> one
    n % 10 in 2..4 && n % 100 !in 12..14 -> few
    else -> many
}

val Extent.text get() = (if (open == 0) "Нет открытых задач" else count(open, "открытая задача", "открытые задачи", "открытых задач")) + " · " + notesCount(notes)
fun notesCount(n: Int) = if (n == 0) "нет заметок" else count(n, "заметка", "заметки", "заметок")

/** What a choice of a project does to the file. */
val KnowledgeNote.assignHint get() = (if (bare) "В начало файла добавится блок свойств с именем проекта."
    else "В файле изменится только свойство project.") + " Текст и папка останутся прежними."
fun assignedText(project: String, bare: Boolean = false) = "Теперь в проекте «$project»" + added(bare)
private fun added(bare: Boolean) = if (bare) ". В начало файла добавлен блок свойств." else ""
const val NOT_ASSIGNED = "Смена проекта не подтверждена. Файл мог измениться, или у него есть черновик. Проверьте его и повторите."
fun filedText(task: Boolean, project: String, bare: Boolean = false) = (if (task) "Задача" else "Заметка") + " в «$project»" + added(bare)

/** What an import, export or copy has left out or renamed. Empty when there is nothing to tell. */
val VaultResult.report get() = listOf(part("Пропущено", skipped), part("Имя изменено", renamed))
    .filter { it.isNotEmpty() }.joinToString(" ")

private fun part(title: String, list: List<Problem>) = if (list.isEmpty()) "" else "$title: ${list.size}. " +
    list.take(5).joinToString("; ") { it.text } + if (list.size > 5) "; …" else ""

val OpenNotice.text get() = when (this) {
    OpenNotice.DRAFT_RESTORED -> "Черновик восстановлен"
    OpenNotice.DRAFT_LEFT -> "Не удалось удалить применённый черновик"
    OpenNotice.FILE_MISSING -> "Конфликт. Рабочий файл удалён. Выберите, что оставить."
    OpenNotice.FILE_CHANGED -> "Конфликт. Файл изменён вне приложения. Выберите, какую версию оставить."
    OpenNotice.CONFLICT_COPY -> "Конфликт. Черновик восстановлен, правки сохранятся отдельно."
}

private val SaveReply.text get() = when (this) {
    SaveReply.SAVED -> "Сохранено"
    SaveReply.UNCHANGED -> "Нет изменений"
    SaveReply.DRAFT_FAILED -> "Ошибка записи черновика. Оставьте редактор открытым."
    SaveReply.NOT_WRITTEN -> "Ошибка записи или нет доступа. Черновик сохранён."
    SaveReply.NO_ACCESS -> "Нет доступа. Проверьте права и повторите."
    SaveReply.UNCONFIRMED -> "Не удалось подтвердить запись. Откройте заметку заново."
    SaveReply.TOO_LARGE -> "Текст больше 4 МиБ. Черновик сохранён, разделите заметку."
    SaveReply.UNSUPPORTED -> "Действие доступно только в рабочем хранилище."
    SaveReply.CONFLICT -> "Конфликт. Черновик сохранён. Выберите, какую версию оставить."
    SaveReply.REJECTED -> "Хранилище отклонило запись. Черновик сохранён."
    SaveReply.ADOPTED -> "Принята версия с диска"
    SaveReply.NOT_ADOPTED -> "Не удалось принять версию с диска. Повторите."
    SaveReply.REMOVED -> "Файла на диске нет. Заметка убрана из хранилища."
    SaveReply.COPIED -> "Ваш текст сохранён отдельной заметкой. В исходной осталась версия с диска."
    SaveReply.COPIED_REMOVED -> "Ваш текст сохранён отдельной заметкой. Исходного файла нет, запись о нём убрана."
    SaveReply.COPIED_UNSETTLED -> "Ваш текст сохранён отдельной заметкой. Проверьте исходную заметку."
    SaveReply.NOT_COPIED -> "Не удалось создать копию. Скопируйте текст вручную."
    SaveReply.COPY_ONLY -> "Сохранена отдельная копия, оригинал не изменён."
    SaveReply.CONFLICT_COPY -> "Конфликт. Открыта отдельная копия."
    SaveReply.COPY_UNCONFIRMED -> "Не удалось подтвердить копию. Черновик сохранён."
    SaveReply.CONFLICT_COPY_UNCONFIRMED -> "Конфликт. Не удалось подтвердить копию. Черновик сохранён."
}

val Outcome.message get() = reply.text + if (draftLeft) " Не удалось удалить черновик." else ""

const val STILL_READING = "Заметки ещё читаются. Повторите, когда появятся списки."

/** What is shown in place of the lists while a vault is read for the first time. */
fun readingText(done: Int, total: Int, stopped: Boolean) = when {
    stopped -> "Чтение остановлено" + (if (total > 0) " · $done из $total." else ".") + " Списки появятся, когда будут прочитаны все заметки."
    total > 0 -> "Читаю заметки · $done из $total"
    else -> "Читаю заметки…"
}

/** Empty after a confirmed command. */
val BoardResult.message get() = when (reply) {
    BoardReply.DONE, BoardReply.PENDING -> ""
    BoardReply.REFUSED -> refusal?.let { "Не подтверждено: ${it.text}. Список перечитан." } ?: "Изменение не подтверждено. ${status.hint}Список перечитан, проверьте поля и черновик."
    BoardReply.TAKEN ->
        "Запись не подтверждена, но, возможно, уже сохранена. Проверьте Inbox. Другой текст станет новой записью."
    BoardReply.UNREAD -> problem?.let { "Списки не прочитаны. ${it.text}. Откройте эту заметку и выберите версию." }
        ?: "Списки не прочитаны. ${status.hint}Проверьте хранилище и повторите чтение."
}

private val Status.hint get() = when (this) {
    Status.ACCESS -> "Нет доступа к файлам. "
    Status.CONFLICT -> "Файлы изменились. "
    else -> ""
}

val Removed.message get() = when (val end = outcome) {
    is RemovalOutcome.Deleted -> "Перемещено в корзину." + end.moved.text
    is RemovalOutcome.NotDeleted -> "Не удалено" + end.problem.advice + end.moved.text
    RemovalOutcome.CardsUnread -> "Не удалось прочитать карточки проекта. Ничего не изменено."
    RemovalOutcome.ProjectChanged -> "Проект изменился, пока окно было открыто. Ничего не изменено."
    is RemovalOutcome.CardNotMoved -> "Перенесено карточек: ${end.done} из ${end.total}. " +
        "Не удалось изменить ${end.path}, проверьте файл и черновик. Проект не удалён."
    is RemovalOutcome.Restored -> if (end.renamed) "Прежнее имя занято. Восстановлено как ${end.path}"
        else "Восстановлено · ${end.path}"
    is RemovalOutcome.NotRestored -> "Не восстановлено" + (end.problem?.let { ". ${it.text}" }
        ?: (". Проверьте доступ к хранилищу" + if (end.folder.isEmpty()) "." else " и папку «${end.folder}»."))
    RemovalOutcome.NamesUnread -> "Не удалось проверить, нет ли проекта с таким именем. Ничего не изменено."
    is RemovalOutcome.ProjectExists ->
        "Проект «${end.project}» уже есть. Второе описание помешало бы работать с ним. Ничего не изменено."
    RemovalOutcome.Purged -> "Удалено навсегда"
    is RemovalOutcome.NotPurged -> "Удаление не подтверждено" + end.problem.advice
}

private val Moved?.text get() = if (this == null) "" else " Карточек перенесено в «$project»: $cards."
private val Problem?.advice get() = if (this == null) ". Проверьте доступ к хранилищу и повторите." else ". $text"

val Trashed.kind get() = when (type) {
    NoteKind.PROJECT -> "Проект"
    NoteKind.TASK -> "Задача"
    NoteKind.NOTE -> "Заметка"
}

/** Counters read well after a colon whatever the number is. */
val Impact.summary get() = "В корзину переместится только описание проекта. " +
    "Связанные задачи: $tasks, заметки: $notes. Они не удаляются" +
    if (targets.isEmpty()) " и останутся в проекте без описания." else ", выберите, что с ними сделать."

/** What was found, for the user who opens a vault again. */
val Backlog.summary get() =
    "Проекты: ${projectNotes.size} · задачи: $taskCount · записи и заметки: $noteCount"

/** A file that needs attention. Its row opens it, unless the trouble is a whole folder. */
class ProblemRow(val path: String, val title: String, val text: String) {
    val opens get() = path.endsWith(".md", true)
}

val Backlog.problems get() = unread.map { ProblemRow(it.path, fileTitle(it.path.substringAfterLast('/')), it.words.replaceFirstChar(Char::uppercase)) } +
    invalid.map { note ->
        ProblemRow(note.path, note.heading ?: fileTitle(note.version.address.name), when (note.issue) {
            Issue.HEADER, null -> "Свойства в начале файла не читаются"
            Issue.PROJECT -> "Проект не распознан, проверьте свойство project"
            Issue.STATUS -> "Статус не распознан, проверьте свойство status"
            Issue.PRIORITY -> "Приоритет не распознан, проверьте свойство priority"
        })
    }

/** Why Inbox notes cannot be assigned to the selected project. */
val Backlog.destinationHint get() = when (obstacle) {
    null -> null
    Obstacle.NO_DESCRIPTION -> "Создайте или выберите проект с описанием для разбора"
    Obstacle.SEVERAL_DESCRIPTIONS -> "У проекта несколько описаний: ${descriptions.joinToString { it.path }}. Оставьте одно."
    Obstacle.OTHER_SPELLING -> "Имя совпадает с другим описанием: ${descriptions.first().path}. Проверьте свойство project."
    Obstacle.BAD_NAME -> "Имя проекта не подходит для разбора. Уберите / и \\, пробелы по краям и лишнюю длину."
}

val TitleFlaw.text get() = when (this) {
    TitleFlaw.BLANK -> "Введите название"
    TitleFlaw.LONG -> "Не более 1024 символов"
    TitleFlaw.SEVERAL_LINES -> "Введите одну строку"
    TitleFlaw.BAD_SYMBOL -> "Уберите невидимые символы"
    TitleFlaw.SEPARATOR -> "В имени проекта нельзя / и \\"
    TitleFlaw.BAD_NAME -> "Недопустимое имя проекта"
    TitleFlaw.PROJECT_EXISTS -> "Проект с таким именем уже существует"
}

val PathFlaw.text get() = when (this) {
    PathFlaw.NO_NAME -> "Введите имя файла"
    PathFlaw.LONG_NAME -> "Имя файла слишком длинное"
    PathFlaw.NOT_A_PATH -> "Нужен путь от корня с расширением .md"
    PathFlaw.BAD_NAME -> "Недопустимое имя файла"
    PathFlaw.TRAILING_SPACE -> "Уберите пробел перед .md"
    PathFlaw.NOT_PORTABLE -> "Имя не начинается с точки и не содержит \" * : < > ? |"
    PathFlaw.SEPARATOR -> "В имени файла нельзя / и \\"
    PathFlaw.ONLY_CASE -> "В папке нельзя сменить только регистр букв. Выберите другое имя."
    PathFlaw.TAKEN -> "Этот путь занят. Измените имя файла."
}
