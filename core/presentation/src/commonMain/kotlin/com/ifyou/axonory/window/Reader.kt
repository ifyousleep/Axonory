package com.ifyou.axonory.window

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.FolderBatch
import com.ifyou.axonory.notes.Notes
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.views.LinkWays
import com.ifyou.axonory.views.plainWays
import com.ifyou.axonory.workflow.TrashList

/** Why the window does not show the row that was asked for. */
enum class Miss {
    PROJECT,
    TASK,
    ENTRY,

    /** The card has changed while it was opened. */
    CHANGED,

    /** The file of the card must be sorted out first. */
    FILE,
    NOTE,
}

/** Everything one step reads away from the main thread. The window changes only after all of it succeeded. */
internal data class Screen(
    val place: Place,
    val files: Listing = Listing(emptyList()),
    val folders: Map<String, Listing> = emptyMap(),
    /** Read with a folder only. The sidebar shows no tree before one is opened. */
    val branches: Tree? = null,
    val page: Page? = null,
    val result: BoardResult? = null,
    val details: Details? = null,
    val trash: TrashList? = null,
    val miss: Miss? = null,
    val path: String? = null,
    /** Notes with unsaved text. Null when they were not looked for or could not be told. */
    val drafts: Set<String>? = null,
    /** The same note to read, if the window shows it so. */
    val text: Details? = null,
)

/** A longer text opens in the editor. Its page would keep the window waiting. */
const val PAGE_LIMIT = 300_000

/** How the lists are read for a place: not at all, as they were confirmed last, or with every file. */
internal enum class Look { NONE, GLANCE, FILES }

internal val Document.unsettled get() = conflict || initial != body

/** Tells the notes apart. A file of the demo has only its path. */
internal val Document.key get() = version?.noteId ?: id.path

/** The files of a vault as the window needs them. Known and scope are those of the window when the step began. */
internal class Reader(
    private val notes: Notes,
    private val scenarios: BoardController?,
    private val columns: Boolean,
    private val known: Backlog? = null,
    private val scope: String? = null,
    private val pages: Boolean = false,
    /** The text on the screen. When it is read again, the same lines of it stay hidden. */
    private val open: Document? = null,
) {
    fun glance(project: String?) = scenarios?.glance(project ?: scope)
    fun drafts() = scenarios?.drafts()

    fun page(path: String, whole: Boolean = false, fitting: Fitting = Fitting.NONE): Page {
        val document = checkNotNull((if (whole) notes.readSource(path) else notes.read(path)).checked().document)
        val note = document.describe()
        return Page(fitting.of(document, note), note)
    }

    fun files(folder: String) = Listing(notes.list(folder).checked().items)

    /** A cached preview may precede a change discovered by the board. Read just those folders again.
     * Compare the whole note, not only its version (outside text can change while a draft keeps the version). */
    fun retained(cached: Map<String, Listing>, board: Backlog?, drafts: Set<String>? = null): Map<String, Listing> {
        if (cached.isEmpty() || board == null) return cached
        val notes = board.folderNotes(cached.keys)
        return cached.filter { (folder, listing) ->
            val items = listing.items ?: return@filter false
            val indexed = notes[folder].orEmpty().associateBy { it.version.noteId }
            val listed = items.mapNotNull { it.note }.associateBy { it.version.noteId }
            listed == indexed && (
                drafts == null || items.all { item ->
                    item.note?.let { item.hasDraft == (it.version.noteId in drafts) } ?: true
                }
                )
        }
    }

    /** The open folder and those below the place, read again unless already in [known]. */
    fun listed(place: Place, known: Map<String, Listing> = emptyMap()): Seen.Listed {
        val openPath = (place.route as? Route.Folder)?.path
        val open = openPath?.let { path -> known[path]?.takeIf { it.items != null } ?: files(path) }
        return Seen.Listed(open, folders(place, open, known))
    }

    /** A folder below that cannot be read stops nothing. It says so when the way back leads there. */
    private fun folders(place: Place, open: Listing?, known: Map<String, Listing> = emptyMap()): Map<String, Listing> {
        if (columns || scenarios == null) return emptyMap()
        val wanted = place.folders
        if (wanted.isEmpty()) return emptyMap()
        val cached = mutableMapOf<String, Listing>()
        val missing = mutableListOf<String>()
        for (path in wanted) {
            val found = open?.takeIf { place.route == Route.Folder(path) } ?: known[path]?.takeIf { it.items != null }
            if (found != null) cached[path] = found else missing += path
        }
        if (missing.isNotEmpty()) {
            val batch = (notes as? FolderBatch)?.let { runCatching { it.listAll(missing) }.getOrNull() }
            for (path in missing) {
                cached[path] = batch?.get(path)?.let { res ->
                    runCatching { Listing(res.checked().items) }.getOrDefault(Listing(null))
                } ?: runCatching { files(path) }.getOrDefault(Listing(null))
            }
        }
        return wanted.associateWith { cached[it] ?: Listing(null) }
    }

    private fun readFolder(place: Place, look: Look, result: BoardResult?, lenient: Boolean, whole: Boolean, leaving: Boolean): Screen {
        val route = place.route as Route.Folder
        val files = try {
            files(route.path)
        } catch (e: Exception) {
            if (leaving && place.pick == null) {
                Listing(null)
            } else if (!lenient || route.path.isEmpty()) {
                throw e
            } else {
                return look(Place(Route.Folder(""), from = place.from), look)
            }
        }
        val openNote = (place.pick as? Pick.Note)?.let {
            if (lenient) runCatching { page(it.path, whole) }.getOrNull() else page(it.path, whole)
        }
        val resolvedPlace = if (openNote == null && place.pick is Pick.Note) place.copy(pick = null) else place
        return Screen(resolvedPlace, files, branches = if (columns) tree() else null, page = openNote, result = result)
    }

    /** A lenient reading, used after a restart, settles for the folder or the list. Whole opens files with their header.
     * Leaving a note never fails because of its folder, the draft is written already.
     * Known are the folders that nothing has changed since they were read. */
    fun read(
        next: Place,
        look: Look,
        lenient: Boolean = false,
        whole: Boolean = false,
        leaving: Boolean = false,
        keepDetails: Details? = null,
        known: Map<String, Listing> = emptyMap(),
    ): Screen {
        val screen = look(next, look, lenient, whole, leaving, keepDetails)
        // Opening a note removes a draft that says the same as its file, so they are counted after it.
        val document = screen.page?.document?.takeIf { pages && screen.place.showsNote }
        return screen.copy(
            folders = folders(screen.place, screen.files, known),
            text = document?.let { text(it) },
            drafts = drafts(),
        )
    }

    /** A note as a page. Null when only the editor can show it: the header, nothing written yet, a very long text,
     * or a text of the user in conflict. */
    fun text(document: Document, text: String = document.initial): Details? {
        val disputed = document.conflict && (document.hasDraft || text != document.initial)
        val readable = text.length <= PAGE_LIMIT && text.isNotBlank()
        if (document.source || disputed || !readable) return null
        val path = document.id.path
        val ways = scenarios?.ways(text, path) ?: plainWays(text, path) { (listOf("") + notes.folders().orEmpty()).flatMap(::paths) }
        return Details(document.key, text, hindrance(document), ways)
    }

    private fun paths(folder: String) = notes.list(folder).items.filterNot { it.directory }.map { Paths.child(folder, it.name) }

    private fun look(
        next: Place,
        look: Look,
        lenient: Boolean = false,
        whole: Boolean = false,
        leaving: Boolean = false,
        keepDetails: Details? = null,
    ): Screen {
        val place = next.whole
        val result = when (look) {
            Look.NONE -> null
            Look.GLANCE -> glance(place.project)
            Look.FILES -> scenarios?.show(place.project ?: scope, null)
        }
        if (place.route is Route.Folder) return readFolder(place, look, result, lenient, whole, leaving)
        val screen = Screen(
            place.copy(source = false),
            result = result,
            trash = if (place.route ==
                Route.Trash
            ) {
                scenarios?.trash()
            } else {
                null
            },
        )
        val board = if (result == null) known else result.board
        val id = place.card
        if (id == null || board == null ||
            place.route == Route.Trash
        ) {
            return if (place.opensText) screen.copy(place = place.list) else screen
        }
        val note = board.note(id) ?: return screen // the list tells that it is gone
        val fitting = fitting(place, note)
        val page = if (!place.source) {
            null
        } else if (lenient) {
            runCatching { page(note.path, whole, fitting) }.getOrNull()
        } else {
            page(note.path, whole, fitting)
        }
        return when {
            page != null -> screen.copy(place = place, page = page)
            place.opensText -> screen.copy(place = place.list, miss = Miss.NOTE)
            place.project != null && note.isCard -> card(screen, note, keepDetails)
            else -> screen
        }
    }

    /** The place after a command, which has brought the lists along. */
    fun again(result: BoardResult, place: Place, whole: Boolean = false, keepDetails: Details? = null) = runCatching {
        Reader(notes, scenarios, columns, result.board, scope, pages, open)
            .read(place, Look.NONE, lenient = true, whole = whole, keepDetails = keepDetails)
    }.getOrNull()?.let { if (it.result == null) it.copy(result = result) else it }

    /** Opening accepts an edit from outside, so the lists come after it. */
    private fun card(screen: Screen, note: KnowledgeNote, keepDetails: Details? = null): Screen {
        if (keepDetails != null && keepDetails.id == note.version.noteId && keepDetails.obstacle == null) {
            return screen.copy(details = keepDetails)
        }
        val document = runCatching { notes.read(note.path).checked().document }.getOrNull()
        val moved = document?.version != null && document.version != note.version
        val result = if (moved) glance(note.project) else screen.result
        val fresh = if (moved) result?.board?.note(note.version.noteId) else note
        val next = screen.copy(result = result)
        return resolveCard(next, note, fresh, document)
    }

    private fun resolveCard(next: Screen, note: KnowledgeNote, fresh: KnowledgeNote?, document: Document?): Screen {
        fun miss(miss: Miss) = next.copy(place = next.place.list, miss = miss, path = note.path)
        return when {
            fresh?.isCard != true || fresh.project != note.project -> miss(Miss.CHANGED)
            columns && document == null -> next
            document == null || (!columns && document.version != fresh.version) -> miss(Miss.FILE)
            else -> next.copy(details = described(document, fresh))
        }
    }

    private fun fitting(place: Place, note: KnowledgeNote): Fitting {
        val like = open?.takeIf { it.version?.noteId == note.version.noteId }
        return Fitting(place.route is Route.Project && note.isCard, note.title, like)
    }

    /** A card has a title of its own above the text. Of a very long one it only says that the editor shows it.
     * Otherwise it is the text of the editor to the last sign, so that both count the same places. */
    private fun described(document: Document, note: KnowledgeNote): Details {
        val text = if (document.source) "" else document.body.let { it.substring(it.lead(note.title)) }.ifBlank { "" }
        val long = text.length > PAGE_LIMIT
        val ways = if (long) LinkWays() else scenarios?.ways(text, note.path) ?: LinkWays()
        return Details(note.version.noteId, if (long) "" else text, hindrance(document), ways, long)
    }

    private fun hindrance(document: Document): Hindrance? = when {
        document.conflict -> Hindrance.CONFLICT
        document.source || document.hasDraft || document.unsettled -> Hindrance.DRAFT
        else -> null
    }

    private fun tree() = Tree(checkNotNull(notes.folders()).groupBy { Paths.parent(it) })
}
