package com.ifyou.axonory.ui.forms

import com.ifyou.axonory.vault.Item
import org.junit.Assert.*
import org.junit.Test

class FormControllerTest {
    @Test fun newNoteGetsAFreeName() {
        assertEquals("Лес/Новая заметка.md", freePath("Лес", emptyList()))
        assertEquals("Новая заметка 3.md", freePath("", listOf(Item("новая заметка.MD", false), Item("Новая заметка 2.md", false))))
    }

    @Test fun nameIsSelectedWithoutItsFolderAndExtension() {
        val field = named("Лес/Новая заметка.md")
        assertEquals("Новая заметка", field.text.substring(field.selection.start, field.selection.end))
    }
}
