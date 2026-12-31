package com.ifyou.axonory.search

import com.arkivanov.mvikotlin.core.store.Reducer
import com.ifyou.axonory.knowledge.FileNames
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.notes.Notes
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Feature
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.presentation.safely
import com.ifyou.axonory.presentation.store
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.window.Column
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.Services
import com.ifyou.axonory.window.VaultSteps
import com.ifyou.axonory.window.WindowState
import com.ifyou.axonory.window.WindowStore
import com.ifyou.axonory.window.checked
import kotlin.concurrent.Volatile

private const val MAX_RECENT = 12
private const val MAX_FROM_DEPTH = 4

public data class SearchState(
    val open: Boolean = false,
    val query: String = "",
    val filter: SearchFilter = SearchFilter(),
    val sort: SearchSort = SearchSort.RELEVANCE,
    val hits: List<SearchHit> = emptyList(),
    val total: Int = 0,
    val partial: Boolean = false,
    val indexed: Int = 0,
    val count: Int = 0,
    val loading: Boolean = false,
    val projects: List<String> = emptyList(),
    val contextProject: String? = null,
    val working: Boolean = true,
    val answered: SearchQuery? = null,
    val opened: Place? = null,
) {
    public val hasFilters: Boolean get() = filter.active || sort != SearchSort.RELEVANCE
    internal val asked: SearchQuery get() = SearchQuery(query, filter, sort)

    /** Whether [hits] answer the current query. They stay from the previous one until the next answer. */
    public val fresh: Boolean get() = answered == asked
}

public sealed interface SearchIntent {
    public data object Open : SearchIntent
    public data object Close : SearchIntent
    public data class Type(val text: String) : SearchIntent
    public data class Kind(val kind: SearchKind?) : SearchIntent
    public data class Project(val project: String?) : SearchIntent
    public data class OpenOnly(val enabled: Boolean) : SearchIntent
    public data class Sort(val sort: SearchSort) : SearchIntent
    public data object Clear : SearchIntent
    public data class Select(val hit: SearchHit) : SearchIntent

    /** Opens the hit with [noteId], or the first one. Before the answer to the current query, opens the first hit of that answer. */
    public data class Submit(val noteId: String?) : SearchIntent
}

public sealed interface SearchLabel {
    public data class Stale(val path: String) : SearchLabel
    public data object Opened : SearchLabel
}

internal sealed interface SearchMessage {
    data class Opened(val projects: List<String>, val contextProject: String?, val working: Boolean) : SearchMessage
    data object Closed : SearchMessage
    data class Behind(val place: Place) : SearchMessage
    data class Query(val text: String) : SearchMessage
    data class Filtered(val filter: SearchFilter) : SearchMessage
    data class Sorted(val sort: SearchSort) : SearchMessage
    data object Cleared : SearchMessage
    data object Searching : SearchMessage
    data class Answered(val query: SearchQuery, val answer: SearchAnswer, val projects: List<String>, val working: Boolean) : SearchMessage
    data object Reset : SearchMessage
}

public class SearchStore(window: WindowStore) :
    Feature<SearchIntent, SearchState, SearchLabel>(
        store("Search", SearchState(), { SearchSteps(window.steps) }, Reducer { reduce(it) }),
    )

private fun SearchState.reduce(message: SearchMessage): SearchState = when (message) {
    is SearchMessage.Opened -> copy(
        open = true,
        opened = null,
        projects = message.projects,
        contextProject = message.contextProject,
        working = message.working,
    )

    SearchMessage.Closed -> copy(open = false, opened = null, loading = false)

    is SearchMessage.Behind -> copy(open = false, opened = message.place, loading = false)

    is SearchMessage.Query -> copy(query = message.text)

    is SearchMessage.Filtered -> copy(filter = message.filter)

    is SearchMessage.Sorted -> copy(sort = message.sort)

    SearchMessage.Cleared -> copy(query = "", filter = SearchFilter(), sort = SearchSort.RELEVANCE)

    SearchMessage.Searching -> copy(loading = true)

    is SearchMessage.Answered -> copy(
        hits = message.answer.hits,
        total = message.answer.total,
        partial = message.answer.partial,
        indexed = message.answer.indexed,
        count = message.answer.count,
        loading = false,
        projects = message.projects,
        working = message.working,
        answered = message.query,
    )

    SearchMessage.Reset -> SearchState()
}

private class SearchSteps(window: com.ifyou.axonory.window.WindowSteps) :
    VaultSteps<SearchIntent, SearchState, SearchMessage, SearchLabel>(window) {

    @Volatile private var generation = 0
    private val recent = mutableListOf<String>()

    // A refresh reads current notes but ranks them with the history of the original request.
    private var rankingHistory = emptyList<String>()
    private var visit: SearchVisit? = null
    private var returning = false

    /** What to open once the current query is answered. Any other intent takes it back. */
    private var awaited: ((List<SearchHit>) -> SearchHit?)? = null
    private val unindexed = window.whenIndexed {
        if (state.open && state.partial) runSearch()
    }
    private val unmoved = window.whenMoved { place ->
        val active = visit
        if (!returning && active != null && !active.contains(place)) {
            visit = null
            dispatch(SearchMessage.Closed)
        }
    }
    private val unback = window.whenBack { returnToSearch() }

    override fun dispose() {
        unindexed()
        unmoved()
        unback()
        super.dispose()
    }

    override fun forget() {
        generation++
        awaited = null
        visit = null
        returning = false
        recent.clear()
        rankingHistory = emptyList()
        dispatch(SearchMessage.Reset)
    }

    override fun executeIntent(intent: SearchIntent) {
        awaited = null
        when (intent) {
            SearchIntent.Open -> open()

            SearchIntent.Close -> {
                generation++
                visit = null
                returning = false
                dispatch(SearchMessage.Closed)
            }

            is SearchIntent.Type -> change(SearchMessage.Query(intent.text))

            is SearchIntent.Kind -> change(SearchMessage.Filtered(state.filter.copy(kind = intent.kind)))

            is SearchIntent.Project -> change(SearchMessage.Filtered(state.filter.copy(project = intent.project)))

            is SearchIntent.OpenOnly -> change(SearchMessage.Filtered(state.filter.copy(openOnly = intent.enabled)))

            is SearchIntent.Sort -> change(SearchMessage.Sorted(intent.sort))

            SearchIntent.Clear -> change(SearchMessage.Cleared)

            is SearchIntent.Select -> choose { hits -> hits.withId(intent.hit.version.noteId) }

            is SearchIntent.Submit -> {
                val noteId = intent.noteId.takeIf { state.fresh }
                choose { hits -> hits.withId(noteId) ?: hits.firstOrNull() }
            }
        }
    }

    private fun open() {
        val services = window.services ?: return
        visit = null
        returning = false
        rankingHistory = recent.toList()
        val now = window.now
        val working = services.scenarios != null
        val context = now.place?.project ?: now.recent
        val projects = now.board?.projects.orEmpty()
        dispatch(SearchMessage.Opened(projects, context, working))
        runSearch()
    }

    private fun change(message: SearchMessage) {
        val previous = state.asked
        dispatch(message)
        if (state.asked != previous) rankingHistory = recent.toList()
        runSearch()
    }

    private fun resumeSearch() {
        visit = null
        dispatch(SearchMessage.Opened(state.projects, state.contextProject, state.working))
        runSearch()
    }

    private fun returnToSearch(): Boolean {
        val active = visit ?: return false
        val here = window.now.place ?: return false
        if (!active.atRoot(here)) return false
        val services = window.services ?: return false
        val origin = active.origin
        if (origin == null) {
            resumeSearch()
            return true
        }
        returning = true
        window.go(origin, failed = { returning = false }) {
            returning = false
            if (window.services !== services) return@go
            resumeSearch()
        }
        return true
    }

    private fun runSearch() {
        val services = window.services ?: return
        val ticket = ++generation
        val query = state.asked
        val recentSnapshot = rankingHistory
        val context = state.contextProject
        val working = services.scenarios != null
        val fallbackProjects = window.now.board?.projects.orEmpty()
        dispatch(SearchMessage.Searching)
        window.desk.aside(
            safely({
                if (ticket != generation) return@safely null
                try {
                    val scenarios = services.scenarios
                    if (scenarios == null) {
                        demoSearch(services.vault.notes, query, recentSnapshot) to emptyList<String>()
                    } else {
                        val answer = scenarios.search(query, recentSnapshot, context) { ticket == generation }
                        if (ticket != generation) return@safely null
                        val projects = scenarios.projects().ifEmpty { fallbackProjects }
                        answer to projects
                    }
                } catch (_: Exception) {
                    SearchAnswer(emptyList(), 0, partial = true, indexed = 0, count = 0) to fallbackProjects
                }
            }) { outcome ->
                if (outcome == null || window.services !== services || ticket != generation) return@safely
                dispatch(SearchMessage.Answered(query, outcome.first, outcome.second, working))
                val pick = awaited
                awaited = null
                pick?.invoke(state.hits)?.let(::select)
            },
        )
    }

    /** Opens only a hit of the current answer. A tap may still carry a row of the previous one. */
    private fun choose(pick: (List<SearchHit>) -> SearchHit?) {
        if (state.fresh) pick(state.hits)?.let(::select) else awaited = pick
    }

    private fun List<SearchHit>.withId(noteId: String?) = find { it.version.noteId == noteId }

    private fun select(hit: SearchHit) {
        val services = window.services ?: return
        if (window.desk.busy) return
        val query = state.asked
        val recentSnapshot = rankingHistory
        val context = state.contextProject
        val origin = window.now.place
        val columns = window.now.columns
        val working = services.scenarios != null
        val ticket = ++generation
        window.desk.run(Attempt.OPEN_NOTE, {
            verifyHit(services, hit, query, recentSnapshot, context)
        }, {
            if (window.services === services && ticket == generation) {
                visit = null
                dispatch(SearchMessage.Closed)
            }
        }) { result ->
            if (window.services !== services || ticket != generation) return@run
            when (result) {
                is VerifyOutcome.Missing -> {
                    result.answer?.let { (answer, projects) ->
                        dispatch(SearchMessage.Answered(query, answer, projects, working))
                    }
                    publish(SearchLabel.Stale(hit.path))
                }

                is VerifyOutcome.Found -> navigateToFound(services, ticket, origin, columns, result)
            }
        }
    }

    private fun navigateToFound(services: Services, ticket: Int, origin: Place?, columns: Boolean, result: VerifyOutcome.Found) {
        val targetId = result.note?.version?.noteId ?: result.demoPath
        if (targetId != null) remember(targetId)
        val raw = if (result.note != null) {
            rawDestinationFor(result.note, window.now)
        } else {
            val path = checkNotNull(result.demoPath)
            Place(Route.Folder(Paths.parent(path)), Pick.Note(path))
        }
        val sameItem = origin != null && origin.route == raw.route && origin.pick == raw.pick
        if (!columns && sameItem) {
            visit = null
            dispatch(SearchMessage.Closed)
            publish(SearchLabel.Opened)
            return
        }
        val destination = raw.copy(from = returnFrom(origin, raw, columns))
        window.go(
            destination,
            focus = if (destination.pick != null) Column.DETAIL else Column.LIST,
            failed = {
                if (window.services === services && ticket == generation) {
                    visit = null
                    dispatch(SearchMessage.Closed)
                }
            },
        ) {
            if (window.services !== services || ticket != generation) return@go
            val landed = window.now.place
            if (!columns && landed != null && landed != origin) {
                visit = SearchVisit(origin, landed)
                dispatch(SearchMessage.Behind(landed))
            } else {
                visit = null
                dispatch(SearchMessage.Closed)
            }
            publish(SearchLabel.Opened)
        }
    }

    private fun remember(id: String) {
        recent.remove(id)
        recent.add(0, id)
        while (recent.size > MAX_RECENT) recent.removeAt(recent.lastIndex)
    }

    private sealed interface VerifyOutcome {
        data class Missing(val answer: Pair<SearchAnswer, List<String>>?) : VerifyOutcome
        data class Found(val note: KnowledgeNote? = null, val demoPath: String? = null) : VerifyOutcome
    }

    private fun verifyHit(
        services: Services,
        hit: SearchHit,
        query: SearchQuery,
        recentIds: List<String>,
        context: String?,
    ): VerifyOutcome {
        val scenarios = services.scenarios
        val notes = services.vault.notes
        if (scenarios == null) {
            val doc = runCatching { notes.read(hit.path).checked().document }.getOrNull()
            return if (doc == null || doc.missing) {
                VerifyOutcome.Missing(demoSearch(notes, query, recentIds) to emptyList())
            } else {
                VerifyOutcome.Found(demoPath = doc.id.path)
            }
        }
        val verified = scenarios.verify(hit.version.noteId)
        if (verified != null) return VerifyOutcome.Found(note = verified)

        val existing = scenarios.note(hit.version.noteId)
        if (existing != null && scenarios.drafts()?.contains(hit.version.noteId) == true) {
            return VerifyOutcome.Found(note = existing)
        }

        val refreshed = scenarios.search(query, recentIds, context)
        val filteredHits = refreshed.hits.filterNot { it.version.noteId == hit.version.noteId }
        val removed = refreshed.hits.size - filteredHits.size
        val cleaned = if (removed > 0) {
            refreshed.copy(hits = filteredHits, total = (refreshed.total - removed).coerceAtLeast(0))
        } else {
            refreshed
        }
        return VerifyOutcome.Missing(cleaned to scenarios.projects())
    }
}

private class SearchVisit(val origin: Place?, val entry: Place) {
    fun atRoot(here: Place): Boolean {
        val editingCardSource = here.source && !here.opensText
        // The search origin may itself be a card. Its inherited link is not a new link followed from the result.
        if (editingCardSource || here.linked != entry.linked || here.route == Route.Trash) return false
        return when {
            entry.pick == null -> here.pick == null && here.project != null && here.project == entry.project
            entry.route is Route.Folder -> here.route is Route.Folder && here.pick is Pick.Note
            entry.route == Route.Inbox -> here.route == Route.Inbox && here.card != null
            entry.opensText -> here.opensText && here.card == entry.card
            entry.route is Route.Project -> here.route is Route.Project && here.card == entry.card
            else -> here == entry
        }
    }

    fun contains(place: Place?): Boolean {
        val current = place ?: return false
        return when {
            atRoot(current) -> true
            current.source && !current.opensText && atRoot(current.copy(source = false)) -> true
            current.linked != null -> contains(current.linked)
            current.route == Route.Trash -> contains(current.from)
            entry.pick == null && entry.project != null && current.project == entry.project -> true
            else -> entry.isFolderNote() && current.from?.isFolderNote() == true
        }
    }
}

private fun Place.isFolderNote() = route is Route.Folder && pick is Pick.Note

private fun rawDestinationFor(note: KnowledgeNote, state: WindowState): Place {
    val id = note.version.noteId
    val project = note.project
    return when {
        note.kind == NoteKind.PROJECT && project != null -> Place(state.home(project))
        note.isCard && project != null -> Place(Route.Project(project), Pick.Card(id))
        note.inboxPreview != null -> Place(Route.Inbox, Pick.Card(id))
        note.plain && project != null -> Place(Route.Notes(project), Pick.Card(id), source = true)
        note.plain && project == null -> Place(Route.Loose, Pick.Card(id), source = true)
        else -> Place(Route.Folder(Paths.parent(note.path)), Pick.Note(note.path))
    }
}

private fun returnFrom(origin: Place?, target: Place, columns: Boolean): Place? {
    if (columns || origin == null) return null
    if (origin.route == target.route && origin.pick == target.pick) return origin.from
    return trimFrom(origin, MAX_FROM_DEPTH)
}

private fun trimFrom(place: Place, depth: Int): Place =
    if (depth <= 0 || place.from == null) place.copy(from = null) else place.copy(from = trimFrom(place.from, depth - 1))

private fun demoHit(
    identity: String,
    folder: String,
    item: com.ifyou.axonory.vault.Item,
    terms: List<String>,
    phrase: String,
    recentRank: Map<String, Int>,
): SearchHit? {
    if (item.directory) return null
    val path = Paths.child(folder, item.name)
    val docId = Paths.document(identity, path) ?: return null
    val title = item.heading ?: FileNames.readable(item.name) ?: item.name
    val titleNorm = normalizeSearch(title)
    val pathNorm = normalizeSearch(path)
    if (terms.isNotEmpty() && terms.any { it !in titleNorm && it !in pathNorm }) return null
    val score = when {
        terms.isEmpty() -> 1000 - (recentRank[path] ?: 500)
        titleNorm == phrase -> 1000
        titleNorm.startsWith(phrase) -> 700
        titleNorm.contains(phrase) -> 500
        else -> 120
    }
    val source = if (terms.isEmpty() || terms.any { it in titleNorm }) MatchSource.TITLE else MatchSource.PATH
    return SearchHit(Version(docId, path, ""), SearchKind.NOTE, title, path, null, null, null, null, source, score, invalid = false)
}

private fun demoSearch(notes: Notes, query: SearchQuery, recentIds: List<String>): SearchAnswer {
    val folders = listOf("") + notes.folders().orEmpty()
    val terms = searchTerms(query.text)
    val phrase = normalizeSearch(query.text).trim()
    val recentRank = recentIds.withIndex().associate { (i, id) -> id to i }
    val hits = mutableListOf<SearchHit>()
    var totalFiles = 0
    for (folder in folders) {
        val items = runCatching { notes.list(folder).items }.getOrNull() ?: continue
        for (item in items) {
            if (!item.directory) totalFiles++
            demoHit(notes.identity, folder, item, terms, phrase, recentRank)?.let(hits::add)
        }
    }
    val sorted = when (query.sort) {
        SearchSort.RELEVANCE -> hits.sortedWith(
            compareByDescending<SearchHit> {
                it.score
            }.thenBy { normalizeSearch(it.title.orEmpty()) }.thenBy { it.path },
        )

        SearchSort.TITLE -> hits.sortedWith(compareBy<SearchHit> { normalizeSearch(it.title.orEmpty()) }.thenBy { it.path })

        SearchSort.PATH -> hits.sortedWith(compareBy<SearchHit> { normalizeSearch(it.path) }.thenBy { it.path })
    }
    val limit = query.limit.coerceIn(1, SearchQuery.MAX_LIMIT)
    return SearchAnswer(sorted.take(limit), sorted.size, partial = false, indexed = totalFiles, count = totalFiles)
}
