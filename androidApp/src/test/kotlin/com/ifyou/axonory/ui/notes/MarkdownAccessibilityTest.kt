package com.ifyou.axonory.ui.notes

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.designsystem.AxonoryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-w600dp-h891dp")
class MarkdownAccessibilityTest {
    @get:Rule val rule = createComposeRule()

    @Test fun englishActions() = checkActions("Heading", "Bold", "Italic", "Bullet list", "Checklist item", "Wiki link", "Inline code")

    @Test
    @Config(qualifiers = "ru-w600dp-h891dp")
    fun russianActions() = checkActions(
        "Заголовок",
        "Жирный",
        "Курсив",
        "Маркированный список",
        "Пункт списка задач",
        "Вики-ссылка",
        "Встроенный код",
    )

    private fun checkActions(vararg labels: String) {
        rule.setContent { AxonoryTheme { MarkdownToolbar {} } }
        assertEquals(labels.size, MarkdownAction.entries.size)
        for (label in labels) {
            val button = rule.onNodeWithContentDescription(label).assertHasClickAction()
            val node = button.fetchSemanticsNode()
            val minimum = with(node.layoutInfo.density) { 48.dp.toPx() }
            val bounds = node.touchBoundsInRoot
            assertTrue("$label: $bounds", bounds.width >= minimum && bounds.height >= minimum)
        }
    }
}
