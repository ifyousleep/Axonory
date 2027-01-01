package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.bodyStart
import com.ifyou.axonory.search.BodyMatches
import com.ifyou.axonory.search.extractSnippet
import com.ifyou.axonory.search.indexTokens
import com.ifyou.axonory.search.normalizeSearch
import com.ifyou.axonory.search.tooShortForBodies
import kotlin.coroutines.cancellation.CancellationException

private const val SEARCH_FORMAT = "SBS2"
private const val SEARCH_PORTION = 24
private const val SEARCH_CACHE_FLUSH = 64
private const val BODY_LRU_LIMIT = 128
private const val BODY_PREFIX_UNITS = 64 * 1024

internal class IndexedDoc(val slot: Int, val id: String, val hash: String, val tokens: Array<String>)

/** Derived, recoverable inverted index of note bodies. Kept on this device only; a damaged, foreign, or older copy is ignored. */
internal class SearchCache(private val files: RowFiles) {
    private val docs = HashMap<String, IndexedDoc>()
    private val slots = ArrayList<IndexedDoc?>()
    private val postings = HashMap<String, MutableList<Int>>()
    private var sortedTerms: Array<String>? = null
    private var deadSlots = 0
    private var recalled = false
    private val fresh = HashSet<String>()
    private class CachedBody(val hash: String, val text: String, val truncated: Boolean)

    private val bodyLru = LinkedHashMap<String, CachedBody>()

    fun record(id: String, hash: String, source: String) {
        val current = docs[id]
        if (current != null && current.hash == hash) return
        val start = parseHeader(source)?.body ?: bodyStart(source)
        val body = source.substring(start)
        val tokens = indexTokens(body).distinct().toTypedArray()
        store(id, hash, tokens)
        fresh += id
        putBody(id, hash, body)
    }

    private fun store(id: String, hash: String, tokens: Array<String>) {
        val old = docs[id]
        if (old != null) {
            slots[old.slot] = null
            deadSlots++
        }
        val slot = slots.size
        val next = IndexedDoc(slot, id, hash, tokens)
        slots += next
        docs[id] = next
        for (token in tokens) {
            val list = postings[token]
            if (list == null) {
                postings[token] = mutableListOf(slot)
                sortedTerms = null
            } else {
                list += slot
            }
        }
        if (deadSlots >= 64 && deadSlots > docs.size) compact()
    }

    private fun compact() {
        val alive = docs.values.toList()
        slots.clear()
        postings.clear()
        deadSlots = 0
        for (old in alive) {
            val slot = slots.size
            val next = IndexedDoc(slot, old.id, old.hash, old.tokens)
            slots += next
            docs[old.id] = next
            for (token in old.tokens) {
                postings.getOrPut(token) { mutableListOf() } += slot
            }
        }
        sortedTerms = null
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

    private fun terms(): Array<String> {
        sortedTerms?.let { return it }
        return postings.keys.toTypedArray().also {
            it.sort()
            sortedTerms = it
        }
    }

    private fun lowerBound(arr: Array<String>, target: String): Int {
        var lo = 0
        var hi = arr.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] < target) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun matchingSlots(term: String, active: Map<String, String>): HashSet<Int> {
        val arr = terms()
        var idx = lowerBound(arr, term)
        val out = HashSet<Int>()
        while (idx < arr.size && arr[idx].startsWith(term)) {
            val list = postings[arr[idx]]
            if (list != null) {
                for (slot in list) {
                    val doc = slots[slot] ?: continue
                    if (active[doc.id] == doc.hash) out += slot
                }
            }
            idx++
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
            if (doc.hash == expectedHash && needed.all { m -> doc.tokens.any { it.startsWith(m) } }) {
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

    fun evict(id: String) {
        remind()
        val old = docs.remove(id)
        if (old != null) {
            slots[old.slot] = null
            deadSlots++
        }
        bodyLru.remove(id)
        fresh.remove(id)
        val device = files.search ?: return
        if (old != null || runCatching { device.recallSearch() }.getOrNull() != null) writeCache(device)
    }

    fun trim(index: Index) {
        remind()
        val active = index.entries.filter { it.kind == "md" }.mapTo(HashSet()) { it.id }
        val toRemove = docs.keys.filter { it !in active }
        var evicted = false
        for (id in toRemove) {
            val old = docs.remove(id)
            if (old != null) {
                slots[old.slot] = null
                deadSlots++
                evicted = true
            }
            bodyLru.remove(id)
            fresh.remove(id)
        }
        if (evicted && deadSlots >= 64 && deadSlots > docs.size) compact()
        val device = files.search ?: return
        if (evicted) {
            writeCache(device)
        } else if (fresh.size > minOf(SEARCH_CACHE_FLUSH, active.size / 50)) {
            keep()
        }
    }

    private fun remind() {
        val device = files.search ?: return
        if (recalled) return
        recalled = true
        val raw = runCatching { device.recallSearch() }.getOrNull() ?: return
        decode(files.identity, files::digest, raw)?.let { loaded ->
            for ((id, pair) in loaded) {
                if (id !in docs) store(id, pair.first, pair.second)
            }
        }
    }

    private fun writeCache(device: SearchFiles) {
        val data = encode(files.identity, files::digest, docs)
        if (runCatching { device.rememberSearch(data) }.isSuccess) fresh.clear()
    }

    private fun keep() {
        val device = files.search ?: return
        if (fresh.isEmpty()) return
        writeCache(device)
    }

    internal companion object {
        fun encode(vault: String, digest: (String) -> String, docs: Map<String, IndexedDoc>): String {
            val body = StringBuilder().apply {
                fun text(value: String) {
                    append(value.length).append(':').append(value)
                }
                fun number(value: Int) {
                    append(value).append(':')
                }
                text(SEARCH_FORMAT)
                text(vault)
                for (doc in docs.values) {
                    text(doc.id)
                    text(doc.hash)
                    number(doc.tokens.size)
                    for (token in doc.tokens) text(token)
                }
            }.toString()
            return digest(body) + "\n" + body
        }

        fun decode(vault: String, digest: (String) -> String, data: String): Map<String, Pair<String, Array<String>>>? = runCatching {
            val nl = data.indexOf('\n')
            require(nl > 0)
            val body = data.substring(nl + 1)
            require(data.substring(0, nl) == digest(body))
            var pos = 0
            fun number(): Int {
                val end = body.indexOf(':', pos)
                return body.substring(pos, end).toInt().also { pos = end + 1 }
            }
            fun text(): String {
                val size = number()
                return body.substring(pos, pos + size).also { pos += size }
            }
            require(text() == SEARCH_FORMAT && text() == vault)
            buildMap {
                while (pos < body.length) {
                    val id = text()
                    val hash = text()
                    val count = number()
                    val tokens = Array(count) { text() }
                    put(id, hash to tokens)
                }
            }
        }.getOrNull()
    }
}
