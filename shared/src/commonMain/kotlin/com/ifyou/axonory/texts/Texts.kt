package com.ifyou.axonory.texts

import com.ifyou.axonory.forms.PathFlaw
import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.views.*
import com.ifyou.axonory.workflow.*

// English words for what the core reports. An app may localize or override any of these values.
// No decision may depend on a text; typed values exist for that.

val Problem.text get() = "$path · $words"
private val Problem.words get() = when (reason) {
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
    Reason.RENAMED -> "saved as $target"
    Reason.STOPPED -> "reading stopped"
}

const val UNTITLED = "Untitled"

/** The title for every list, card and question. The technical name of a file never stands in for it. */
val KnowledgeNote.displayTitle get() = heading ?: UNTITLED
val Trashed.displayTitle get() = heading ?: UNTITLED

/** The title of an open note whose text cannot be described, as in the demo or during a conflict. */
fun fileTitle(name: String) = FileNames.readable(name) ?: UNTITLED

/** What a file is. A person who looks for a card in the folders sees which one it is. */
private val KnowledgeNote.kind get() = when {
    invalidHeader -> null
    type == "project" -> "Project description"
    inboxPreview != null -> "Inbox"
    else -> (if (type == "task") "Task · " else "Note · ") + (project ?: "no project")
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
    NoteRow(row.note, row.title, if (row.note.oddProject) "$place · Unrecognized project" else place)
}

fun folderTitle(folder: String) = if (folder.isEmpty()) "Root" else folder.replace("/", " / ")

private fun count(n: Int, singular: String, plural: String) = "$n " + if (n == 1) singular else plural

val Extent.text get() = (if (open == 0) "No open tasks" else count(open, "open task", "open tasks")) + " · " + notesCount(notes)
fun notesCount(n: Int) = if (n == 0) "no notes" else count(n, "note", "notes")

/** What a choice of a project does to the file. */
val KnowledgeNote.assignHint get() = (if (bare) "A properties header with the project name will be added at the top of the file."
    else "Only the project property will be updated in the file.") + " The text and folder stay the same."
fun assignedText(project: String, bare: Boolean = false) = "Moved to project \"$project\"" + added(bare)
private fun added(bare: Boolean) = if (bare) ". A properties header was added at the top of the file." else ""
const val NOT_ASSIGNED = "Project change not confirmed. The file may have changed or have an unsaved draft. Check it and retry."
fun filedText(task: Boolean, project: String, bare: Boolean = false) = (if (task) "Task" else "Note") + " in \"$project\"" + added(bare)

/** What an import, export or copy has left out or renamed. Empty when there is nothing to tell. */
val VaultResult.report get() = listOf(part("Skipped", skipped), part("Renamed", renamed))
    .filter { it.isNotEmpty() }.joinToString(" ")

private fun part(title: String, list: List<Problem>) = if (list.isEmpty()) "" else "$title: ${list.size}. " +
    list.take(5).joinToString("; ") { it.text } + if (list.size > 5) "; …" else ""

val OpenNotice.text get() = when (this) {
    OpenNotice.DRAFT_RESTORED -> "Draft restored"
    OpenNotice.DRAFT_LEFT -> "Could not remove applied draft"
    OpenNotice.FILE_MISSING -> "Conflict. File was deleted on disk. Choose what to keep."
    OpenNotice.FILE_CHANGED -> "Conflict. File was modified outside the app. Choose which version to keep."
    OpenNotice.CONFLICT_COPY -> "Conflict. Draft restored; edits will be saved separately."
}

private val SaveReply.text get() = when (this) {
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
    SaveReply.COPIED -> "Your text was saved as a separate note. The original keeps the disk version."
    SaveReply.COPIED_REMOVED -> "Your text was saved as a separate note. The original file is gone and its entry was removed."
    SaveReply.COPIED_UNSETTLED -> "Your text was saved as a separate note. Check the original note."
    SaveReply.NOT_COPIED -> "Could not create a copy. Copy the text manually."
    SaveReply.COPY_ONLY -> "Saved as a separate copy; original unchanged."
    SaveReply.CONFLICT_COPY -> "Conflict. Opened a separate copy."
    SaveReply.COPY_UNCONFIRMED -> "Could not confirm the copy. Draft kept."
    SaveReply.CONFLICT_COPY_UNCONFIRMED -> "Conflict. Could not confirm the copy. Draft kept."
}

val Outcome.message get() = reply.text + if (draftLeft) " Could not delete draft." else ""

const val STILL_READING = "Notes are still loading. Retry once the lists appear."

/** What is shown in place of the lists while a vault is read for the first time. */
fun readingText(done: Int, total: Int, stopped: Boolean) = when {
    stopped -> "Reading stopped" + (if (total > 0) " · $done of $total." else ".") + " Lists will appear once all notes are read."
    total > 0 -> "Reading notes · $done of $total"
    else -> "Reading notes…"
}

/** Empty after a confirmed command. */
val BoardResult.message get() = when (reply) {
    BoardReply.DONE, BoardReply.PENDING -> ""
    BoardReply.REFUSED -> refusal?.let { "Not confirmed: ${it.text}. List reloaded." }
        ?: "Change not confirmed. ${status.hint}List reloaded; check fields and draft."
    BoardReply.TAKEN ->
        "Entry not confirmed, though it may already be saved. Check Inbox. Different text will create a new entry."
    BoardReply.UNREAD -> problem?.let { "Could not read lists. ${it.text}. Open this note and choose a version." }
        ?: "Could not read lists. ${status.hint}Check the vault and retry."
}

private val Status.hint get() = when (this) {
    Status.ACCESS -> "Access to files denied. "
    Status.CONFLICT -> "Files have changed. "
    else -> ""
}

val Removed.message get() = when (val end = outcome) {
    is RemovalOutcome.Deleted -> "Moved to trash." + end.moved.text
    is RemovalOutcome.NotDeleted -> "Not deleted" + end.problem.advice + end.moved.text
    RemovalOutcome.CardsUnread -> "Could not read project cards. Nothing changed."
    RemovalOutcome.ProjectChanged -> "Project changed while the dialog was open. Nothing changed."
    is RemovalOutcome.CardNotMoved -> "Moved cards: ${end.done} of ${end.total}. " +
        "Could not update ${end.path}; check the file and draft. Project was not deleted."
    is RemovalOutcome.Restored -> if (end.renamed) "Previous name was taken. Restored as ${end.path}"
        else "Restored · ${end.path}"
    is RemovalOutcome.NotRestored -> "Not restored" + (end.problem?.let { ". ${it.text}" }
        ?: (". Check access to the vault" + if (end.folder.isEmpty()) "." else " and folder \"${end.folder}\"."))
    RemovalOutcome.NamesUnread -> "Could not check for existing project names. Nothing changed."
    is RemovalOutcome.ProjectExists ->
        "Project \"${end.project}\" already exists. A second description would conflict with it. Nothing changed."
    RemovalOutcome.Purged -> "Deleted permanently"
    is RemovalOutcome.NotPurged -> "Deletion not confirmed" + end.problem.advice
}

private val Moved?.text get() = if (this == null) "" else " Cards moved to \"$project\": $cards."
private val Problem?.advice get() = if (this == null) ". Check access to the vault and retry." else ". $text"

val Trashed.kind get() = when (type) {
    NoteKind.PROJECT -> "Project"
    NoteKind.TASK -> "Task"
    NoteKind.NOTE -> "Note"
}

/** Counters read well after a colon whatever the number is. */
val Impact.summary get() = "Only the project description will be moved to trash. " +
    "Linked tasks: $tasks, notes: $notes. They will not be deleted" +
    if (targets.isEmpty()) " and will remain in the project without a description." else "; choose what to do with them."

/** What was found, for the user who opens a vault again. */
val Backlog.summary get() =
    "Projects: ${projectNotes.size} · tasks: $taskCount · inbox & notes: $noteCount"

/** A file that needs attention. Its row opens it, unless the trouble is a whole folder. */
class ProblemRow(val path: String, val title: String, val text: String) {
    val opens get() = path.endsWith(".md", true)
}

val Backlog.problems get() = unread.map { ProblemRow(it.path, fileTitle(it.path.substringAfterLast('/')), it.words.replaceFirstChar(Char::uppercase)) } +
    invalid.map { note ->
        ProblemRow(note.path, note.heading ?: fileTitle(note.version.address.name), when (note.issue) {
            Issue.HEADER, null -> "Frontmatter properties cannot be read"
            Issue.PROJECT -> "Project not recognized; check the project property"
            Issue.STATUS -> "Status not recognized; check the status property"
            Issue.PRIORITY -> "Priority not recognized; check the priority property"
        })
    }

/** Why Inbox notes cannot be assigned to the selected project. */
val Backlog.destinationHint get() = when (obstacle) {
    null -> null
    Obstacle.NO_DESCRIPTION -> "Create or select a project with a description for triage"
    Obstacle.SEVERAL_DESCRIPTIONS -> "Multiple descriptions found: ${descriptions.joinToString { it.path }}. Keep only one."
    Obstacle.OTHER_SPELLING -> "Name conflicts with another description: ${descriptions.first().path}. Check the project property."
    Obstacle.BAD_NAME -> "Project name is invalid for triage. Remove / and \\, leading/trailing spaces, and excess length."
}

val TitleFlaw.text get() = when (this) {
    TitleFlaw.BLANK -> "Enter a title"
    TitleFlaw.LONG -> "Maximum 1024 characters"
    TitleFlaw.SEVERAL_LINES -> "Use a single line"
    TitleFlaw.BAD_SYMBOL -> "Remove invisible characters"
    TitleFlaw.SEPARATOR -> "Project name cannot contain / or \\"
    TitleFlaw.BAD_NAME -> "Invalid project name"
    TitleFlaw.PROJECT_EXISTS -> "A project with this name already exists"
}

val PathFlaw.text get() = when (this) {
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
