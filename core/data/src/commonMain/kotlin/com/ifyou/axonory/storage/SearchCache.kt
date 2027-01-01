package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.bodyStart
import com.ifyou.axonory.search.BodyMatches
import com.ifyou.axonory.search.extractSnippet
import com.ifyou.axonory.search.indexTokens
import com.ifyou.axonory.search.normalizeSearch
import com.ifyou.axonory.search.tooShortForBodies
import kotlin.coroutines.cancellation.CancellationException

private const val SEARCH_PORTION = 24
private const val SEARCH_CACHE_FLUSH = 64
private const val BODY_LRU_LIMIT = 128
private const val BODY_PREFIX_UNITS = 64 * 1024

/** [words] are numbers from [SearchWords], each of them once. */
internal class IndexedDoc(val slot: Int, val id: String, val hash: String, val words: IntArray) {
    val part = SearchPart.of(id)
}

/** Derived, recoverable inverted index of note bodies. Kept on this device only, in files of their own for parts of the notes;
 * a damaged, foreign, or older file is ignored and then written again. */
internal class SearchCache(private val files: RowFiles) {
    private val docs = HashMap<String, IndexedDoc>()
    private val slots = ArrayList<IndexedDoc?>()
    private var words = SearchWords()
    private var deadSlots = 0
    private var recalled = false

    /** Notes whose present words the device does not have yet. */
    private val fresh = HashSet<String>()

    /** Parts whose file may still hold words of a removed note. They do not wait for other changes. */
    private val overdue = HashSet<Int>()

    private class CachedBody(val hash: String, val text: String, val truncated: Boolean)

    private val bodyLru = LinkedHashMap<String, CachedBody>()

    fun record(id: String, hash: String, source: String) {
        val current = docs[id]
        if (current != null && current.hash == hash) return
        val start = parseHeader(source)?.body ?: bodyStart(source)
        val body = source.substring(start)
        store(id, hash, indexTokens(body).distinct())
        fresh += id
        putBody(id, hash, body)
    }

    private fun store(id: String, hash: String, tokens: List<String>) {
        val old = docs[id]
        if (old != null) {
            slots[old.slot] = null
            deadSlots++
        }
        place(id, hash, IntArray(tokens.size) { words.number(tokens[it]) })
        if (deadSlots >= 64 && deadSlots > docs.size) compact()
    }

    private fun place(id: String, hash: String, found: IntArray) {
        val next = IndexedDoc(slots.size, id, hash, found)
        slots += next
        docs[id] = next
        for (word in found) words.put(word, next.slot)
    }

    /** Drops free slots and the words that no note has any more. */
    private fun compact() {
        val alive = docs.values.toList()
        val before = words
        slots.clear()
        words = SearchWords()
        deadSlots = 0
        for (old in alive) place(old.id, old.hash, IntArray(old.words.size) { words.number(before.text(old.words[it])) })
    }

    private fun putBody(id: String, hash: String, body: String) {
        val capped = if (body.length > BODY_PREFIX_UNITS) {
            val end = if (body[BODY_PREFIX_UNITS].isLowSurrogate()) BODY_PREFIX_UNITS - 1 else BODY_PREFIX_UNITS
            body.substring(0, end)
        } else {
            body
        }
        bodyLru.remove(id)
        bodyLru[id] = CachedBody(hash, capped, capped.length < body.length)
        while (bodyLru.size > BODY_LRU_LIMIT) {
            bodyLru.remove(bodyLru.keys.first())
        }
    }

    private fun getBody(id: String, hash: String): CachedBody? {
        val cached = bodyLru[id] ?: return null
        if (cached.hash != hash) {
            bodyLru.remove(id)
            return null
        }
        bodyLru.remove(id)
        bodyLru[id] = cached
        return cached
    }

    private fun matchingSlots(term: String, active: Map<String, String>): HashSet<Int> {
        val out = HashSet<Int>()
        words.visit(term) { slot ->
            val doc = slots[slot]
            if (doc != null && active[doc.id] == doc.hash) out += slot
        }
        return out
    }

    fun match(rows: List<Entry>, terms: List<String>, partial: Map<String, List<String>>): BodyMatches {
        remind()
        val active = HashMap<String, String>(rows.size * 2)
        var indexed = 0
        for (row in rows) {
            active[row.id] = row.hash
            if (docs[row.id]?.hash == row.hash) indexed++
        }
        val bodyTerms = terms.flatMap(::indexTokens).distinct()
        if (bodyTerms.isEmpty() && partial.isEmpty()) return BodyMatches(emptySet(), indexed, rows.size)

        val matched = if (bodyTerms.isEmpty() || tooShortForBodies(bodyTerms)) HashSet() else intersectTerms(bodyTerms, active)
        addPartialMatches(matched, partial, active)
        return BodyMatches(matched, indexed, rows.size)
    }

    private fun intersectTerms(terms: List<String>, active: Map<String, String>): HashSet<String> {
        val current: Set<Int> = terms.fold<String, Set<Int>?>(null) { acc, term ->
            val found = matchingSlots(term, active)
            if (found.isEmpty()) return HashSet()
            val merged = when {
                acc == null -> found
                found.size < acc.size -> found.apply { retainAll(acc) }
                else -> HashSet(acc).apply { retainAll(found) }
            }
            if (merged.isEmpty()) return HashSet()
            merged
        } ?: return HashSet()
        val matched = HashSet<String>()
        for (slot in current) slots[slot]?.let { matched += it.id }
        return matched
    }

    private fun addPartialMatches(matched: MutableSet<String>, partial: Map<String, List<String>>, active: Map<String, String>) {
        for ((id, missing) in partial) {
            if (id in matched) continue
            val expectedHash = active[id] ?: continue
            val doc = docs[id] ?: continue
            val needed = missing.flatMap(::indexTokens).distinct()
            if (needed.isEmpty()) continue
            if (doc.hash == expectedHash && needed.all { m -> doc.words.any { words.text(it).startsWith(m) } }) {
                matched += id
            }
        }
    }

    fun snippets(
        rows: List<Entry>,
        noteIds: List<String>,
        terms: List<String>,
        phrase: String,
        isCurrent: () -> Boolean = { true },
    ): Map<String, String> {
        if (noteIds.isEmpty()) return emptyMap()
        val byId = rows.associateBy { it.id }
        val result = LinkedHashMap<String, String>()
        for (id in noteIds.distinct()) {
            if (files.retired || !isCurrent()) return emptyMap()
            val row = byId[id] ?: continue
            snippet(row, terms, phrase, isCurrent)?.let { result[id] = it }
        }
        return if (files.retired || !isCurrent()) emptyMap() else result
    }

    private fun snippet(row: Entry, terms: List<String>, phrase: String, isCurrent: () -> Boolean): String? {
        val cached = getBody(row.id, row.hash)
        if (cached != null) {
            val hit = extractSnippet(cached.text, terms, phrase)
            // A partial term in the prefix must not outrank a later exact phrase.
            if (!cached.truncated || (hit != null && normalizeSearch(phrase) in normalizeSearch(hit))) return hit
        }

        // Read only this displayed result. Never retain a batch of full Markdown bodies.
        val text = try {
            files.fetch(files.name(row)).text
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return null
        if (files.retired || !isCurrent() || files.digest(text) != row.hash) return null
        val body = text.substring(parseHeader(text)?.body ?: bodyStart(text))
        if (cached == null) putBody(row.id, row.hash, body)
        return extractSnippet(body, terms, phrase)
    }

    fun indexMissing(rows: List<Entry>, watch: ((Int, Int) -> Boolean)?): Boolean {
        remind()
        val stale = rows.filter { docs[it.id]?.hash != it.hash }
        if (stale.isEmpty()) {
            keep()
            return true
        }
        var done = rows.size - stale.size
        for (chunk in stale.chunked(SEARCH_PORTION)) {
            if (watch?.invoke(done, rows.size) == false) {
                keep()
                return false
            }
            val batch = files.batch?.fetchAll(chunk.map(files::name))
            for (row in chunk) {
                val text = runCatching {
                    (if (batch == null) files.fetch(files.name(row)) else batch[files.name(row)])?.text
                }.getOrNull()
                if (text != null && files.digest(text) == row.hash) {
                    record(row.id, row.hash, text)
                }
                done++
            }
        }
        keep()
        return true
    }

    /** Everything that the files hold is known after [remind], so an unknown note leaves no words on the device. */
    fun evict(id: String) {
        remind()
        forget(id)
        write(overdue)
    }

    private fun forget(id: String): Boolean {
        bodyLru.remove(id)
        fresh.remove(id)
        val old = docs.remove(id) ?: return false
        slots[old.slot] = null
        deadSlots++
        overdue += old.part
        return true
    }

    /** An edited note waits for a few others, because its whole part is written at once. */
    fun trim(index: Index) {
        remind()
        val active = index.entries.filter { it.kind == "md" }.mapTo(HashSet()) { it.id }
        val evicted = docs.keys.filter { it !in active }.count(::forget) > 0
        if (evicted && deadSlots >= 64 && deadSlots > docs.size) compact()
        write(overdue)
        if (fresh.size > minOf(SEARCH_CACHE_FLUSH, active.size / 50)) keep()
    }

    private fun remind() {
        val device = files.search ?: return
        if (recalled) return
        recalled = true
        for (part in 0 until VaultFolder.SEARCH_PARTS) {
            val loaded = runCatching {
                val raw = device.recallSearch(part) ?: continue
                checkNotNull(SearchPart.decode(files.identity, part, files::digest, raw))
            }.onFailure { overdue += part }
            for ((id, found) in loaded.getOrDefault(emptyMap())) {
                if (id !in docs) store(id, found.first, found.second)
            }
        }
    }

    private fun keep() = write(overdue + fresh.map(SearchPart::of))

    /** A part stays due until the device confirms that the new text is there: the old one may hold words of a removed note. */
    private fun write(parts: Set<Int>) {
        if (parts.isEmpty()) return
        val device = files.search ?: return
        for (part in parts.toList()) {
            val data = SearchPart.encode(files.identity, part, files::digest, docs.values.filter { it.part == part }, words)
            if (!runCatching { device.rememberSearch(part, data) }.getOrDefault(false)) continue
            overdue -= part
            fresh.removeAll { SearchPart.of(it) == part }
        }
    }
}
