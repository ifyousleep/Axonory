package com.ifyou.axonory.ui.vault

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class AreaBarTest {
    @Test fun narrowScreensAndLargeLettersMoveTheCountToTheIcon() {
        assertEquals(AreaBarForm.ROW, areaBarForm(411.dp, 1f))
        assertEquals(AreaBarForm.COUNT_ON_ICON, areaBarForm(360.dp, 1f))
        assertEquals(AreaBarForm.STACKED, areaBarForm(360.dp, 1.3f))
        assertEquals(AreaBarForm.STACKED, areaBarForm(480.dp, 1.5f))
    }
}
