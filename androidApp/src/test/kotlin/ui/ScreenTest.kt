package com.ifyou.axonory.ui

import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.ui.common.AxonoryTheme
import com.ifyou.axonory.window.Area
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The screens over private vaults on a real disk. Files are touched when the test says so, as in EditorTest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class ScreenTest {
    @get:Rule val folder = TemporaryFolder()
    @get:Rule val rule = createComposeRule()
    private val threads = Threads()
    private var scale by mutableFloatStateOf(1f)
    private lateinit var editor: Editor

    @Before fun init() {
        val home = folder.newFolder("home").canonicalFile
        assertTrue(home.resolve("Working").mkdir())
        val demo = folder.newFolder("demo").also { it.resolve("Демо.md").writeText("Проба") }
        editor = Editor(threads.scope, threads, Vaults(Prefs(), home, { error("no provider") }) { Demo(demo, it) }, null)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                AxonoryTheme { Surface { VaultScreen(editor) } }
            }
        }
        settle()
    }

    private fun settle() = rule.runOnIdle { threads.settle() }.also { rule.waitForIdle() }
    private fun tap(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performClick()
        settle()
    }
    private fun openExample() {
        rule.onNodeWithText("Создать пример задач").performScrollTo()
        tap("Создать пример задач")
    }
    private fun openProject() {
        openExample()
        tap("Проекты")
        tap("Лес")
    }

    @Test fun firstLaunchOffersOnlyWhatWorks() {
        rule.onNodeWithText("Создать новое").assertIsEnabled()
        rule.onNodeWithText("Открыть существующее").assertIsEnabled()
        rule.onNodeWithText("Скоро").assertDoesNotExist()
        openExample()
        rule.onNodeWithText("Спросить соседей про саженцы").assertIsDisplayed()
        rule.onNodeWithContentDescription("Записать").assertIsDisplayed()
    }

    @Test fun thoughtGoesToTheInbox() {
        openExample()
        rule.onNodeWithContentDescription("Записать").performClick()
        rule.onNodeWithText("В Inbox").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Мысль").performTextInput("Купить лейку")
        tap("В Inbox")
        rule.onNodeWithText("Купить лейку").assertIsDisplayed()
        assertNull(editor.inbox.thought)
    }

    @Test fun taskIsOneTargetAndClosesFromItsCard() {
        openProject()
        val row = rule.onNode(hasText("Посадить кедр") and hasClickAction())
        assertEquals(listOf("высокий приоритет"), row.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription))
        row.performClick()
        settle()
        tap("Закрыть задачу")
        rule.onNodeWithText("Вернуть в открытые").assertIsDisplayed()
    }

    @Test fun largeLettersPutThePriorityUnderTheTitle() {
        openProject()
        fun place(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(place("P1").left > place("Посадить кедр").right)
        scale = 2f
        rule.waitForIdle()
        assertTrue(place("P1").top >= place("Посадить кедр").bottom)
    }

    @Test fun problemOpensItsFile() {
        openExample()
        (editor.session.storage as WorkingBrowser).vault.create("Спор.md", "---\ntype: task\nproject: Лес\nstatus: куда-то\n---\nТекст")
        rule.runOnIdle { editor.navigator.turn(Area.INBOX) }
        settle()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Статус не распознан", substring = true))
        rule.onNode(hasText("Статус не распознан", substring = true) and hasClickAction()).performClick()
        settle()
        assertEquals("Спор.md", editor.notes.document?.id?.path)
        rule.onNode(hasSetTextAction()).assertTextContains("Текст")
    }
}
