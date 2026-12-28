package com.ifyou.axonory.views

import com.ifyou.axonory.knowledge.KnowledgeIndex
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.knowledge.priorityOf
import com.ifyou.axonory.vault.nfc

data class ViewSort(val key: String, val descending: Boolean = false)

/** A question to the notes. Filter names the accepted values of a property, and an empty set accepts notes without it.
 * The format is described in docs/adr/0005-knowledge-contracts.md. */
data class SavedView(val filter: Map<String, Set<String>>, val sort: List<ViewSort> = emptyList(), val group: String? = null)

private const val VIEW = "view"

/** Names of what is not a property and signs of comparisons. This version knows neither, and a view must not answer another question. */
private const val RESERVED_KEY = "file."
private const val RESERVED_VALUE = "<>=!~"

private fun String.isKey() = isNotBlank() && !startsWith(RESERVED_KEY)

private fun several(property: Property): List<String>? = when (property) {
    is Property.Scalar -> listOf(property.value)
    is Property.Sequence -> property.values
    else -> null
}

/** The question that this note keeps. Null when the note is no view or asks for something that is not known here. */
fun savedView(note: KnowledgeNote): SavedView? {
    if (note.type != VIEW) return null
    val filter = when (val found = note.property("filter")) {
        Property.Missing -> emptyMap()
        is Property.Mapping -> found.values.mapValues { several(it.value)?.toSet() ?: return null }
        else -> return null
    }
    val sort = when (val found = note.property("sort")) {
        Property.Missing -> emptyList()
        else -> several(found)?.map { ViewSort(it.removePrefix("-"), it.startsWith('-')) } ?: return null
    }
    val group = when (val found = note.property("group")) {
        Property.Missing -> null
        is Property.Scalar -> found.value
        else -> return null
    }
    val known = (filter.keys + sort.map { it.key } + listOfNotNull(group)).all(String::isKey) &&
        filter.values.flatten().none { it.isBlank() || it[0] in RESERVED_VALUE }
    return if (known) SavedView(filter, sort, group) else null
}

/** What two spellings of one value have in common. */
private fun sameValue(key: String, value: String): String = when (key) {
    "priority" -> priorityOf(value)?.token ?: nfc(value)
    "project" -> nfc(value).lowercase()
    else -> nfc(value)
}

/** Empty when the note does not have the property, null when it says something that cannot be compared. */
private fun KnowledgeNote.values(key: String): List<String>? = when (val found = property(key)) {
    Property.Missing -> emptyList()
    else -> several(found)?.filter { it.isNotBlank() }
}

private val number = Regex("""-?\d+(\.\d+)?""")

/** The place of a value among others, the same on every device and in every language: known statuses in the order of the work,
 * then numbers, then texts. A date in the ISO form is a text whose order is that of the days. */
private class Rank(key: String, value: String) : Comparable<Rank> {
    private val step = if (key == "status") TaskStatus.entries.indexOfFirst { it.token == value } else -1
    private val size = if (step < 0 && number.matches(value)) value.toDouble() else null
    private val kind = if (step >= 0) {
        0
    } else if (size != null) {
        1
    } else {
        2
    }
    private val same = sameValue(key, value)
    private val text = same.lowercase()
    override fun compareTo(other: Rank): Int = compareValuesBy(this, other, { it.kind }, { it.step }, { it.size }, { it.text }, { it.same })
}

/** Without the property there is no group and no name of one. */
class ViewRow internal constructor(val group: String?, val note: KnowledgeNote)
class ViewGroup internal constructor(val name: String?, val count: Int)

/** The answer to a question from one state of the vault. It holds the notes of that state and no copies.
 * Pages of one answer fit together, and another state of the vault gives another answer. */
class ViewRows(index: KnowledgeIndex, view: SavedView) {
    /** A note with several values stands in the group of each. */
    private class Line(val group: String?, val rank: Rank?, val sort: List<Rank?>, val note: KnowledgeNote)

    private val lines: List<Line>
    val total get() = lines.size
    val groups: List<ViewGroup>

    init {
        val filter = view.filter.mapValues { (key, values) -> values.mapTo(HashSet()) { sameValue(key, it) } }
        val order = view.sort.mapIndexed { i, sort ->
            Comparator<Line> { a, b -> missingLast(a.sort[i], b.sort[i], sort.descending) }
        }.fold(Comparator<Line> { a, b -> missingLast(a.rank, b.rank, false) }) { all, next -> all.then(next) }.thenBy { it.note.path }
        lines = index.query().filter { note ->
            filter.all { (key, accepted) ->
                val values = note.values(key)
                values != null && if (accepted.isEmpty()) values.isEmpty() else values.any { sameValue(key, it) in accepted }
            }
        }.flatMap { note ->
            val sort = view.sort.map { (key) -> note.values(key)?.firstOrNull()?.let { Rank(key, it) } }
            val key = view.group
            val groups = if (key == null) emptyList() else note.values(key).orEmpty().distinctBy { sameValue(key, it) }
            if (key == null ||
                groups.isEmpty()
            ) {
                listOf(Line(null, null, sort, note))
            } else {
                groups.map { Line(it, Rank(key, it), sort, note) }
            }
        }.sortedWith(order)
        groups = if (view.group == null) emptyList() else counted()
    }

    private fun counted(): List<ViewGroup> {
        val result = mutableListOf<ViewGroup>()
        var first = 0
        for (i in 1..lines.size) {
            if (i < lines.size && missingLast(lines[first].rank, lines[i].rank, false) == 0) continue
            result += ViewGroup(lines[first].group, i - first)
            first = i
        }
        return result
    }

    fun page(from: Int, size: Int): List<ViewRow> {
        require(from >= 0 && size in 1..MAX_PAGE)
        val first = from.coerceAtMost(total)
        return lines.subList(first, first + size.coerceAtMost(total - first)).map { ViewRow(it.group, it.note) }
    }

    companion object {
        const val MAX_PAGE = 500
        private fun missingLast(a: Rank?, b: Rank?, descending: Boolean): Int = when {
            a == null || b == null -> (if (a == null) 1 else 0) - (if (b == null) 1 else 0)
            descending -> b.compareTo(a)
            else -> a.compareTo(b)
        }
    }
}
