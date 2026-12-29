package com.ifyou.axonory.ui.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotePageTest {
    private val source = "# Лес\n\nСажаем **кедр** и [[Сосна|сосну]].\n\n- кедр\n\n```\na\nкедр\n```\n"
    private val page = NotePage(source)

    @Test fun placesOfThePageAreThoseOfTheEditor() {
        assertEquals(listOf(0, source.indexOf("Сажаем"), source.indexOf("- кедр"), source.indexOf("```")), page.blocks.map { it.start })
        for (block in page.blocks.indices) {
            val anchor = page.anchor(Spot(block))
            assertEquals(page.blocks[block].start, anchor)
            assertEquals(Spot(block), page.spot(anchor))
        }
        // The place inside a long block is kept, too.
        val half = page.spot(source.indexOf("**кедр"))
        assertEquals(1, half.block)
        assertEquals(source.indexOf("**кедр").toFloat(), page.anchor(half).toFloat(), 1f)
        assertEquals(Spot(0), page.spot(0))
        assertEquals(page.blocks.lastIndex, page.spot(source.length + 5).block)
        assertEquals(Spot(0), NotePage("\n\nтекст").spot(0))
        assertEquals(0, NotePage("").anchor(Spot(3)))
    }

    @Test fun theSearchSeesWordsAndNoSigns() {
        assertEquals("Лес\nСажаем кедр и сосну.\nкедр\na\nкедр", page.text)
        assertEquals(0, FindState(open = true).updated(page.text, "**").matches.size)
        val find = FindState(open = true).updated(page.text, "кедр").next()
        val found = page.found(find)
        assertEquals(listOf(1, 2, 3), found.keys.toList())
        assertEquals(listOf(7..10), found.getValue(1).ranges)
        assertNull(found.getValue(1).active)
        assertEquals(0..3, found.getValue(2).active)
        assertEquals(Spot(3, 0.5f), page.spot(find.matches.last()))
        assertEquals(emptyMap<Int, Any>(), page.found(find.closed()))
    }
}
