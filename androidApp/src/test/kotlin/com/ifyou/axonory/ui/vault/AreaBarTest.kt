package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.AxonoryTheme
import com.ifyou.axonory.window.Area
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w600dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AreaBarTest {
    @get:Rule val rule = createComposeRule()

    @Test fun narrowScreensAndLargeLettersStackTheNameUnderTheIcon() {
        assertEquals(AreaBarForm.ROW, areaBarForm(600.dp, 1f))
        assertEquals(AreaBarForm.STACKED, areaBarForm(560.dp, 1f))
        assertEquals(AreaBarForm.STACKED, areaBarForm(411.dp, 1f))
        assertEquals(AreaBarForm.STACKED, areaBarForm(360.dp, 1f))
        assertEquals(AreaBarForm.STACKED, areaBarForm(360.dp, 1.3f))
        assertEquals(AreaBarForm.STACKED, areaBarForm(480.dp, 1.5f))
    }

    @Test fun largeCountIsShortened() {
        assertEquals("99", shortCount(99))
        assertEquals("99+", shortCount(100))
        assertEquals("99+", shortCount(12_345))
    }

    @Test fun countAndNamesFit() = checkFit("Inbox", "Projects", "Vault")

    @Test
    @Config(qualifiers = "ru-w600dp-h891dp")
    fun countAndNamesFitInRussian() = checkFit("Inbox", "Проекты", "Данные")

    /** Real letters are measured here, so that a count that wraps, clips, or lies on the name is found, and a name that is cut off. */
    private fun checkFit(inbox: String, projects: String, files: String) {
        var screen by mutableStateOf(400.dp to 1f)
        var waiting by mutableStateOf(1)
        rule.setContent {
            val (width, scale) = screen
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                AxonoryTheme {
                    Box(Modifier.width(width)) {
                        AreaBar(Area.PROJECTS, waiting, enabled = true, areaBarForm(width, scale), {
                        }, AreaAction("Project", R.drawable.plus) {})
                    }
                }
            }
        }
        fun bounds(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
        fun barBounds() = rule.onNodeWithTag(AREA_BAR_TAG, useUnmergedTree = true).getUnclippedBoundsInRoot()
        fun layoutOf(text: String): TextLayoutResult {
            val layouts = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(text, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            return layouts.single()
        }
        fun overflowInfo(layout: TextLayoutResult): String? {
            val fitsWidth = layout.multiParagraph.maxIntrinsicWidth <= layout.layoutInput.constraints.maxWidth
            val fitsHeight = !layout.didOverflowHeight
            if (layout.lineCount == 1 && fitsWidth && fitsHeight) return null
            return "lines=${layout.lineCount} fitsW=$fitsWidth fitsH=$fitsHeight " +
                "constraints=${layout.layoutInput.constraints} maxW=${layout.multiParagraph.maxIntrinsicWidth}"
        }
        val sizes = listOf(
            1f to listOf(560, 520, 411, 400, 399, 360, 345, 344, 320),
            1.2f to listOf(480, 411),
            1.3f to listOf(520, 449, 411, 360),
            1.5f to listOf(411, 360),
            2.0f to listOf(411, 360),
        )
        for (next in sizes.flatMap { (scale, widths) -> widths.map { it.dp to scale } }) {
            val checkFullWidth = next.second <= 1.3f || (next.second == 1.5f && next.first >= 411.dp)
            screen = next
            waiting = 1
            rule.waitForIdle()
            val line = bounds("1").run { bottom - top }
            waiting = 12_345
            rule.waitForIdle()
            val count = bounds("99+")
            val name = bounds(inbox)
            val bar = barBounds()
            assertEquals("$next: one line", line.value, (count.bottom - count.top).value, 0.5f)
            assertTrue("$next: $count clipped by $bar", count.top >= bar.top && count.bottom <= bar.bottom)
            assertTrue("$next: $count escapes $bar horizontally", count.left >= bar.left && count.right <= bar.right)
            val apart = count.left >= name.right || count.right <= name.left || count.bottom <= name.top
            assertTrue("$next: $count lies on $name", apart)
            val layouts = listOf(inbox, projects, files).map { it to layoutOf(it) }
            val fontSizes = layouts.map { it.second.layoutInput.style.fontSize }
            assertTrue(
                "$next: tab font sizes must match: $fontSizes",
                fontSizes.distinct().size == 1,
            )
            assertTrue(
                "$next: tab font size must be >= 10.sp, got ${fontSizes.first()}",
                fontSizes.first().value >= 10f,
            )
            if (checkFullWidth) {
                for ((label, layout) in layouts) {
                    val info = overflowInfo(layout)
                    assertTrue("$next: $label is cut off ($info)", info == null)
                }
            }
        }
    }
}
