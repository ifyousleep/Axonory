package com.ifyou.axonory.texts

import com.ifyou.axonory.editor.SaveFailure
import com.ifyou.axonory.forms.Filling
import com.ifyou.axonory.forms.FolderFlaw
import com.ifyou.axonory.forms.Form
import com.ifyou.axonory.forms.PathFlaw
import com.ifyou.axonory.knowledge.FileNames
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.knowledge.TitleFlaw
import com.ifyou.axonory.notes.OpenNotice
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.notes.SaveReply
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.search.SearchKind
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.nfc
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardReply
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.views.Extent
import com.ifyou.axonory.views.Impact
import com.ifyou.axonory.views.LinkWay
import com.ifyou.axonory.views.Obstacle
import com.ifyou.axonory.views.Removed
import com.ifyou.axonory.workflow.Moved
import com.ifyou.axonory.workflow.RemovalOutcome
import com.ifyou.axonory.workflow.Trashed

// User-facing strings from the shared core, delegated to AxonoryTexts.current (English by default, Russian when selected).
// No decision may depend on a text; typed values exist for that.

val Problem.text get() = "$path · $words"
private val Problem.words get() = AxonoryTexts.current.reasonWords(reason, target)

val UNTITLED: String get() = AxonoryTexts.current.untitled

/** The title for every list, card and question. The technical name of a file never stands in for it. */
val KnowledgeNote.displayTitle get() = heading ?: UNTITLED
val Trashed.displayTitle get() = heading ?: UNTITLED

/** The title of an open note whose text cannot be described, as in the demo or during a conflict. */
fun fileTitle(name: String) = FileNames.readable(name) ?: UNTITLED

/** What a file is. A person who looks for a card in the folders sees which one it is. */
private val KnowledgeNote.kindLabel: String? get() {
    val t = AxonoryTexts.current
    return when {
        invalidHeader -> null
        kind == NoteKind.PROJECT -> t.kindProject
        inboxPreview != null -> t.kindInbox
        else -> (if (kind == NoteKind.TASK) t.kindTaskPrefix else t.kindNotePrefix) + (project ?: t.noProject)
    }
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
        val told = item.directory || (twins.getValue(titles[i]) == 1 && tells(titles[i], item.name))
        FileRow(item, titles[i], listOfNotNull(item.name.takeUnless { told }, item.note?.kindLabel).joinToString(" · ").ifEmpty { null })
    }
}

/** A note among notes of the same project, or among those without one. */
class NoteRow(val note: KnowledgeNote, val title: String, val detail: String?)

/** The page tells the folder, so the detail is only a name of a file that the title does not tell. */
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
    NoteRow(row.note, row.title, if (row.note.oddProject) "$place · ${AxonoryTexts.current.unrecognizedProject}" else place)
}

/** The notes of a project in one list. The detail tells the folder as the project sees it: nothing for its own one. */
fun projectRows(notes: List<KnowledgeNote>, root: String?): List<NoteRow> {
    val home = root ?: notes.map { it.version.address.folder }.distinct().singleOrNull()
    return noteRows(notes).map { row ->
        val folder = row.note.version.address.folder
        val place = when {
            folder == home -> null
            !home.isNullOrEmpty() && folder.startsWith("$home/") -> folderTitle(folder.substring(home.length + 1))
            else -> folderTitle(folder)
        }
        NoteRow(row.note, row.title, listOfNotNull(place, row.detail).joinToString(" · ").ifEmpty { null })
    }
}

fun folderTitle(folder: String) = if (folder.isEmpty()) AxonoryTexts.current.root else folder.replace("/", " / ")

val Extent.text get() = AxonoryTexts.current.extent(open, notes)
fun notesCount(n: Int) = AxonoryTexts.current.notesCount(n)
fun openCount(n: Int) = AxonoryTexts.current.openCount(n)
fun discoveredFiles(n: Int) = AxonoryTexts.current.discoveredFiles(n)
fun waitingCount(n: Int) = AxonoryTexts.current.waitingCount(n)

/** How far the selected project has come. */
val Backlog.progressText get() = AxonoryTexts.current.doneCount(doneTasks.size, totalTasks)

/** What a choice of a project does to the file. */
val KnowledgeNote.assignHint get() = AxonoryTexts.current.assignHint(bare)
fun assignedText(project: String, bare: Boolean = false) = AxonoryTexts.current.assigned(project, bare)
val NOT_ASSIGNED: String get() = AxonoryTexts.current.notAssigned
fun filedText(task: Boolean, project: String, bare: Boolean = false) = AxonoryTexts.current.filed(task, project, bare)

/** What stands next to a link that opens nothing. Null for all others. */
val LinkWay.sign: String? get() = AxonoryTexts.current.linkSign(state)

/** Why the link with this name has opened nothing. */
fun LinkWay.obstacle(name: String) = AxonoryTexts.current.linkObstacle(state, name, paths.joinToString(", "))

/** The note was opened, but not where the link leads. */
fun noSectionText(heading: String) = AxonoryTexts.current.noSection(heading)

/** Name: the file is back in the Inbox under it, because the former one could not be restored. */
fun returnedText(name: String?) = AxonoryTexts.current.returned(name)

/** Why an entry could not go back to the Inbox. Again: no change of it is known, so the files were the obstacle. */
fun unreturnedText(refused: BoardResult, again: Boolean): String {
    val t = AxonoryTexts.current
    val reason = refused.refusal?.text ?: when {
        !again -> t.changedSince
        refused.board == null -> t.listsUnread
        else -> t.filesUnwritten
    }
    return t.unreturned(reason)
}

/** What an import, export or copy has left out or renamed. Empty when there is nothing to tell. */
val VaultResult.report: String get() {
    val t = AxonoryTexts.current
    return listOf(part(t.skipped, skipped), part(t.renamed, renamed))
        .filter { it.isNotEmpty() }.joinToString(" ")
}

private fun part(title: String, list: List<Problem>) = if (list.isEmpty()) {
    ""
} else {
    "$title: ${list.size}. " +
        list.take(5).joinToString("; ") { it.text } + if (list.size > 5) "; …" else ""
}

val OpenNotice.text get() = AxonoryTexts.current.openNotice(this)

private fun sentence(text: String) = if (text.isEmpty() || text.last() in ".!?") text else "$text."

private fun saveMessage(reply: SaveReply, draftLeft: Boolean): String {
    val base = AxonoryTexts.current.saveReply(reply)
    return if (draftLeft) "${sentence(base)}${AxonoryTexts.current.deletedDraftFailed}" else base
}

val Outcome.message get() = saveMessage(reply, draftLeft)
val SaveFailure.message get() = saveMessage(reply, draftLeft)

val STILL_READING: String get() = AxonoryTexts.current.stillReading

/** What is shown in place of the lists while a vault is read for the first time. */
fun readingText(done: Int, total: Int, stopped: Boolean) = AxonoryTexts.current.reading(done, total, stopped)

/** Empty after a confirmed command. */
val BoardResult.message: String get() {
    val t = AxonoryTexts.current
    return when (reply) {
        BoardReply.DONE, BoardReply.PENDING -> ""

        BoardReply.REFUSED -> t.boardRefused(refusal?.text, status.hint)

        BoardReply.TAKEN -> t.boardTaken

        BoardReply.UNREAD -> problem?.let { "${t.boardUnreadPrefix}${it.text}${t.boardUnreadSuffix}" }
            ?: "${t.boardUnreadPrefix}${status.hint}${t.checkVaultRetry}"
    }
}

private val Status.hint get() = when (this) {
    Status.ACCESS -> AxonoryTexts.current.statusAccessHint
    Status.CONFLICT -> AxonoryTexts.current.statusConflictHint
    else -> ""
}

val Removed.message: String get() {
    val t = AxonoryTexts.current
    return when (val end = outcome) {
        is RemovalOutcome.Deleted -> t.deletedToTrash + end.moved.text

        is RemovalOutcome.NotDeleted -> t.notDeleted + (if (end.moved != null) sentence(end.problem.advice) else end.problem.advice) +
            end.moved.text

        RemovalOutcome.CardsUnread -> t.cardsUnread

        RemovalOutcome.ProjectChanged -> t.projectChanged

        is RemovalOutcome.CardNotMoved -> t.cardNotMoved(end.done, end.total, end.path)

        is RemovalOutcome.Restored -> t.restored(end.path, end.renamed)

        is RemovalOutcome.NotRestored -> t.notRestored(end.problem?.text, end.folder)

        RemovalOutcome.NamesUnread -> t.namesUnread

        is RemovalOutcome.ProjectExists -> t.projectExists(end.project)

        RemovalOutcome.Purged -> t.purged

        is RemovalOutcome.NotPurged -> t.notPurged + end.problem.advice
    }
}

private val Moved?.text get() = if (this == null) "" else AxonoryTexts.current.movedCards(project, cards)
private val Problem?.advice get() = if (this == null) AxonoryTexts.current.checkVaultAccess else ". $text"

val Trashed.kind get() = when (type) {
    NoteKind.PROJECT -> AxonoryTexts.current.trashKindProject
    NoteKind.TASK -> AxonoryTexts.current.trashKindTask
    NoteKind.NOTE -> AxonoryTexts.current.trashKindNote
}

val Impact.summary get() = AxonoryTexts.current.impactSummary(tasks, notes, targets.isNotEmpty())

val Backlog.summary get() = AxonoryTexts.current.backlogSummary(projectNotes.size, taskCount, noteCount)

/** A file that needs attention. Its row opens it, unless the trouble is a whole folder. */
class ProblemRow(val path: String, val title: String, val text: String) {
    val opens get() = path.endsWith(".md", true)
}

val Backlog.problems get() = unread.map {
    ProblemRow(it.path, fileTitle(it.path.substringAfterLast('/')), it.words.replaceFirstChar(Char::uppercase))
} +
    invalid.map { note ->
        ProblemRow(note.path, note.heading ?: fileTitle(note.version.address.name), AxonoryTexts.current.issueText(note.issue))
    }

/** Why Inbox notes cannot be assigned to the selected project. */
val Backlog.destinationHint: String? get() {
    val t = AxonoryTexts.current
    return when (obstacle) {
        null -> null
        Obstacle.NO_DESCRIPTION -> t.obstacleNoDescription
        Obstacle.SEVERAL_DESCRIPTIONS -> t.obstacleSeveralDescriptions(descriptions.joinToString { it.path })
        Obstacle.OTHER_SPELLING -> t.obstacleOtherSpelling(descriptions.first().path)
        Obstacle.BAD_NAME -> t.obstacleBadName
    }
}

val TitleFlaw.text get() = AxonoryTexts.current.titleFlaw(this)

val PathFlaw.text get() = AxonoryTexts.current.pathFlaw(this)

val FolderFlaw.text get() = AxonoryTexts.current.folderFlaw(this)

/** What else happens to a new folder that the user may not expect. */
fun folderHints(form: Form, filling: Filling): List<String> = listOfNotNull(
    filling.parents.takeIf { it.isNotEmpty() }?.let { AxonoryTexts.current.folderParents(it) },
    form.project?.takeIf { filling.apart }?.let { AxonoryTexts.current.folderApart(it) },
)
fun folderCreatedText(path: String) = AxonoryTexts.current.folderCreated(path)

fun searchPartialHint(indexed: Int, total: Int) = AxonoryTexts.current.searchPartialHint(indexed, total)
fun searchStale(path: String) = AxonoryTexts.current.searchStale(path)
fun searchResultCount(shown: Int, total: Int) = AxonoryTexts.current.searchResultCount(shown, total)
val SearchKind.label get() = AxonoryTexts.current.searchKindLabel(this)
