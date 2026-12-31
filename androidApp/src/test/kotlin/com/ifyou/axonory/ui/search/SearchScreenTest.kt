package com.ifyou.axonory.ui.search

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import com.ifyou.axonory.TestAppStrings
import com.ifyou.axonory.designsystem.AxonoryTheme
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.InMemoryVaultPreferences
import com.ifyou.axonory.ui.Threads
import com.ifyou.axonory.ui.VaultScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class SearchScreenTest {
    @get:Rule val folder = TemporaryFolder()

    @get:Rule val rule = createComposeRule()
    private val threads = Threads()
    private var scale by mutableFloatStateOf(1f)
    private lateinit var back: OnBackPressedDispatcher
    private lateinit var editor: Editor

    @Before fun init() {
        val home = folder.newFolder("home").canonicalFile
        assertTrue(home.resolve("Working").mkdir())
        val demo = folder.newFolder("demo").also { it.resolve("Демо.md").writeText("Проба") }
        editor = Editor(
            threads.scope,
            threads.workerDispatcher,
            Vaults(InMemoryVaultPreferences(), home, { error("no provider") }, strings = TestAppStrings) { Demo(demo, it) },
            null,
            threads.workerScope,
            TestAppStrings,
        )
        rule.setContent {
            back = requireNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                AxonoryTheme { Surface { VaultScreen(editor) } }
            }
        }
        settle()
    }

    private fun settle() = rule.runOnIdle { threads.settle() }.also { rule.waitForIdle() }

    private fun openExample() {
        rule.onNodeWithText("Try a sample").performScrollTo()
        rule.onNode(hasText("Try a sample") and hasClickAction()).performClick()
        settle()
    }

    private fun swipe() {
        rule.runOnIdle {
            back.dispatchOnBackStarted(BackEventCompat(0f, 300f, 0f, BackEventCompat.EDGE_LEFT))
            back.dispatchOnBackProgressed(BackEventCompat(220f, 300f, 0.65f, BackEventCompat.EDGE_LEFT))
        }
        rule.waitForIdle()
    }

    @Test fun predictiveBackPreviewsAndRestoresScrolledResultsAfterCancellation() {
        openExample()
        val working = editor.session.storage as WorkingBrowser
        repeat(30) { index ->
            working.vault.create("Row$index.md", "---\ntype: note\ntitle: Row $index\n---\nBody\n")
        }
        rule.runOnIdle { editor.navigator.look() }
        settle()
        rule.onNodeWithContentDescription("Search vault").performClick()
        settle()
        rule.onNode(hasContentDescription("Search vault") and hasSetTextAction()).performTextInput("Row")
        settle()
        val hits = editor.search.state.hits
        val list = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Row ", substring = true)))
        list.performScrollToIndex(14)
        settle()
        val row = rule.onNode(hasText(requireNotNull(hits[15].title)) and hasClickAction())
        val top = row.assertIsDisplayed().getUnclippedBoundsInRoot().top
        row.performClick()
        settle()
        assertTrue(editor.search.behind)
        swipe()
        row.assertIsDisplayed()
        rule.runOnIdle { back.dispatchOnBackCancelled() }
        settle()
        assertTrue(editor.search.behind)
        assertFalse(editor.search.open)
        swipe()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertTrue(editor.search.open)
        assertEquals(hits, editor.search.state.hits)
        assertEquals(top, row.assertIsDisplayed().getUnclippedBoundsInRoot().top)
    }

    @Test fun globalSearchOpensTaskAndBackReturnsToSearchThenOrigin() {
        openExample()
        rule.onNodeWithContentDescription("Search vault").performClick()
        settle()
        assertTrue(editor.search.open)

        val field = rule.onNode(hasContentDescription("Search vault") and hasSetTextAction())
        field.performTextInput("cedar")
        settle()
        rule.onNode(hasText("Plant cedar") and hasClickAction()).assertIsDisplayed().performClick()
        settle()

        assertFalse(editor.search.open)
        assertTrue(editor.search.behind)
        assertEquals("Plant cedar", editor.session.task?.title)
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertTrue(editor.search.open)
        assertEquals("cedar", editor.search.state.query)
        assertTrue(editor.session.task == null)
        rule.onNode(hasText("Plant cedar") and hasClickAction()).assertIsDisplayed()

        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertFalse(editor.search.open)
        assertFalse(editor.search.behind)
    }

    @Test fun searchFromVaultHubReturnsToSearchThenVaultHub() {
        openExample()
        rule.onNodeWithText("Vault").performClick()
        settle()
        rule.onNodeWithText("Files").assertIsDisplayed()

        rule.onNodeWithContentDescription("Search vault").performClick()
        settle()
        rule.onNode(hasContentDescription("Search vault") and hasSetTextAction()).performTextInput("cedar")
        settle()
        rule.onNode(hasText("Plant cedar") and hasClickAction()).performClick()
        settle()
        assertEquals("Plant cedar", editor.session.task?.title)

        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertTrue(editor.search.open)
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertFalse(editor.search.open)
        rule.onNodeWithText("Files").assertIsDisplayed()
    }

    @Test fun searchFromProjectToProjectAndTaskReturnsThroughProjectThenSearchThenOrigin() {
        openExample()
        rule.runOnIdle { editor.navigator.openProject("Garden") }
        settle()
        rule.onNodeWithContentDescription("Search vault").performClick()
        settle()
        rule.onNode(hasContentDescription("Search vault") and hasSetTextAction()).performTextInput("Forest")
        settle()
        rule.onNode(hasText("Forest") and hasClickAction() and !hasSetTextAction()).performClick()
        settle()
        assertEquals("Forest", editor.session.place?.project)

        rule.onNode(hasText("Plant cedar") and hasClickAction()).performClick()
        settle()
        assertEquals("Plant cedar", editor.session.task?.title)

        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertFalse(editor.search.open)
        assertEquals("Forest", editor.session.place?.project)
        assertTrue(editor.session.task == null)

        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertTrue(editor.search.open)
        assertEquals("Garden", editor.session.place?.project)

        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertFalse(editor.search.open)
        assertEquals("Garden", editor.session.place?.project)
    }

    @Test fun searchIntoBrokenFolderFileReturnsDirectlyToSearchThenOrigin() {
        openExample()
        val working = editor.session.storage as WorkingBrowser
        working.vault.create("Broken.md", "---\ntype: task\nproject: Forest\nstatus: weird\n---\nFix me\n")
        rule.runOnIdle { editor.navigator.look() }
        settle()
        rule.runOnIdle { editor.navigator.browse("") }
        settle()
        rule.onNodeWithContentDescription("Search vault").performClick()
        settle()
        rule.onNode(hasContentDescription("Search vault") and hasSetTextAction()).performTextInput("Broken")
        settle()
        rule.onNode(hasText("Broken.md", substring = true) and hasClickAction() and !hasSetTextAction()).performClick()
        settle()
        assertEquals("Broken.md", editor.notes.document?.id?.path)

        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertTrue(editor.search.open)
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertFalse(editor.search.open)
        assertEquals("", editor.session.folder)
    }

    @Test fun searchStaysOpenWhileTargetLoadsSoOriginDoesNotFlash() {
        openExample()
        rule.onNodeWithContentDescription("Search vault").performClick()
        settle()
        rule.onNode(hasContentDescription("Search vault") and hasSetTextAction()).performTextInput("cedar")
        settle()
        rule.onNode(hasText("Plant cedar") and hasClickAction()).performClick()
        // Before worker settles, Search remains open so origin never flashes underneath.
        assertTrue(editor.search.open)
        settle()
        assertFalse(editor.search.open)
        assertTrue(editor.search.behind)
        assertEquals("Plant cedar", editor.session.task?.title)
    }

    @Test fun globalSearchShowsStaleNoticeWhenFileDeleted() {
        openExample()
        rule.onNodeWithContentDescription("Search vault").performClick()
        settle()
        val field = rule.onNode(hasContentDescription("Search vault") and hasSetTextAction())
        field.performTextInput("cedar")
        settle()
        val hit = editor.search.state.hits.single()
        (editor.session.storage as WorkingBrowser).vault.delete(hit.version)
        rule.onNode(hasText("Plant cedar") and hasClickAction()).performClick()
        settle()

        assertTrue(editor.search.open)
        assertTrue(editor.search.notice?.contains("moved or deleted") == true)
    }

    @Test fun globalSearchWorksAtDoubleFontScale() {
        openExample()
        scale = 2f
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Search vault").performClick()
        settle()
        rule.onNodeWithText("Tasks").assertIsDisplayed()
        rule.onNodeWithText("Open only").assertIsDisplayed()
    }

    @Test fun inNoteFindHighlightsAndCyclesMatchesInsideNoteEditor() {
        openExample()
        rule.onNodeWithContentDescription("Search vault").performClick()
        settle()
        val searchField = rule.onNode(hasContentDescription("Search vault") and hasSetTextAction())
        searchField.performTextInput("cedar")
        settle()
        rule.onNode(hasText("Plant cedar") and hasClickAction()).performClick()
        settle()
        rule.runOnIdle { editor.navigator.openFile() }
        settle()

        val textField = rule.onNode(hasContentDescription("Note text"))
        textField.performTextInput("\nполив кедра утром и полив вечером")
        settle()

        rule.onNodeWithContentDescription("Note actions").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Find in note").performClick()
        rule.waitForIdle()
        val findField = rule.onNode(hasContentDescription("Find in note") and hasSetTextAction())
        findField.performTextInput("полив")
        rule.waitForIdle()
        rule.onNodeWithText("1 / 2").assertIsDisplayed()

        rule.onNodeWithContentDescription("Next match").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("2 / 2").assertIsDisplayed()

        rule.onNodeWithContentDescription("Previous match").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("1 / 2").assertIsDisplayed()

        rule.onNodeWithContentDescription("Close find").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("1 / 2").assertDoesNotExist()

        // Also test Ctrl+F / Escape shortcut doesn't break editing.
        findField.assertDoesNotExist()
        textField.performKeyInput { pressKey(Key.Enter) }
    }

    @Test fun closingFindAfterDeletingTextClampsSelectionSafely() {
        openExample()
        rule.onNodeWithContentDescription("Search vault").performClick()
        settle()
        val searchField = rule.onNode(hasContentDescription("Search vault") and hasSetTextAction())
        searchField.performTextInput("cedar")
        settle()
        rule.onNode(hasText("Plant cedar") and hasClickAction()).performClick()
        settle()
        rule.runOnIdle { editor.navigator.openFile() }
        settle()

        val textField = rule.onNode(hasContentDescription("Note text"))
        textField.performTextInput("\nуникальноеслово")
        settle()
        rule.onNodeWithContentDescription("Note actions").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Find in note").performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription("Find in note") and hasSetTextAction()).performTextInput("уникальноеслово")
        rule.waitForIdle()
        rule.onNodeWithText("1 / 1").assertIsDisplayed()

        // Shrink the note buffer directly before closing Find so the cached match range exceeds length.
        rule.runOnIdle { editor.notes.textState.edit { replace(0, length, "x") } }
        rule.onNodeWithContentDescription("Close find").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("1 / 1").assertDoesNotExist()
    }

    @Test fun openFileFromTaskOpenedViaSearchFromFolderOpensTaskFile() {
        openExample()
        rule.runOnIdle { editor.navigator.browse("") }
        settle()
        rule.onNodeWithContentDescription("Search vault").performClick()
        settle()
        val searchField = rule.onNode(hasContentDescription("Search vault") and hasSetTextAction())
        searchField.performTextInput("cedar")
        settle()
        rule.onNode(hasText("Plant cedar") and hasClickAction()).performClick()
        settle()
        assertEquals("Plant cedar", editor.session.task?.title)

        rule.runOnIdle { editor.navigator.openFile() }
        settle()
        assertEquals("Forest/Plan.md", editor.notes.document?.id?.path)
    }

    @Test fun independentKeyboardSearchFromEditedCardReturnsThroughSearch() {
        openExample()
        rule.onNodeWithText("Projects").performClick()
        settle()
        rule.onNode(hasText("Forest") and hasClickAction()).performClick()
        settle()
        rule.onNode(hasText("Plant cedar") and hasClickAction()).performClick()
        settle()
        rule.onNodeWithContentDescription("Edit description").performClick()
        settle()
        val origin = editor.session.place
        assertTrue(origin?.card != null)
        val field = rule.onNode(hasContentDescription("Note text") and hasSetTextAction())
        field.performClick()
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        settle()
        assertTrue(editor.search.open)
        rule.onNode(hasContentDescription("Search vault") and hasSetTextAction()).performTextInput("Garden")
        settle()
        rule.onNode(hasText("Garden") and hasClickAction() and !hasSetTextAction()).performClick()
        settle()
        assertEquals("Garden", editor.session.place?.project)
        val searchField = rule.onNode(hasContentDescription("Search vault") and hasSetTextAction())
        searchField.assertDoesNotExist()
        swipe()
        searchField.assertIsDisplayed()
        rule.runOnIdle { back.dispatchOnBackCancelled() }
        settle()
        assertFalse(editor.search.open)
        assertEquals("Garden", editor.session.place?.project)
        searchField.assertDoesNotExist()
        swipe()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertTrue(editor.search.open)
        assertEquals("Garden", editor.search.state.query)
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertFalse(editor.search.open)
        assertEquals(origin?.card, editor.session.place?.card)
    }
}
