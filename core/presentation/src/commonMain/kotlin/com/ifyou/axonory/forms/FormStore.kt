package com.ifyou.axonory.forms

import com.ifyou.axonory.cards.CardSteps
import com.ifyou.axonory.cards.CardStore
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TitleFlaw
import com.ifyou.axonory.knowledge.cards
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.Notes
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Feature
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.presentation.safely
import com.ifyou.axonory.presentation.store
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.window.Column
import com.ifyou.axonory.window.Leaving
import com.ifyou.axonory.window.Look
import com.ifyou.axonory.window.Page
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Reader
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.Screen
import com.ifyou.axonory.window.Seen
import com.ifyou.axonory.window.VaultSteps
import com.ifyou.axonory.window.WindowLabel
import com.ifyou.axonory.window.WindowState
import com.ifyou.axonory.window.WindowSteps
import com.ifyou.axonory.window.WindowStore
import com.ifyou.axonory.window.above
import com.ifyou.axonory.window.held
import com.ifyou.axonory.workflow.CreateNote
import com.ifyou.axonory.workflow.CreateProject
import com.ifyou.axonory.workflow.CreateTask
import com.ifyou.axonory.workflow.WorkflowCommand
import kotlin.uuid.Uuid

sealed interface FormKind {
    data object Task : FormKind
    data object Project : FormKind
    data object Note : FormKind

    /** An empty folder. Its name is the title, and its project only tells from where the form was opened. */
    data object Folder : FormKind
    data class Move(val version: Version) : FormKind
}

/** One form for a new task, project, note or folder and for moving a note.
 * It keeps its vault, version and key: the window may show something else by now, and a retry must not make a twin. */
data class Form(
    val kind: FormKind,
    val vault: String,
    val id: String = Uuid.random().toString(),
    val title: String = "",
    val project: String? = null,
    val priority: Priority? = null,
    val folder: String = "",
    /** The file name typed by the user. Until then it follows the title. */
    val custom: String? = null,
    /** The note that goes to the new project right after its creation. */
    val assign: String? = null,
    /** The name is typed together with its folder, as a path from the root. */
    val path: Boolean = false,
    /** The record of the Inbox that waits for the new project. The window stays with it. */
    val entry: String? = null,
) {
    val label get() = CardRules.label(title)

    /** What the title proposes. A typed name has its folder already, so only the proposal gets one here. */
    private val suggested: String get() {
        val name = CardRules.suggestedName(title, project.takeIf { kind == FormKind.Task })
        return if (path && name.isNotEmpty()) Paths.child(folder, name) else name
    }
    val name get() = custom ?: suggested
    val target get() = when {
        kind == FormKind.Folder -> if (label.isEmpty()) "" else Paths.child(folder, label)
        path -> name.trim()
        else -> CardRules.fileName(name).let { if (it.isEmpty()) "" else Paths.child(folder, it) }
    }

    /** A file without properties. Everything else is a card, whose name has stricter rules. */
    val plain get() = kind is FormKind.Move || (kind == FormKind.Note && project == null)
}

/** The project cannot take the record. */
enum class ProjectFlaw { CLOSED, NONE }

/** What stops the form, next to the field it is about. */
class Flaws(val title: TitleFlaw?, val project: ProjectFlaw?, val file: PathFlaw?, val folder: FolderFlaw? = null)

/** Why nothing was confirmed. Words are those of a step that has failed. */
class Refusal(val made: KnowledgeNote?, val lists: BoardResult?, val file: VaultResult?, val project: ProjectFlaw?, val words: String)

/** Paths of all folders but the root. */
class Folders(val paths: List<String>)

data class FormState(val form: Form? = null, val refused: Refusal? = null, val folders: Folders = Folders(emptyList()))

sealed interface FormIntent {
    /** Custom is the proposed name of a file without a title. */
    class Propose(val kind: FormKind, val title: String, val assign: String?, val custom: String?, val entry: String? = null) : FormIntent

    /** The open note gets another name or folder. */
    data object Move : FormIntent

    /** The same after a file was dropped on a folder. */
    class Carry(val file: String, val folder: String) : FormIntent

    /** A field that is going away may still report its text and must not bring a closed form back. */
    class Edit(val form: Form) : FormIntent
    class Submit(val form: Form) : FormIntent

    /** Opens what an unconfirmed attempt has made after all. */
    class Open(val note: KnowledgeNote) : FormIntent
    data object Close : FormIntent
}

sealed interface FormLabel {
    data object Created : FormLabel

    /** The new folder is there. */
    class Founded(val path: String) : FormLabel

    /** Right before the window shows the file at its new path. */
    class Moving(val from: String, val to: String) : FormLabel
    data object Written : FormLabel

    /** The file is there, but the window could not be read again. */
    data object Unread : FormLabel
    data object Refused : FormLabel

    /** The note has changed outside, so its name stays. The user has not seen the new text yet. */
    data object Changed : FormLabel

    /** The dropped note has something unsaved. */
    data object Unsettled : FormLabel
}

/** What a form may tell before it is sent. The core checks everything again. */
class Filling(private val window: WindowState, private val form: Form) {
    /** An unconfirmed attempt may still have made the file. Its key stops every further attempt. */
    val made get() = window.board?.note(form.id)

    val flaws: Flaws get() {
        if (made != null) return Flaws(null, null, null) // the file is there, nothing to correct
        val board = window.board
        if (form.kind == FormKind.Folder) return Flaws(null, null, null, CardRules.folderFlaw(form.label, form.folder, board))
        val card = form.kind == FormKind.Task || form.kind == FormKind.Note
        val project = when {
            !card || board == null -> null
            form.project != null -> ProjectFlaw.CLOSED.takeIf { window.receiving(form.project) == null }
            else -> ProjectFlaw.NONE.takeIf { form.kind == FormKind.Task && window.receivers.isEmpty() }
        }
        return Flaws(
            if (form.kind is FormKind.Move) null else CardRules.titleFlaw(form.title, form.kind == FormKind.Project, board),
            project,
            file,
        )
    }

    /** The folders above a new one that will be made together with it. The user sees them before. */
    val parents: List<String> get() {
        val known = window.board?.folders?.toSet() ?: return emptyList()
        return if (form.kind != FormKind.Folder || form.folder.isEmpty()) emptyList() else (above(form.folder) + form.folder) - known
    }

    /** The new folder is going to lie outside the project that asks for it, so until it has a note only the files show it. */
    val apart: Boolean get() = form.kind == FormKind.Folder && form.project != null && form.target.isNotEmpty() &&
        window.board?.let { it.project == form.project && !it.reaches(form.target) } == true

    private val file: PathFlaw? get() {
        // The folder has its own field here, so a separator can only be a mistake.
        if (!form.path && form.name.any { it in "/\\" }) return PathFlaw.SEPARATOR
        val moving = (form.kind as? FormKind.Move)?.version
        // The vault itself knows best what a plain file may be called.
        val lenient = form.path && form.plain
        return CardRules.pathFlaw(
            form.vault,
            form.target,
            strict = !lenient,
            portable =
            !lenient && (form.path || window.vault?.portable == true),
            window.board.takeUnless { lenient },
            moving,
        )
    }

    val ready: Boolean get() {
        val flaws = flaws
        val hasFlaw = made != null || flaws.title != null || flaws.project != null || flaws.file != null || flaws.folder != null
        if (hasFlaw || form.target.isEmpty()) return false
        return when (form.kind) {
            FormKind.Task -> form.label.isNotEmpty() && form.project != null &&
                window.receiving(form.project) != null

            FormKind.Project, FormKind.Folder -> form.label.isNotEmpty()

            FormKind.Note -> form.project == null || (form.label.isNotEmpty() && window.receiving(form.project) != null)

            is FormKind.Move -> form.kind.version.address.path != form.target
        }
    }
}

/** New tasks, projects and notes, and another name for a note. Untitled names the file of a note that has no words of its own.
 * Recent is the project of the previous record, the likely one for a new task. */
class FormStore(window: WindowStore, cards: CardStore, recent: () -> String?, untitled: () -> String) :
    Feature<FormIntent, FormState, FormLabel>(
        store("Forms", FormState(), { FormSteps(window.steps, cards.steps, recent, untitled) }) {
            when (it) {
                is Filled.Shown -> copy(form = it.form, refused = if (it.fresh) null else refused)
                is Filled.Refused -> copy(refused = it.refusal)
                is Filled.Read -> copy(folders = it.folders)
            }
        },
    )

private sealed interface Filled {
    class Shown(val form: Form?, val fresh: Boolean = true) : Filled
    class Refused(val refusal: Refusal?) : Filled
    class Read(val folders: Folders) : Filled
}

private class FormSteps(
    window: WindowSteps,
    private val cards: CardSteps,
    private val recent: () -> String?,
    private val untitled: () -> String,
) : VaultSteps<FormIntent, FormState, Filled, FormLabel>(window) {
    private val desk = window.desk

    /** Another vault has folders of its own. */
    override fun forget() {
        dispatch(Filled.Shown(null))
        dispatch(Filled.Read(Folders(emptyList())))
    }

    override fun executeIntent(intent: FormIntent) = when (intent) {
        is FormIntent.Propose -> propose(intent.kind, intent.title, intent.assign, intent.custom, intent.entry)
        FormIntent.Move -> move()
        is FormIntent.Carry -> carry(intent.file, intent.folder)
        is FormIntent.Edit -> if (state.form?.id == intent.form.id) dispatch(Filled.Shown(intent.form, fresh = false)) else Unit
        is FormIntent.Submit -> submit(intent.form)
        is FormIntent.Open -> open(intent.note)
        FormIntent.Close -> dispatch(Filled.Shown(null))
    }

    private fun propose(kind: FormKind, title: String, assign: String?, custom: String?, entry: String? = null) {
        val now = window.now
        val vault = window.services?.vault ?: return
        if (desk.busy || !now.working) return
        val project = likely(kind, now)
        var form = Form(
            kind,
            vault.key,
            title = title,
            assign = assign,
            entry = entry,
            path = !now.columns,
            custom = custom,
            project = project,
            folder = around(kind, project, now).orEmpty(),
        )
        if (kind is FormKind.Move) {
            val version = kind.version
            // A technical name gives way to a proposal, which the user sees before anything is renamed.
            val note = desk.document?.takeIf { it.version == version }?.describe() ?: now.board?.note(version.noteId)
            val name = note?.let {
                CardRules.filedName(it.heading ?: untitled(), it.project.takeIf { _ -> it.kind == NoteKind.TASK }, version, now.board)
            } ?: version.address.name
            val folder = version.address.folder
            form = if (form.path) form.copy(custom = Paths.child(folder, name)) else form.copy(folder = folder, custom = name)
        }
        if (!now.columns) {
            window.quiet()
            desk.message = ""
        }
        dispatch(Filled.Shown(form))
        if (now.columns || kind == FormKind.Folder) {
            desk.aside(
                safely({ vault.notes.folders().orEmpty() }) {
                    if (window.services?.vault === vault) dispatch(Filled.Read(Folders(it)))
                },
            )
        }
    }

    /** A note may stay without a project, so nothing is guessed for it. */
    private fun likely(kind: FormKind, now: WindowState): String? {
        val here = now.place?.project?.takeIf { it in now.receivers }
        return when (kind) {
            FormKind.Task -> if (now.place?.project != null) here else recent()?.takeIf { it in now.receivers }
            FormKind.Note, FormKind.Folder -> here
            FormKind.Project, is FormKind.Move -> null
        } ?: now.receivers.singleOrNull().takeIf { kind == FormKind.Task }
    }

    /** The open folder, or the one where the project keeps its own. */
    private fun around(kind: FormKind, project: String?, now: WindowState): String? = when {
        kind == FormKind.Folder -> now.place?.inside ?: now.listed?.folderRoot?.takeIf { project != null }
        now.place?.route is Route.Notes -> now.place.inside.takeIf { kind == FormKind.Note && project != null }
        now.columns -> now.place?.inside
        else -> null
    }

    private fun move() {
        val version = desk.document?.version ?: return
        if (!desk.locked) propose(FormKind.Move(version), "", null, null)
    }

    private fun carry(file: String, folder: String) {
        val home = Paths.parent(file)
        val blocked = !window.now.working || desk.busy || state.form != null
        if (blocked || home == folder) return
        window.go(Place(Route.Folder(home), Pick.Note(file))) {
            val document = desk.document
            if (document == null || desk.locked || document.id.path != file) return@go publish(FormLabel.Unsettled)
            move()
            // Dragging asks for another folder only.
            state.form?.let { dispatch(Filled.Shown(it.copy(folder = folder, custom = document.id.name))) }
        }
    }

    private fun submit(form: Form) {
        val now = window.now
        val place = now.place ?: return
        val canSubmit = !desk.busy && now.working && form.vault == now.vault?.key
        if (!canSubmit || !Filling(now, form).ready) return
        if (form.kind == FormKind.Folder) return found(form, now)
        val destination = Paths.document(form.vault, form.target) ?: return
        dispatch(Filled.Refused(null))
        window.quiet()
        val project = form.project?.let { it to (now.receiving(it) ?: return) }
        val card = Pick.Card(form.id)
        when (form.kind) {
            FormKind.Task -> finish(
                form,
                CreateTask(destination, checkNotNull(project).second, form.label, form.priority, form.id),
                Place(Route.Project(project.first), card.takeIf { now.columns }),
            )

            FormKind.Project -> finish(
                form,
                CreateProject(destination, form.label, form.id),
                when {
                    form.entry != null -> place
                    form.assign == null -> Place(Route.Project(form.label))
                    now.columns -> place
                    else -> Place(Route.Notes(form.label))
                },
            )

            FormKind.Note -> if (project == null) {
                write(form, null)
            } else {
                // The open folder stays when the note goes there.
                val folder = (place.route as? Route.Notes)?.takeIf { it.name == project.first }?.folder
                    ?.takeIf { it.path == Paths.parent(form.target) }
                val next = Place(Route.Notes(project.first, folder), card)
                finish(form, CreateNote(destination, project.second, form.label, form.id), next)
            }

            FormKind.Folder -> Unit

            is FormKind.Move -> write(form, form.kind.version)
        }
    }

    /** The window stays where it is, also with an open note, so that several folders can be made in a row. */
    private fun found(form: Form, now: WindowState) {
        val services = window.services ?: return
        val reader = window.reader() ?: return
        val place = now.place ?: return
        val parents = Filling(now, form).parents.isNotEmpty()
        dispatch(Filled.Refused(null))
        window.quiet()
        val lists = place.copy(source = false, pick = place.pick.takeUnless { it is Pick.Note || place.opensText })
        desk.run(Attempt.CREATE_FOLDER, {
            val result = services.vault.notes.createFolder(form.target, parents)
            result to runCatching { reader.read(lists, Look.GLANCE).copy(branches = reader.tree().takeIf { now.columns }) }.getOrNull()
        }, failed = { if (window.services === services) refuse() }) { (result, screen) ->
            if (window.services !== services) return@run
            // A refusal may come from a folder that the lists did not know yet.
            if (screen != null) {
                window.see(Seen.Took(screen))
                window.now.place?.let { window.see(Seen.Placed(window.now.held(it, desk.document != null))) }
            }
            if (result.status != Status.OK) return@run refuse(file = result)
            dispatch(Filled.Shown(null))
            val row = when (val route = window.now.place?.route) {
                is Route.Folder -> form.label.takeIf { route.path == form.folder }
                is Route.Notes -> window.now.listed?.folderRows(route.folder?.path)?.find { it.path == form.target }?.path
                else -> null
            }
            row?.let { window.see(Seen.Added(it)) }
            window.focus(Column.LIST)
            publish(if (screen == null) FormLabel.Unread else FormLabel.Founded(form.target))
        }
    }

    private fun finish(form: Form, command: WorkflowCommand, next: Place) =
        window.commands.run(command, next, Attempt.CREATE, failed = { refuse() }) { refused ->
            if (refused != null) {
                val filling = Filling(window.now, form)
                return@run refuse(filling.made, refused, project = filling.flaws.project)
            }
            dispatch(Filled.Shown(null))
            window.focus(if (next.opensText || form.entry != null) Column.DETAIL else Column.LIST)
            publish(FormLabel.Created)
            form.assign?.let { assign(it, form.label) }
            form.entry?.let { window.tell(WindowLabel.Founded(form.label, it)) }
        }

    private fun assign(id: String, project: String) =
        cards.assign(id, project, if (window.now.columns) null else Place(Route.Notes(project)))

    private fun refuse(made: KnowledgeNote? = null, lists: BoardResult? = null, file: VaultResult? = null, project: ProjectFlaw? = null) {
        dispatch(Filled.Refused(Refusal(made, lists, file, project, desk.message)))
        desk.message = ""
        publish(FormLabel.Refused)
    }

    private fun open(note: KnowledgeNote) {
        val project = note.project ?: return
        val waiting = state.form?.assign
        val entry = state.form?.entry
        dispatch(Filled.Shown(null))
        if (entry != null) return window.tell(WindowLabel.Founded(project, entry))
        // The project was asked for by a note that wants to be in it.
        if (waiting != null) return assign(waiting, project)
        window.go(
            Place(
                if (note.plain) Route.Notes(project) else Route.Project(project),
                Pick.Card(note.version.noteId).takeIf { note.kind != NoteKind.PROJECT },
            ),
            Column.LIST,
        )
    }

    /** What came of a file: a place to show, or the reason why it was not written, or the note as somebody else has left it. */
    private class End(val screen: Screen? = null, val problem: VaultResult? = null, val changed: Page? = null)

    private fun executeWrite(
        notes: Notes,
        reader: Reader,
        path: String,
        text: String,
        moving: Version?,
        next: Place,
        document: Document?,
        whole: Boolean,
        leaving: Leaving?,
    ): End {
        val free = notes.read(path).document == null
        val result = if (moving == null) notes.create(path, text) else notes.rename(moving, path)
        // The confirmation may be lost after the write. A path that was free and now holds this very note is the answer.
        val found = if (result.status != Status.OK && free) notes.read(path).document else null
        val there = if (moving == null) found?.body == text else found?.version?.noteId == moving.noteId
        if (result.status != Status.OK && !there) {
            // No other path helps when the note itself was changed outside. Its editor shows the choices.
            val current = document?.let { reader.page(it.id.path, whole) }
            val changedOutside = current != null && (current.document.conflict || current.document.version != moving)
            return if (changedOutside) End(changed = current) else End(problem = result)
        }
        leaving?.save()
        return End(runCatching { reader.read(next, Look.GLANCE, whole = whole) }.getOrNull())
    }

    private fun write(form: Form, moving: Version?) {
        val services = window.services ?: return
        val now = window.now
        val notes = services.vault.notes
        val reader = window.reader() ?: return
        val place = now.place ?: return
        val document = desk.document.takeIf { moving != null && it?.version == moving }
        val leaving = if (moving == null) Leaving(window) else null
        val whole = document?.source == true
        val path = form.target
        val text = if (form.label.isEmpty()) "" else "# ${form.label}\n"
        // Behind a single screen there is a list that the note was opened from.
        val next = if (moving != null && !now.columns && place.route !is Route.Folder) {
            place
        } else {
            Place(Route.Folder(Paths.parent(path)), Pick.Note(path))
        }
        desk.run(if (moving == null) Attempt.CREATE else Attempt.RENAME, {
            executeWrite(notes, reader, path, text, moving, next, document, whole, leaving)
        }, failed = { if (window.services === services) refuse() }) { end ->
            if (window.services !== services) return@run
            if (end.problem != null) return@run refuse(file = end.problem)
            dispatch(Filled.Shown(null))
            when {
                end.changed != null -> {
                    desk.show(end.changed, kept = false)
                    window.page.again()
                    if (!end.changed.document.conflict) publish(FormLabel.Changed)
                }

                end.screen == null -> {
                    window.see(Seen.Placed(place.list))
                    desk.show(null, kept = false)
                    window.page.close()
                    publish(FormLabel.Unread)
                }

                else -> {
                    if (moving != null) publish(FormLabel.Moving(moving.address.path, path))
                    window.show(end.screen, kept = moving != null, writes = moving == null)
                    window.focus(Column.DETAIL)
                    publish(FormLabel.Written)
                }
            }
        }
    }
}
