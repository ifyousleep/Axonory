package com.ifyou.axonory.ui

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import com.ifyou.axonory.designsystem.AxonoryTheme
import com.ifyou.axonory.search.SearchState
import com.ifyou.axonory.texts.fileRows
import com.ifyou.axonory.ui.notes.FolderActions
import com.ifyou.axonory.ui.notes.FolderPage
import com.ifyou.axonory.ui.notes.FolderState
import com.ifyou.axonory.ui.search.SearchActions
import com.ifyou.axonory.ui.search.SearchPage
import com.ifyou.axonory.vault.Item
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The names of the user never meet the keys that a list gives to its own rows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class ListKeysTest {
    @get:Rule val rule = createComposeRule()

    private fun show(content: @Composable () -> Unit) = rule.setContent { AxonoryTheme { Surface { content() } } }

    private fun row(text: String) = rule.onNode(hasText(text) and hasClickAction())

    @Test fun projectNamedNullIsNotAllProjects() {
        val chosen = mutableListOf<String?>()
        show { SearchPage(SearchState(projects = listOf("null", "Forest")), null, true, SearchActions(project = { chosen += it })) }
        row("All projects").performClick()
        rule.waitForIdle()
        row("null").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(listOf<String?>("null"), chosen)
    }

    @Test fun foldersMayHaveTheNamesOfThePartsOfThePage() {
        val names = listOf("end", "title")
        val rows = fileRows(names.map { Item(it, directory = true) })
        show {
            FolderPage(
                FolderState("", rows, listed = true, demo = false, working = true, open = null, changed = false, Returning()),
                enabled = true,
                FolderActions(),
            )
        }
        for (name in names) row(name).assertIsDisplayed()
    }
}
