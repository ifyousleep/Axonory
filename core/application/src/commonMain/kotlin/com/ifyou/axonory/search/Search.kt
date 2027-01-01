package com.ifyou.axonory.search

import com.ifyou.axonory.knowledge.KnowledgeIndex
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.vault.nfc
import kotlin.native.HiddenFromObjC

public enum class SearchKind { PROJECT, TASK, NOTE, INBOX }

public enum class SearchSort { RELEVANCE, TITLE, PATH }

public enum class MatchSource { TITLE, PROJECT, TAG, PROPERTY, PATH, BODY }

public data class SearchFilter(val kind: SearchKind? = null, val project: String? = null, val openOnly: Boolean = false) {
    public val active: Boolean get() = kind != null || project != null || openOnly
}

public data class SearchQuery(
    val text: String = "",
    val filter: SearchFilter = SearchFilter(),
    val sort: SearchSort = SearchSort.RELEVANCE,
    val limit: Int = DEFAULT_LIMIT,
) {
    public companion object {
        public const val DEFAULT_LIMIT: Int = 100
        public const val MAX_LIMIT: Int = 500
    }
}

public data class BodyMatches(val matchedIds: Set<String>, val indexed: Int, val total: Int) {
    public val complete: Boolean get() = indexed >= total
}

public data class SearchHit(
    val version: Version,
    val kind: SearchKind,
    val title: String?,
    val path: String,
    val project: String?,
    val status: TaskStatus?,
    val priority: Priority?,
    val snippet: String?,
    val source: MatchSource,
    val score: Int,
    val invalid: Boolean,
)

public data class SearchAnswer(val hits: List<SearchHit>, val total: Int, val partial: Boolean, val indexed: Int, val count: Int)

private const val DEFAULT_EMPTY_LIMIT = 24
private const val SHORT_SNIPPET_LIMIT = 120
private const val CJK_START = 0x2E80
private val WHITESPACE_REGEX = Regex("\\s+")

public fun searchKindOf(note: KnowledgeNote): SearchKind = when {
    note.kind == NoteKind.PROJECT -> SearchKind.PROJECT
    note.kind == NoteKind.TASK -> SearchKind.TASK
    note.inboxPreview != null -> SearchKind.INBOX
    else -> SearchKind.NOTE
}

private fun isAscii(text: String): Boolean {
    for (i in text.indices) {
        if (text[i].code >= 128) return false
    }
    return true
}

@HiddenFromObjC
public fun normalizeSearch(text: String): String {
    if (text.isEmpty()) return ""
    return (if (isAscii(text)) text else nfc(text)).lowercase()
}

@HiddenFromObjC
public fun searchTerms(query: String): List<String> = normalizeSearch(query)
    .split(WHITESPACE_REGEX)
    .filter { it.isNotEmpty() }
    .distinct()

/** Words of [text]. Words of one character count too: "version 2" must not find "version 1". */
@HiddenFromObjC
public fun indexTokens(text: String): List<String> {
    val norm = normalizeSearch(text)
    val result = mutableListOf<String>()
    var start = -1
    for (i in norm.indices) {
        val word = norm[i].isLetterOrDigit()
        if (word && start < 0) {
            start = i
        } else if (!word && start >= 0) {
            result += norm.substring(start, i)
            start = -1
        }
    }
    if (start >= 0) result += norm.substring(start)
    return result
}

/** A lone first letter would list almost every note. It is looked up in bodies only next to other words. */
@HiddenFromObjC
public fun tooShortForBodies(tokens: List<String>): Boolean =
    tokens.singleOrNull()?.let { it.length == 1 && it[0].code <= CJK_START } == true

private fun safeSlice(text: String, from: Int, to: Int): String {
    var start = from.coerceIn(0, text.length)
    var end = to.coerceIn(start, text.length)
    if (start > 0 && start < text.length && text[start].isLowSurrogate()) start--
    if (end > start && end < text.length && text[end].isLowSurrogate()) end--
    return text.substring(start, end)
}

private fun trimSnippet(text: String, maxLength: Int): String {
    val compact = text.replace(WHITESPACE_REGEX, " ").trim()
    if (compact.length <= maxLength) return compact
    return safeSlice(compact, 0, maxLength - 1).trimEnd() + "…"
}

@HiddenFromObjC
public fun extractSnippet(text: String, terms: List<String>, phrase: String = "", maxLength: Int = 140): String? {
    if (text.isBlank()) return null
    val normPhrase = normalizeSearch(phrase).trim()
    var bestLine: String? = null
    var bestScore = if (terms.isEmpty() && normPhrase.isEmpty()) -1 else 0
    var bestPos = 0

    // For a single word, whitespace compaction cannot create a match. Avoid running
    // a regex and copying every unrelated line on the way to a distant hit.
    val word = terms.singleOrNull()?.takeIf { it == normPhrase && !WHITESPACE_REGEX.containsMatchIn(it) }
    for (raw in text.lineSequence()) {
        if (word != null && word !in normalizeSearch(raw)) continue
        val compact = raw.replace(WHITESPACE_REGEX, " ").trim()
        if (compact.isEmpty()) continue
        val norm = normalizeSearch(compact)
        val phraseAt = if (normPhrase.isNotEmpty()) norm.indexOf(normPhrase) else -1
        if (phraseAt >= 0) {
            // The first exact phrase wins every tie, even in a very long note.
            return formatSnippetWindow(compact, phraseAt, maxLength)
        }
        var count = 0
        var firstAt = Int.MAX_VALUE
        for (term in terms) {
            val at = norm.indexOf(term)
            if (at >= 0) {
                count++
                if (at < firstAt) firstAt = at
            }
        }
        if (count > bestScore) {
            bestScore = count
            bestLine = compact
            bestPos = if (firstAt == Int.MAX_VALUE) 0 else firstAt
        }
    }

    val chosen = bestLine ?: return null
    return formatSnippetWindow(chosen, bestPos, maxLength)
}

private fun formatSnippetWindow(chosen: String, bestPos: Int, maxLength: Int): String {
    if (chosen.length <= maxLength) return chosen
    val window = maxLength - 2
    val approxCenter = bestPos.coerceIn(0, chosen.length)
    var start = (approxCenter - window / 3).coerceAtLeast(0)
    val end = (start + window).coerceAtMost(chosen.length)
    if (end == chosen.length) start = (end - window).coerceAtLeast(0)
    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < chosen.length) "…" else ""
    return prefix + safeSlice(chosen, start, end).trim() + suffix
}

private class IndexedProp(val rawKey: String, val rawValue: String, val keyNorm: String, val valueNorm: String) {
    val date = rawKey == "created" || rawKey == "updated"
}

/** Almost every note has dates, so a number or a letter in them says nothing. A month or a day written out does. */
private fun namesDay(term: String, value: String) = term.length >= MONTH_LENGTH && value.startsWith(term)

/** As in 2027-01. */
private const val MONTH_LENGTH = 7

private class PreparedNote(val note: KnowledgeNote) {
    val id: String = note.version.noteId
    val kind: SearchKind = searchKindOf(note)
    val headingNorm: String = normalizeSearch(note.heading.orEmpty())
    val projectNorm: String = note.project?.let(::normalizeSearch).orEmpty()
    val pathNorm: String = normalizeSearch(note.path)
    val tagsNorm: List<Pair<String, String>> = if (note.tags.isEmpty()) emptyList() else note.tags.map { it to normalizeSearch(it) }
    val propsNorm: List<IndexedProp> = buildProps(note)
    val leadNorm: String = note.lead?.let(::normalizeSearch).orEmpty()
    val previewNorm: String = note.inboxPreview?.let(::normalizeSearch).orEmpty()
    val isOpenTask: Boolean = note.taskSnapshot?.open == true
    val invalid: Boolean = note.invalidHeader || note.issue != null
}

private fun buildProps(note: KnowledgeNote): List<IndexedProp> {
    if (note.invalidHeader || note.properties.isEmpty()) return emptyList()
    val out = ArrayList<IndexedProp>(note.properties.size)
    for ((key, value) in note.properties) {
        if (key == "title" || key == "project" || key == "tags") continue
        val keyNorm = normalizeSearch(key)
        when (value) {
            is Property.Scalar -> out += IndexedProp(key, value.value, keyNorm, normalizeSearch(value.value))
            is Property.Sequence -> for (item in value.values) out += IndexedProp(key, item, keyNorm, normalizeSearch(item))
            Property.Missing, Property.Invalid, is Property.Mapping -> Unit
        }
    }
    return out
}

private fun matchesFilter(item: PreparedNote, filter: SearchFilter, normProject: String?): Boolean {
    if (filter.kind != null && item.kind != filter.kind) return false
    if (normProject != null && item.projectNorm != normProject) return false
    if (filter.openOnly && !item.isOpenTask) return false
    return true
}

private fun wordStartMatch(norm: String, term: String): Boolean {
    var from = 0
    while (from < norm.length) {
        val idx = norm.indexOf(term, from)
        if (idx < 0) return false
        if (idx == 0 || !norm[idx - 1].isLetterOrDigit()) return true
        from = idx + 1
    }
    return false
}

private fun matchTag(item: PreparedNote, term: String): Pair<MatchSource, String>? {
    if (item.tagsNorm.isEmpty()) return null
    val tagQuery = term.removePrefix("#")
    if (tagQuery.isEmpty()) return null
    for ((raw, norm) in item.tagsNorm) {
        if (norm == tagQuery || tagQuery in norm) return MatchSource.TAG to "#$raw"
    }
    return null
}

private fun matchProperty(item: PreparedNote, term: String): Pair<MatchSource, String>? {
    if (item.propsNorm.isEmpty()) return null
    val colon = term.indexOf(':')
    if (colon > 0 && colon < term.lastIndex) {
        val k = term.substring(0, colon)
        val v = term.substring(colon + 1)
        for (prop in item.propsNorm) {
            if (prop.keyNorm == k && v in prop.valueNorm) return MatchSource.PROPERTY to "${prop.rawKey}: ${prop.rawValue}"
        }
    }
    for (prop in item.propsNorm) {
        if (if (prop.date) namesDay(term, prop.valueNorm) else prop.keyNorm == term || term in prop.valueNorm) {
            return MatchSource.PROPERTY to "${prop.rawKey}: ${prop.rawValue}"
        }
    }
    return null
}

private fun matchTermInFields(item: PreparedNote, term: String): Pair<MatchSource?, String?> = when {
    item.headingNorm.isNotEmpty() && term in item.headingNorm -> MatchSource.TITLE to null

    item.projectNorm.isNotEmpty() && term in item.projectNorm -> MatchSource.PROJECT to null

    else -> matchTag(item, term) ?: matchProperty(item, term) ?: when {
        term in item.pathNorm -> MatchSource.PATH to null
        item.leadNorm.isNotEmpty() && term in item.leadNorm -> MatchSource.BODY to null
        item.previewNorm.isNotEmpty() && term in item.previewNorm -> MatchSource.BODY to null
        else -> null to null
    }
}

private fun contextBoost(item: PreparedNote, currentProject: String?, recentRank: Map<String, Int>): Int {
    var boost = 0
    if (currentProject != null && item.note.project == currentProject) boost += 20
    if (recentRank.isNotEmpty() && item.id in recentRank) boost += 15
    if (item.kind == SearchKind.PROJECT) boost += 10
    return boost
}

private fun emptyQueryOrder(item: PreparedNote, recentRank: Map<String, Int>, currentProject: String?): Int {
    if (recentRank.isNotEmpty()) {
        val rank = recentRank[item.id]
        if (rank != null) return rank
    }
    val inProject = currentProject != null && item.note.project == currentProject
    return when {
        inProject && item.kind == SearchKind.PROJECT -> 100
        inProject && item.isOpenTask -> 200 + (item.note.priority?.ordinal ?: 10)
        item.kind == SearchKind.PROJECT -> 300
        inProject -> 400
        item.isOpenTask -> 500 + (item.note.priority?.ordinal ?: 10)
        else -> 600 + item.kind.ordinal
    }
}

private fun makeHit(item: PreparedNote, source: MatchSource, score: Int, snippet: String?): SearchHit = SearchHit(
    version = item.note.version,
    kind = item.kind,
    title = item.note.heading,
    path = item.note.path,
    project = item.note.project,
    status = item.note.status,
    priority = item.note.priority,
    snippet = snippet,
    source = source,
    score = score,
    invalid = item.invalid,
)

private fun hitComparator(sort: SearchSort): Comparator<SearchHit> = when (sort) {
    SearchSort.RELEVANCE -> compareByDescending<SearchHit> { it.score }
        .thenBy { it.kind.ordinal }
        .thenBy { normalizeSearch(it.title.orEmpty()) }
        .thenBy { it.path }

    SearchSort.TITLE -> compareBy<SearchHit> { it.title == null }
        .thenBy { normalizeSearch(it.title.orEmpty()) }
        .thenBy { it.path }

    SearchSort.PATH -> compareBy<SearchHit> { normalizeSearch(it.path) }
        .thenBy { it.path }
}

private class EvalResult(
    val missingCount: Int,
    val missing: List<String>?,
    val score: Int,
    val source: MatchSource,
    val matchedSnippet: String?,
)

private fun termScore(item: PreparedNote, src: MatchSource, term: String): Int = when (src) {
    MatchSource.TITLE -> if (wordStartMatch(item.headingNorm, term)) 150 else 120

    MatchSource.PROJECT -> 220

    MatchSource.TAG -> {
        val clean = term.removePrefix("#")
        if (item.tagsNorm.any { it.second == clean }) 240 else 160
    }

    MatchSource.PROPERTY -> 180

    MatchSource.PATH -> 90

    MatchSource.BODY -> 120
}

private fun phraseBonus(item: PreparedNote, phrase: String, headingTerms: Int, termCount: Int): Int {
    if (phrase.isEmpty()) return 0
    var bonus = when {
        item.headingNorm == phrase -> 1000
        item.headingNorm.startsWith(phrase) -> 700
        item.headingNorm.contains(phrase) -> 500
        headingTerms == termCount && termCount > 1 -> 350
        else -> 0
    }
    if (item.kind == SearchKind.PROJECT && item.projectNorm.isNotEmpty()) {
        bonus += when {
            item.projectNorm == phrase -> 950
            item.projectNorm.startsWith(phrase) -> 650
            item.projectNorm.contains(phrase) -> 450
            else -> 0
        }
    }
    if (item.pathNorm.contains(phrase)) bonus += 160
    return bonus
}

private fun evaluatePrepared(item: PreparedNote, terms: List<String>, phrase: String): EvalResult {
    val missing = if (terms.size > 1) ArrayList<String>(terms.size) else null
    var missingCount = 0
    var score = 0
    var bestSource: MatchSource? = null
    var matchedSnippet: String? = null
    var headingTerms = 0

    for (term in terms) {
        val (src, detail) = matchTermInFields(item, term)
        if (src == null) {
            missingCount++
            missing?.add(term)
            continue
        }
        if (bestSource == null || src.ordinal < bestSource.ordinal) {
            bestSource = src
            matchedSnippet = detail
        }
        if (src == MatchSource.TITLE) headingTerms++
        score += termScore(item, src, term)
    }

    if (missingCount < terms.size) score += phraseBonus(item, phrase, headingTerms, terms.size)
    return EvalResult(missingCount, missing?.takeIf { it.isNotEmpty() }, score, bestSource ?: MatchSource.BODY, matchedSnippet)
}

private fun snippetFor(
    item: PreparedNote,
    source: MatchSource,
    matchedSnippet: String?,
    terms: List<String>,
    phrase: String,
    bodySnippet: String?,
): String? = when (source) {
    MatchSource.TAG, MatchSource.PROPERTY -> matchedSnippet

    MatchSource.BODY -> bodySnippet ?: (item.note.lead ?: item.note.inboxPreview)
        ?.takeIf { candidate ->
            val norm = normalizeSearch(candidate)
            (phrase.isNotEmpty() && phrase in norm) || terms.any { it in norm }
        }
        ?.let { extractSnippet(it, terms, phrase, SHORT_SNIPPET_LIMIT) }

    else -> (item.note.lead ?: item.note.inboxPreview)?.let { trimSnippet(it, SHORT_SNIPPET_LIMIT) }
        ?.takeUnless { normalizeSearch(it) == item.headingNorm }
}

/** Pre-normalized metadata cache bound to a single immutable [KnowledgeIndex] snapshot. */
@HiddenFromObjC
public class SearchSnapshot(public val index: KnowledgeIndex) {
    private val prepared: List<PreparedNote>
    private val byId: Map<String, PreparedNote>
    public val count: Int get() = prepared.size

    init {
        val all = index.query()
        val list = ArrayList<PreparedNote>(all.size)
        val map = HashMap<String, PreparedNote>(all.size * 2)
        for (note in all) {
            val item = PreparedNote(note)
            list += item
            map[item.id] = item
        }
        prepared = list
        byId = map
    }

    public fun planPartial(query: SearchQuery): Map<String, List<String>> {
        val terms = searchTerms(query.text)
        if (terms.size <= 1) return emptyMap()
        val phrase = normalizeSearch(query.text).trim()
        val normProject = query.filter.project?.let(::normalizeSearch)
        val result = mutableMapOf<String, List<String>>()
        for (item in prepared) {
            if (!matchesFilter(item, query.filter, normProject)) continue
            val eval = evaluatePrepared(item, terms, phrase)
            if (eval.missing != null && eval.missingCount < terms.size) {
                result[item.id] = eval.missing
            }
        }
        return result
    }

    public fun search(
        query: SearchQuery,
        matchBodies: (List<String>, Map<String, List<String>>) -> BodyMatches,
        snippets: Map<String, String> = emptyMap(),
        recentIds: List<String> = emptyList(),
        currentProject: String? = null,
    ): SearchAnswer {
        val limit = query.limit.coerceIn(1, SearchQuery.MAX_LIMIT)
        val terms = searchTerms(query.text)
        val normProject = query.filter.project?.let(::normalizeSearch)
        val recentRank = if (recentIds.isEmpty()) emptyMap() else recentIds.withIndex().associate { (i, id) -> id to i }
        if (terms.isEmpty()) return emptySearch(query, normProject, limit, matchBodies, recentRank, currentProject)

        val phrase = normalizeSearch(query.text).trim()
        val partialMissing = mutableMapOf<String, List<String>>()
        val partialEvals = HashMap<String, EvalResult>()
        val hits = ArrayList<SearchHit>()
        val matchedIds = HashSet<String>()
        val filterActive = query.filter.active

        for (item in prepared) {
            if (filterActive && !matchesFilter(item, query.filter, normProject)) continue
            val eval = evaluatePrepared(item, terms, phrase)
            if (eval.missingCount == 0) {
                val snippet = snippetFor(item, eval.source, eval.matchedSnippet, terms, phrase, snippets[item.id])
                hits += makeHit(item, eval.source, eval.score + contextBoost(item, currentProject, recentRank), snippet)
                matchedIds += item.id
            } else if (eval.missing != null && eval.missingCount < terms.size) {
                partialMissing[item.id] = eval.missing
                partialEvals[item.id] = eval
            }
        }

        val bodies = matchBodies(terms, partialMissing)
        appendBodyHits(
            hits,
            matchedIds,
            bodies,
            partialEvals,
            query.filter,
            normProject,
            terms,
            phrase,
            snippets,
            recentRank,
            currentProject,
        )
        hits.sortWith(hitComparator(query.sort))
        return SearchAnswer(hits.take(limit), hits.size, !bodies.complete, bodies.indexed, bodies.total)
    }

    private fun emptySearch(
        query: SearchQuery,
        normProject: String?,
        limit: Int,
        matchBodies: (List<String>, Map<String, List<String>>) -> BodyMatches,
        recentRank: Map<String, Int>,
        currentProject: String?,
    ): SearchAnswer {
        val candidates = prepared.filter { matchesFilter(it, query.filter, normProject) }
        val bodies = matchBodies(emptyList(), emptyMap())
        val effectiveLimit = if (!query.filter.active) minOf(limit, DEFAULT_EMPTY_LIMIT) else limit
        val chosen = if (!query.filter.active && query.sort == SearchSort.RELEVANCE) {
            candidates.sortedWith(
                compareBy({ emptyQueryOrder(it, recentRank, currentProject) }, { it.headingNorm }, { it.note.path }),
            ).take(effectiveLimit).map { emptyHit(it, recentRank, currentProject) }
        } else {
            candidates.map { emptyHit(it, recentRank, currentProject) }.sortedWith(hitComparator(query.sort)).take(effectiveLimit)
        }
        return SearchAnswer(chosen, candidates.size, !bodies.complete, bodies.indexed, bodies.total)
    }

    private fun emptyHit(item: PreparedNote, recentRank: Map<String, Int>, currentProject: String?): SearchHit {
        val lead = (item.note.lead ?: item.note.inboxPreview)?.let { trimSnippet(it, SHORT_SNIPPET_LIMIT) }
            ?.takeUnless { normalizeSearch(it) == item.headingNorm }
        return makeHit(item, MatchSource.TITLE, 1000 - emptyQueryOrder(item, recentRank, currentProject), lead)
    }

    private fun appendBodyHits(
        hits: MutableList<SearchHit>,
        matchedIds: MutableSet<String>,
        bodies: BodyMatches,
        partialEvals: Map<String, EvalResult>,
        filter: SearchFilter,
        normProject: String?,
        terms: List<String>,
        phrase: String,
        snippets: Map<String, String>,
        recentRank: Map<String, Int>,
        currentProject: String?,
    ) {
        val filterActive = filter.active
        for (id in bodies.matchedIds) {
            if (!matchedIds.add(id)) continue
            val item = byId[id] ?: continue
            if (filterActive && !matchesFilter(item, filter, normProject)) continue
            val snip = snippets[id]
            val phraseBoost = if (snip != null && phrase.isNotEmpty() && phrase in normalizeSearch(snip)) 30 else 0
            val score = (partialEvals[id]?.score ?: 0) + 120 + contextBoost(item, currentProject, recentRank) + phraseBoost
            hits += makeHit(item, MatchSource.BODY, score, snippetFor(item, MatchSource.BODY, null, terms, phrase, snip))
        }
    }
}

@HiddenFromObjC
public fun planBodyLookup(index: KnowledgeIndex, query: SearchQuery): Map<String, List<String>> = SearchSnapshot(index).planPartial(query)

@HiddenFromObjC
public fun searchIndex(
    index: KnowledgeIndex,
    query: SearchQuery,
    bodies: BodyMatches? = null,
    snippets: Map<String, String> = emptyMap(),
    recentIds: List<String> = emptyList(),
    currentProject: String? = null,
): SearchAnswer = SearchSnapshot(index).let { snapshot ->
    snapshot.search(
        query = query,
        matchBodies = { _, _ -> bodies ?: BodyMatches(emptySet(), snapshot.count, snapshot.count) },
        snippets = snippets,
        recentIds = recentIds,
        currentProject = currentProject,
    )
}
