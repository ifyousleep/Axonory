package com.ifyou.axonory.ui.inbox

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewTest {
    @Test fun firstLineIsTheHeading() {
        assertEquals(Preview("Взять карту 🌿", "[[Лес/План]]"), Preview.from("  Взять карту 🌿\r\n[[Лес/План]]  ", "Empty"))
        assertEquals("Empty", Preview.from(" \n ", "Empty").first)
    }
}
