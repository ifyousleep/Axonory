package com.ifyou.axonory.storage

/** A growing list of numbers that are not boxed: an index of a large vault holds millions of them. */
private class Numbers {
    private var items = IntArray(2)
    var size = 0
        private set

    operator fun get(at: Int) = items[at]

    fun add(value: Int) {
        if (size == items.size) items = items.copyOf(size + (size shr 1) + 1)
        items[size++] = value
    }
}

/** All words of the index. Each one is kept once and known by its number, with the slots of the notes that have it. */
internal class SearchWords {
    private val numbers = HashMap<String, Int>()
    private val texts = ArrayList<String>()
    private val slots = ArrayList<Numbers>()
    private var sorted: Array<String>? = null

    fun text(word: Int): String = texts[word]

    fun number(text: String): Int = numbers[text] ?: texts.size.also {
        numbers[text] = it
        texts += text
        slots += Numbers()
        sorted = null
    }

    fun put(word: Int, slot: Int) = slots[word].add(slot)

    /** Slots of every word that begins with [prefix]. A slot comes again for each of its words. */
    fun visit(prefix: String, action: (Int) -> Unit) {
        val all = sorted ?: texts.toTypedArray().also {
            it.sort()
            sorted = it
        }
        var at = lowerBound(all, prefix)
        while (at < all.size && all[at].startsWith(prefix)) {
            val found = slots[numbers.getValue(all[at++])]
            for (i in 0 until found.size) action(found[i])
        }
    }

    private fun lowerBound(all: Array<String>, target: String): Int {
        var lo = 0
        var hi = all.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (all[mid] < target) lo = mid + 1 else hi = mid
        }
        return lo
    }
}
