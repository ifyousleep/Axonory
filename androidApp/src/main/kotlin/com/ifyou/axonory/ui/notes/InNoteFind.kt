package com.ifyou.axonory.ui.notes

import androidx.compose.runtime.Immutable

/** Finds non-overlapping case-insensitive matches inside the open note text. */
internal fun findMatches(text: String, query: String): List<IntRange> {
    if (query.isEmpty() || text.isEmpty()) return emptyList()
    val result = mutableListOf<IntRange>()
    var from = 0
    while (from <= text.length - query.length) {
        val index = text.indexOf(query, startIndex = from, ignoreCase = true)
        if (index < 0) break
        val end = index + query.length
        result += index until end
        from = maxOf(end, index + 1)
    }
    return result
}

@Immutable
internal data class FindState(
    val open: Boolean = false,
    val query: String = "",
    val matches: List<IntRange> = emptyList(),
    val current: Int = 0,
    val jump: Int = 0,
    private val target: String? = null,
) {
    val activeRange: IntRange? get() = matches.getOrNull(current)

    fun forText(text: String): Boolean = target == null || target == text

    fun opened(): FindState = copy(open = true)

    fun closed(): FindState = copy(open = false)

    fun updated(text: String, nextQuery: String = query): FindState {
        val found = findMatches(text, nextQuery)
        val kept = if (found.isEmpty()) 0 else current.coerceIn(0, found.lastIndex)
        val bumped = if (nextQuery != query && found.isNotEmpty()) jump + 1 else jump
        return copy(query = nextQuery, matches = found, current = kept, jump = bumped, target = text)
    }

    fun next(): FindState {
        if (matches.isEmpty()) return this
        return copy(current = (current + 1) % matches.size, jump = jump + 1)
    }

    fun previous(): FindState {
        if (matches.isEmpty()) return this
        return copy(current = (current - 1 + matches.size) % matches.size, jump = jump + 1)
    }
}
