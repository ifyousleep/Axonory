package com.ifyou.axonory.ui.forms

import com.ifyou.axonory.TestAppStrings
import com.ifyou.axonory.vault.Item
import org.junit.Assert.assertEquals
import org.junit.Test

class FormControllerTest {
    @Test fun newNoteGetsAFreeName() {
        assertEquals("Лес/New note.md", freePath("Лес", emptyList(), TestAppStrings))
        assertEquals("New note 3.md", freePath("", listOf(Item("new note.MD", false), Item("New note 2.md", false)), TestAppStrings))
    }

    @Test fun nameIsSelectedWithoutItsFolderAndExtension() {
        val field = named("Лес/New note.md")
        assertEquals("New note", field.text.substring(field.selection.start, field.selection.end))
    }
}
