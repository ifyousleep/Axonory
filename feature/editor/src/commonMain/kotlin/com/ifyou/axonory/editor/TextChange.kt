package com.ifyou.axonory.editor

/**
 * What a save has changed in the text on the screen, as one replacement. In a source it is the date of the edit.
 * The editor replaces nothing else, so the cursor and the selection stay with their words. Offsets are in UTF-16 units.
 */
public class TextChange(from: String, to: String) {
    public val start: Int
    public val removed: Int
    public val added: String

    init {
        val most = minOf(from.length, to.length)
        var head = 0
        while (head < most && from[head] == to[head]) head++
        // No half of a pair is replaced without the other one.
        if (head > 0 && from[head - 1].isHighSurrogate()) head--
        var tail = 0
        while (tail < most - head && from[from.length - 1 - tail] == to[to.length - 1 - tail]) tail++
        if (tail > 0 && from[from.length - tail].isLowSurrogate()) tail--
        start = head
        removed = from.length - tail - head
        added = to.substring(head, to.length - tail)
    }

    /** Where a place of the old text is in the new one. */
    public fun moved(place: Int): Int = when {
        place >= start + removed -> place + added.length - removed
        place <= start -> place
        else -> minOf(place, start + added.length)
    }
}
