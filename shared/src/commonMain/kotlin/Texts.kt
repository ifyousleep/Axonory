package com.ifyou.axonory.texts

import com.ifyou.axonory.forms.PathFlaw
import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.views.*
import com.ifyou.axonory.workflow.*

// Russian words for what the core reports. An app may use its own words for any of these values.
// No decision may depend on a text, the typed values are there for that.

val Problem.text get() = "$path · " + when (reason) {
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
}

private const val UNTITLED = "Без названия"

/** The title for every list, card and question. The technical name of a file never stands in for it. */
val KnowledgeNote.displayTitle get() = heading ?: UNTITLED
val Trashed.displayTitle get() = heading ?: UNTITLED

/** The title of an open note whose text cannot be described, as in the demo or during a conflict. */
fun fileTitle(name: String) = FileNames.readable(name) ?: UNTITLED

/** A row of a folder. The detail is the name of the file, when the title alone would hide or confuse something. */
class FileRow(val item: Item, val title: String, val detail: String?)

fun fileRows(items: List<Item>): List<FileRow> {
    val titles = items.map { if (it.directory) it.name else it.heading ?: fileTitle(it.name) }
    val twins = items.indices.filter { !items[it].directory }.groupingBy { titles[it] }.eachCount()
    return items.mapIndexed { i, item ->
        val stem = FileNames.readable(item.name)
        val told = item.directory || twins.getValue(titles[i]) == 1 && (stem == null || stem == titles[i])
        FileRow(item, titles[i], item.name.takeUnless { told })
    }
}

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

/** Empty after a confirmed command. */
val BoardResult.message get() = when (reply) {
    BoardReply.DONE -> ""
    BoardReply.REFUSED -> refusal?.let { "Не подтверждено: ${it.text}. Список перечитан." } ?: "Нет подтверждения ($status). Список перечитан. Проверьте поля, ревизию и черновик."
    BoardReply.TAKEN ->
        "Нет подтверждения ($status). UUID уже занят. Проверьте Inbox и файлы. Другой текст создаст новую запись."
    BoardReply.UNREAD -> problem?.let { "Бэклог недоступен. ${it.text}. Откройте эту заметку и выберите версию." }
        ?: "Бэклог недоступен ($status). Проверьте файл, ревизию и черновик. Откройте бэклог снова."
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

val Backlog.problems get() = unread.map { it.text } + invalid.map { note ->
    "${note.path} · " + when (note.issue) {
        Issue.HEADER, null -> "Ошибка или неподдерживаемый YAML"
        Issue.PROJECT -> "Проверьте project"
        Issue.STATUS -> "Проверьте status"
        Issue.PRIORITY -> "Проверьте priority"
    }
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
    PathFlaw.TAKEN -> "Этот путь занят. Измените имя файла."
}
