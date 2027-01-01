package com.ifyou.axonory.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.WindowSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import com.ifyou.axonory.TestAppStrings
import com.ifyou.axonory.android.storage.PrivateFiles
import com.ifyou.axonory.contract.ObsidianProject
import com.ifyou.axonory.designsystem.AxonoryTheme
import com.ifyou.axonory.files.ArchiveDestination
import com.ifyou.axonory.files.ArchiveDocument
import com.ifyou.axonory.files.Archives
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.SyntheticFolderAccess
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.files.open
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.ui.common.shown
import com.ifyou.axonory.ui.notes.MarkdownHighlighter
import com.ifyou.axonory.ui.notes.Phase
import com.ifyou.axonory.ui.vault.AREA_BAR_TAG
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.views.LinkState
import com.ifyou.axonory.views.MarkdownLink
import com.ifyou.axonory.window.Area
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import com.ifyou.axonory.workflow.ChangeStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** The screens over private vaults on a real disk. Files are touched when the test says so, as in EditorTest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class ScreenTest {
    @get:Rule val folder = TemporaryFolder()

    @get:Rule val rule = createComposeRule()
    private val restoration = StateRestorationTester(rule)
    private val threads = Threads()
    private var window by mutableStateOf<DpSize?>(null)
    private var scale by mutableFloatStateOf(1f)
    private lateinit var view: View
    private lateinit var input: InputModeManager
    private lateinit var back: OnBackPressedDispatcher
    private lateinit var editor: Editor
    private val pulses = mutableListOf<HapticFeedbackType>()
    private val haptic = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            pulses += hapticFeedbackType
        }
    }

    private var picked: Uri? = null
    private val archive get() = folder.root.resolve("synthetic.zip")
    private val access by lazy { SyntheticFolderAccess(folder.root.canonicalFile) }

    private val canceledPicker = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                val value = picked
                picked = null
                if (value == null) {
                    dispatchResult(requestCode, Activity.RESULT_CANCELED, null)
                } else {
                    dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(value))
                }
            }
        }
    }

    @After fun releaseVault() {
        editor.close()
        threads.settle()
    }

    @Before fun init() {
        val home = folder.newFolder("home").canonicalFile
        assertTrue(home.resolve("Working").mkdir())
        val demo = folder.newFolder("demo").also { it.resolve("Демо.md").writeText("Проба") }
        val archives = object : Archives(home, { RuntimeEnvironment.getApplication().contentResolver }, threads.workerDispatcher) {
            override fun open(uri: Uri) = archive.inputStream()
            override fun destination(tree: Uri, name: String) = staged(folder.newFile("$name.partial"))
            private fun staged(stage: File): ArchiveDestination {
                return object : ArchiveDestination {
                    override val name = stage.name
                    override fun write(copy: (java.io.OutputStream) -> Unit) = stage.outputStream().use(copy)
                    override fun read() = stage.inputStream()
                    override fun taken() = archive.exists()
                    override fun publish(): ArchiveDocument {
                        check(!archive.exists() && stage.renameTo(archive))
                        return object : ArchiveDocument {
                            override val name = archive.name
                            override fun read() = archive.inputStream()
                        }
                    }
                }
            }
        }
        editor = Editor(
            threads.scope,
            threads.workerDispatcher,
            Vaults(InMemoryVaultPreferences(), home, {
                error("no provider")
            }, folderAccess = access, strings = TestAppStrings, archives = archives) { Demo(demo, it) },
            null,
            threads.workerScope,
            TestAppStrings,
        )
        restoration.setContent {
            view = LocalView.current
            input = LocalInputModeManager.current
            back = requireNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, scale),
                LocalActivityResultRegistryOwner provides canceledPicker,
                LocalHapticFeedback provides haptic,
            ) {
                val screen: @Composable () -> Unit = { AxonoryTheme { Surface { VaultScreen(editor) } } }
                val size = window
                if (size == null) screen() else DeviceConfigurationOverride(DeviceConfigurationOverride.WindowSize(size), screen)
            }
        }
        settle()
    }

    private fun settle() = rule.runOnIdle { threads.settle() }.also { rule.waitForIdle() }

    /** A row of a page may lie below its edge. */
    private fun scrollTap(label: String) {
        rule.onNode(hasScrollAction() and hasAnyDescendant(hasClickAction())).performScrollToNode(hasText(label))
        tap(label)
    }

    /** The sheet with all vaults opens from the first row of the tab. */
    private fun openVaults() {
        tap("Vault")
        scrollTap("Open now · switch vault")
    }

    private fun openVaultPage(title: String) {
        tap("Vault")
        scrollTap(title)
    }

    /** The page of copies stays below the page of one copy. */
    private fun copiesAction(label: String) {
        if (rule.onAllNodesWithText("Backup, one ZIP").fetchSemanticsNodes().isEmpty()) openVaultPage("Copies and transfer")
        scrollTap(label)
    }

    private fun backupThroughPages() {
        copiesAction("Create backup")
        rule.onNodeWithText("not encrypted", substring = true).assertExists()
        picked = Uri.fromFile(folder.root)
        tap("Choose folder")
        rule.onNodeWithText("Backup verified and saved", substring = true).assertExists()
        tap("Close")
    }

    @Test fun incompleteBackupRequiresSeparateConsentAtDoubleFontSize() {
        openExample()
        val id = editor.session.own!!.identity
        val vault = (editor.session.storage as WorkingBrowser).vault
        val note = vault.create("Missing.md", "base").document!!
        assertTrue(note.checkpoint("waiting"))
        val file = folder.root.resolve("home/Working/$id/" + note.version!!.noteId + ".md")
        assertTrue(file.delete())
        fun start() {
            copiesAction("Create backup")
            picked = Uri.fromFile(folder.root)
            tap("Choose folder")
            rule.onNodeWithText("Note · Missing.md").assertExists()
            assertEquals(1, headings("Incomplete backup · missing files"))
        }
        start()
        rule.runOnIdle { scale = 2f }
        settle()
        rule.onNodeWithText("Save incomplete backup").assertIsDisplayed()
        tap("Go back to repair")
        assertFalse(archive.exists())
        tap("Close")
        start()
        tap("Save incomplete backup")
        rule.onNodeWithText("Note · Missing.md").assertExists()
        tap("Close")
        repeat(2) { attempt ->
            copiesAction("Restore backup")
            picked = Uri.fromFile(archive)
            tap("Choose archive")
            rule.onNodeWithText("Note · Missing.md").assertExists()
            assertEquals(1, editor.vaults.ids.size)
            tap(if (attempt == 0) "Cancel" else "Restore incomplete backup")
            tap("Close")
        }
        assertEquals(2, editor.vaults.ids.size)
        assertEquals("waiting", vault.read("Missing.md").document!!.initial)
        assertFalse(file.exists())
    }

    @Test fun privateSampleBackupAndForkThroughPickersKeepTheOriginalOpen() {
        openExample()
        val original = editor.session.own!!.identity
        backupThroughPages()
        copiesAction("Restore backup")
        picked = Uri.fromFile(archive)
        tap("Choose archive")
        rule.onNodeWithText("Vault restored", substring = true).assertExists()
        tap("Close")
        assertEquals(original, editor.session.own!!.identity)
        assertEquals(2, editor.vaults.ids.size)
    }

    @Test fun restoringAnActiveIdentityOrACorruptArchiveNeverAddsAVault() {
        openExample()
        backupThroughPages()
        copiesAction("Restore backup")
        rule.onNode(isToggleable()).performClick()
        picked = Uri.fromFile(archive)
        tap("Choose archive")
        rule.onNodeWithText("Vault ID is unavailable", substring = true).assertExists()
        tap("Close")
        archive.writeText("damaged")
        copiesAction("Restore backup")
        picked = Uri.fromFile(archive)
        tap("Choose archive")
        rule.onNodeWithText("Cannot read or verify", substring = true).assertExists()
        assertEquals(1, editor.vaults.ids.size)
    }

    @Test
    @Config(qualifiers = "w1280dp-h1000dp")
    fun folderBackupAndForkThroughPickersPublishANewChild() {
        resize(1280, 900)
        val (tree, original) = access.createVault("Source", "Garden", "mint.md", "mint")
        picked = tree
        tap("Open existing")
        assertEquals(original, editor.session.own!!.identity)
        openFiles()
        tap("mint")
        if (editor.notes.page != null) {
            rule.onNodeWithContentDescription("Edit note").performClick()
            settle()
        }
        rule.onNode(hasSetTextAction()).performTextInput("fresh draft")
        settle()
        // Leaving saves the text, unless the file has changed outside. Then it stays a draft.
        folder.root.resolve("Source/Garden/mint.md").appendText("\noutside")
        repeat(3) { goBack() }
        backupThroughPages()
        copiesAction("Restore backup")
        picked = Uri.fromFile(archive)
        tap("Choose archive")
        val parent = folder.newFolder("Destination")
        val destination = Uri.fromFile(parent)
        access.register(destination, parent.name)
        picked = destination
        tap("Choose folder")
        rule.onNodeWithText("Vault restored", substring = true).assertExists()
        tap("Close")
        assertEquals(original, editor.session.own!!.identity)
        assertEquals(2, editor.vaults.links.size)
        val restored = parent.listFiles()!!.single()
        val fork = editor.vaults.links.keys.single { it != original }
        val drafts = folder.root.resolve("home/Folders/$fork").listFiles()!!.filter { it.name.endsWith(".draft") }
        assertTrue(drafts.single().readText().contains("fresh draft"))
        assertTrue(restored.resolve(".axonory/index").isFile)
        assertEquals(folder.root.resolve("Source/Garden/mint.md").readText(), restored.resolve("mint.md").readText())
    }

    private fun tap(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performClick()
        settle()
    }

    /** Edges of letters and circles are rounded differently after a shift. A card differs from the ground by more. */
    private fun alike(a: Color, b: Color) = maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue)) < 0.03f

    /** A slow Back gesture that is still held. */
    private fun swipe() {
        rule.runOnIdle {
            back.dispatchOnBackStarted(BackEventCompat(0f, 300f, 0f, BackEventCompat.EDGE_LEFT))
            back.dispatchOnBackProgressed(BackEventCompat(220f, 300f, 0.65f, BackEventCompat.EDGE_LEFT))
        }
        rule.waitForIdle()
    }
    private fun openExample() {
        rule.onNodeWithText("Try a sample").performScrollTo()
        tap("Try a sample")
    }
    private fun openProject() {
        openExample()
        tap("Projects")
        tap("Forest")
    }

    @Test fun sampleHasAReadableNameAndKeepsTechnicalDetailsInVaultInfo() {
        openExample()
        val sample = requireNotNull(editor.session.own)
        rule.onNodeWithText(sample.identity, substring = true).assertDoesNotExist()
        openVaults()
        // The menu only switches. What removes a vault is on its page.
        rule.onNodeWithText("Create local vault").assertExists()
        rule.onNodeWithContentDescription("Delete “Sample vault”…").assertDoesNotExist()
        tap("Inside the app") // the open vault: the menu has nothing to do
        rule.onNodeWithText("Create local vault").assertDoesNotExist()
        openVaultPage("About this vault")
        rule.onNodeWithText(sample.identity).assertExists()
        rule.onNodeWithText("Delete permanently…").assertExists()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        rule.onNodeWithContentDescription("Settings").assertDoesNotExist()
        scrollTap("Copies and transfer")
        rule.onNodeWithText("Import folder copy").performScrollTo().assertIsDisplayed()
    }

    /** No frame shows the page without its sheet before the sheet has left, and a second tap does nothing. */
    @Test fun aSheetLeavesBeforeThePageComes() {
        openExample()
        openVaults()
        rule.mainClock.autoAdvance = false
        val row = rule.onNode(hasText("Create local vault") and hasClickAction())
        row.performClick()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        row.assertExists()
        rule.onNodeWithText("Choose location").assertDoesNotExist()
        row.performClick()
        rule.mainClock.autoAdvance = true
        settle()
        rule.onNodeWithText("Choose location").assertIsDisplayed()
        rule.onNodeWithText("Open existing").assertDoesNotExist()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        rule.onNodeWithText("Choose location").assertDoesNotExist()
        rule.onNodeWithText("Open existing").assertDoesNotExist()
        rule.onNodeWithText("Open now · switch vault").assertIsDisplayed()
    }

    private fun headings(title: String) = rule.onAllNodes(hasText(title) and isHeading()).fetchSemanticsNodes().size

    @Test fun aTabHasOneNameAndOnlyItsVaultPageNamesTheVault() {
        openExample()
        for (tab in listOf("Inbox", "Projects")) {
            tap(tab)
            assertEquals(1, headings(tab))
            rule.onNodeWithText("Sample vault").assertDoesNotExist()
            rule.onNodeWithContentDescription("Choose vault").assertDoesNotExist()
            rule.onNodeWithContentDescription("Search vault").assertIsDisplayed()
        }
        tap("Vault")
        assertEquals(1, headings("Vault"))
        rule.onNode(hasText("Sample vault") and hasClickAction()).assertIsDisplayed()
        rule.onNodeWithContentDescription("Search vault").assertIsDisplayed()
    }

    @Test fun theNameOfATabStaysAboveAScrolledList() {
        openExample()
        tap("Vault")
        fun top() = rule.onNode(hasText("Vault") and isHeading()).assertIsDisplayed().getUnclippedBoundsInRoot().top
        val before = top()
        rule.onNode(hasScrollAction() and hasAnyDescendant(hasClickAction())).performScrollToNode(hasText("App settings"))
        assertEquals(before, top())
    }

    @Test fun anotherVaultOpensFromTheVaultTab() {
        openExample()
        val sample = editor.session.own!!.identity
        val (tree, linked) = access.createVault("Source", "Исследования и заметки для сада", "mint.md", "mint")
        openVaults()
        picked = tree
        tap("Open existing")
        assertEquals(linked, editor.session.own!!.identity)
        assertEquals(1, headings("Inbox"))
        tap("Vault")
        rule.onNode(hasText("Исследования и заметки для сада") and hasText("Open now · switch vault")).assertIsDisplayed()
        openVaults()
        tap("Inside the app")
        assertEquals(sample, editor.session.own!!.identity)
        rule.onNodeWithText("Ask neighbors about saplings").assertIsDisplayed()
    }

    @Test fun theDemoLeadsToTheOtherVaultsInLettersOfAnySize() {
        rule.runOnIdle { editor.vaults.open(null) }
        settle()
        for (size in listOf(1f, 2f)) {
            rule.runOnIdle { scale = size }
            settle()
            assertEquals(1, headings("Files"))
            assertEquals("Demo", button("Choose vault").assertIsDisplayed().state())
            rule.onNodeWithContentDescription("Settings").assertIsDisplayed()
        }
        button("Choose vault").performClick()
        settle()
        rule.onNodeWithText("Open existing").assertExists()
    }

    @Test
    @Config(qualifiers = "w1280dp-h1000dp")
    fun theInboxKeepsItsNameBesideAnOpenEntry() {
        resize(1280, 900)
        openExample()
        tap("Ask neighbors about saplings")
        assertEquals(1, headings("Inbox"))
        rule.onNodeWithContentDescription("Search vault").assertDoesNotExist()
    }

    @Test fun pagesOfTheVaultReturnOneByOneAndOutliveARestart() {
        openExample()
        openVaultPage("Copies and transfer")
        scrollTap("Save copy to folder")
        rule.onNodeWithText("Choose location").assertIsDisplayed()
        swipe()
        rule.runOnIdle { back.dispatchOnBackCancelled() }
        settle()
        rule.onNodeWithText("Choose location").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        settle()
        rule.onNodeWithText("Choose location").assertIsDisplayed()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        rule.onNodeWithText("Backup, one ZIP").assertIsDisplayed()
        scrollTap("Create backup")
        rule.onNodeWithText("Choose folder").assertIsDisplayed()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        rule.onNodeWithText("Backup, one ZIP").assertIsDisplayed()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        rule.onNodeWithText("Backup, one ZIP").assertDoesNotExist()
        rule.onNodeWithText("Copies and transfer").assertExists()
    }

    @Test fun aRestoredVaultOpensFromItsPage() {
        openExample()
        val original = editor.session.own!!.identity
        backupThroughPages()
        copiesAction("Restore backup")
        picked = Uri.fromFile(archive)
        tap("Choose archive")
        tap("Open vault")
        assertNotEquals(original, editor.session.own!!.identity)
        rule.onNodeWithText("Ask neighbors about saplings").assertIsDisplayed()
        rule.onNodeWithText("Backup, one ZIP").assertDoesNotExist()
    }

    @Test fun aVaultLeavesFromItsPageOnlyAfterTheQuestion() {
        openExample()
        val first = editor.session.own!!.identity
        openVaultPage("About this vault")
        scrollTap("Delete permanently…")
        tap("Cancel")
        assertEquals(first, editor.session.own!!.identity)
        scrollTap("Delete permanently…")
        tap("Delete permanently")
        assertNull(editor.session.storage)
        rule.onNodeWithText("Create local vault").assertExists()
        rule.onNodeWithText("About this vault").assertDoesNotExist()
    }

    @Test fun cancelingEitherFolderPickerLeavesStorageEmpty() {
        tap("Open existing")
        rule.onNodeWithText("Create local vault").assertIsEnabled()
        assertNull(editor.session.storage)
        tap("Create local vault")
        tap("Choose location")
        rule.onNodeWithText("Choose location").assertExists()
        assertNull(editor.session.storage)
        assertTrue(editor.vaults.ids.isEmpty())
        assertTrue(editor.vaults.links.isEmpty())
    }

    @Test fun firstLaunchOffersOnlyWhatWorks() {
        rule.onNodeWithText("Create local vault").assertIsEnabled()
        rule.onNodeWithText("Open existing").assertIsEnabled()
        rule.onNodeWithText("Try editor").assertDoesNotExist()
        rule.onNodeWithText("Import folder copy").assertDoesNotExist()
        rule.onNodeWithText("Create sample tasks").assertDoesNotExist()
        rule.onNodeWithText("Soon").assertDoesNotExist()
        openExample()
        rule.onNodeWithText("Ask neighbors about saplings").assertIsDisplayed()
        rule.onNodeWithContentDescription("Write").assertIsDisplayed()
    }

    private fun SemanticsNodeInteraction.checkKeyboard(sentences: Boolean, multiline: Boolean = false, action: Int? = null) {
        performClick()
        rule.runOnIdle {
            val info = EditorInfo()
            requireNotNull(view.onCreateInputConnection(info))
            val caps =
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            assertEquals(if (sentences) InputType.TYPE_TEXT_FLAG_CAP_SENTENCES else 0, info.inputType and caps)
            if (action != null) assertEquals(action, info.imeOptions and EditorInfo.IME_MASK_ACTION)
            assertEquals(multiline, info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0)
            if (!sentences) assertEquals(0, info.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        }
    }

    @Test fun vaultNameKeepsNextAction() {
        tap("Create local vault")
        rule.onNode(hasSetTextAction()).checkKeyboard(sentences = true, action = EditorInfo.IME_ACTION_NEXT)
    }

    @Test fun plainNotePathKeepsDoneAction() {
        openExample()
        rule.runOnIdle { editor.forms.createNote() }
        settle()
        rule.onNode(hasSetTextAction()).checkKeyboard(sentences = false, action = EditorInfo.IME_ACTION_DONE)
    }

    @Test fun projectStartsWithFocusedNameAndRevealsCollisionsAtDoubleScale() {
        openExample()
        scale = 2f
        rule.runOnIdle { editor.forms.propose(FormKind.Project) }
        settle()
        rule.onNodeWithText("Path from root").assertDoesNotExist()
        rule.onNodeWithText("Name").assertIsFocused().performTextInput("Forest")
        rule.onNodeWithText("Create project").assertIsNotEnabled()
        rule.onNodeWithText("A project with this name already exists").assertExists()
        val path = rule.onNodeWithText("Path from root")
        path.performScrollTo().assertIsDisplayed().assertTextContains("Forest.md")
        path.performTextClearance()
        path.performTextInput("Alternate.md")
        rule.onNodeWithText("Create project").assertIsNotEnabled()
        rule.runOnIdle { back.onBackPressed() }
        rule.waitForIdle()
        tap("Stay")
        path.assertTextContains("Alternate.md")
        rule.runOnIdle { back.onBackPressed() }
        rule.waitForIdle()
        tap("Close")
        assertNull(editor.forms.form)
        assertTrue(!editor.session.board!!.containsPath("Alternate.md"))
    }

    @Test fun priorityCanBeClearedBeforeCreatingATask() {
        openProject()
        rule.runOnIdle { editor.forms.propose(FormKind.Task) }
        settle()
        rule.onNodeWithText("Title").performTextInput("Collect seeds")
        rule.onNodeWithText("None").assertIsSelected()
        rule.onNodeWithText("Create task").assertIsEnabled()
        tap("P1")
        tap("None")
        val id = editor.forms.form!!.id
        tap("Create task")
        val saved = requireNotNull(editor.session.board!!.note(id))
        assertEquals("Collect seeds", saved.title)
        assertNull(saved.priority)
    }

    @Test fun taskTitleAndPathRequestDifferentKeyboards() {
        openExample()
        rule.runOnIdle { editor.forms.propose(FormKind.Task) }
        settle()
        rule.onNodeWithText("Title").checkKeyboard(sentences = true)
        rule.onNodeWithText("Path from root").assertDoesNotExist()
        rule.onNodeWithText("Advanced").performClick()
        rule.onNodeWithText("Path from root").checkKeyboard(sentences = false)
    }

    @Test fun reviewTitleAndFilenameRequestDifferentKeyboards() {
        openExample()
        val id = editor.session.board!!.inbox.first().expected.noteId
        rule.runOnIdle { editor.navigator.openEntry(id) }
        settle()
        rule.onNodeWithText("Title").checkKeyboard(sentences = true)
        rule.onNodeWithText("Filename").assertDoesNotExist()
        tap("Advanced")
        rule.onNodeWithText("Filename").checkKeyboard(sentences = false)
    }

    @Test fun thoughtGoesToTheInbox() {
        openExample()
        rule.onNodeWithContentDescription("Write").performClick()
        rule.onNodeWithText("Add to Inbox").assertIsNotEnabled()
        val thought = rule.onNodeWithContentDescription("Thought")
        thought.checkKeyboard(sentences = true, multiline = true)
        thought.performTextInput("draft")
        thought.performTextClearance()
        rule.onNodeWithText("Add to Inbox").assertIsNotEnabled()
        thought.performTextInput("Купить лейку")
        pulses.clear()
        tap("Add to Inbox")
        rule.onNodeWithText("Купить лейку").assertIsDisplayed()
        assertNull(editor.inbox.thought)
        assertEquals(listOf(HapticFeedbackType.Confirm), pulses)
    }

    private fun button(description: String) = rule.onNode(hasContentDescription(description) and hasClickAction())
    private fun SemanticsNodeInteraction.state() = fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
    private fun openTasks() = editor.session.board!!.openTasks.map { it.note.title }

    @Test fun rowOpensTheCardBesideItsOwnTargets() {
        openProject()
        val row = rule.onNode(hasText("Plant cedar") and hasClickAction())
        assertEquals("Open task", row.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals("Open", button("Close task: Plant cedar").state())
        assertEquals("high priority", button("Change priority: Plant cedar").state())
        for (part in listOf("Close task: Plant cedar", "Change priority: Plant cedar")) {
            val bounds = button(part).getUnclippedBoundsInRoot()
            assertTrue(bounds.right - bounds.left >= 48.dp && bounds.bottom - bounds.top >= 48.dp)
        }
        row.performClick()
        settle()
        tap("Close task")
        rule.onNodeWithText("Reopen").assertIsDisplayed()
    }

    @Test fun taskClosesFromTheListAndComesBack() {
        openProject()
        val before = openTasks()
        button("Close task: Plant cedar").performClick()
        rule.waitForIdle()
        assertEquals("Done, Saving…", button("Reopen task: Plant cedar").state())
        settle()
        assertNull(editor.session.task)
        assertEquals(before - "Plant cedar", openTasks())
        rule.onNodeWithText("Task closed: Plant cedar").assertIsDisplayed()
        tap("Undo")
        assertEquals(before, openTasks())
        rule.onNodeWithText("Undo").assertDoesNotExist()
        assertEquals("Open", button("Close task: Plant cedar").assertIsDisplayed().state())
    }

    /** Only what is confirmed is felt, once, wherever it was done. */
    @Test fun closingATaskIsFeltOnceInTheListAndInTheCard() {
        openProject()
        pulses.clear()
        button("Close task: Plant cedar").performClick()
        rule.waitForIdle()
        assertTrue("nothing is confirmed yet", pulses.isEmpty())
        settle()
        assertEquals(listOf(HapticFeedbackType.Confirm), pulses)
        tap("Undo")
        button("Change priority: Plant cedar").performClick()
        tap("No priority")
        assertEquals("neither the undo nor a priority", 1, pulses.size)
        tap("Plant cedar")
        tap("Close task")
        assertEquals(2, pulses.size)
        tap("Reopen")
        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals("neither a reopened task nor a screen built anew", 2, pulses.size)
    }

    @Test fun refusedClosingIsNotFelt() {
        openProject()
        val file = taskFile("Plant cedar")
        file.writeText(file.readText() + "\nTheirs")
        pulses.clear()
        button("Close task: Plant cedar").performClick()
        settle()
        assertFalse("status: done" in file.readText())
        assertTrue("Theirs" in file.readText())
        assertTrue(pulses.isEmpty())
    }

    @Test fun everyClosedTaskIsFelt() {
        fill(5)
        val rows = openTasks().take(3)
        pulses.clear()
        for (title in rows) {
            button("Close task: $title").performClick()
            rule.waitForIdle()
        }
        // All of them are written before the next frame.
        settle()
        assertTrue(openTasks().none { it in rows })
        assertEquals(rows.map { HapticFeedbackType.Confirm }, pulses)
    }

    /** The task is done, but not by this attempt. */
    @OptIn(com.ifyou.axonory.workflow.RunsCommands::class)
    @Test
    fun taskClosedElsewhereIsNotFelt() {
        openProject()
        val note = editor.session.board!!.openTasks.first { it.note.title == "Plant cedar" }.note
        val vault = (editor.session.storage as WorkingBrowser).store
        assertTrue(BoardController(vault).show("Forest", ChangeStatus(note.version, TaskStatus.DONE)).confirmed)
        pulses.clear()
        button("Close task: Plant cedar").performClick()
        settle()
        assertEquals(TaskStatus.DONE, editor.session.board!!.note(note.version.noteId)?.status)
        assertTrue(pulses.isEmpty())
    }

    @Test fun priorityChangesFromTheListAndCanBeTakenAway() {
        openProject()
        button("Change priority: Plant cedar").performClick()
        tap("No priority")
        assertEquals("no priority", button("Change priority: Plant cedar").state())
        rule.onNodeWithText("Priority removed: Plant cedar").assertIsDisplayed()
        tap("Undo")
        assertEquals("high priority", button("Change priority: Plant cedar").state())
        // The card offers the same.
        tap("Plant cedar")
        tap("P1")
        tap("No priority")
        rule.onNode(hasText("Not set") and hasClickAction()).assertIsDisplayed()
    }

    @Test fun rowWithUnsavedTextTellsWhyItStays() {
        openProject()
        val note = editor.session.board!!.openTasks.first { it.note.title == "Plant cedar" }.note
        rule.runOnIdle {
            assertTrue((editor.session.storage as WorkingBrowser).vault.read(note.path).document!!.checkpoint("half a thought"))
            editor.session.send(WindowIntent.Reload)
        }
        settle()
        assertEquals("Open, Has unsaved changes", button("Close task: Plant cedar").state())
        for (part in listOf("Close task: Plant cedar", "Change priority: Plant cedar")) {
            button(part).performClick()
            settle()
            rule.onNodeWithText("This task has unsaved changes. Open the task to save or discard them first.").assertIsDisplayed()
            rule.runOnIdle { editor.showMessage("") }
        }
        assertEquals(note.version, editor.session.board!!.note(note.version.noteId)?.version)
    }

    private fun fill(count: Int, type: String = "task", project: String? = "Forest") {
        openProject()
        rule.runOnIdle {
            val vault = (editor.session.storage as WorkingBrowser).vault
            repeat(count) {
                val title = "Row ${it.toString().padStart(4, '0')}"
                val fields = listOfNotNull("type: $type", "title: $title", project?.let { name -> "project: $name" })
                val task = if (type == "task") listOf("status: open", "priority: P2") else emptyList()
                val text = (listOf("---") + fields + task + listOf("---", "")).joinToString("\n")
                assertEquals(Status.OK, vault.create("$title.md", text).status)
            }
            editor.session.send(WindowIntent.Reload)
        }
        settle()
    }

    /** The card of the plan in a project that has been kept in Obsidian. */
    private fun openPlan() {
        val id = java.util.UUID.randomUUID().toString()
        val vault = folder.root.canonicalFile.resolve("home/Working/$id").also { assertTrue(it.mkdir()) }
        assertEquals(Status.OK, WorkingVault(PrivateFiles(vault)).initialize(ObsidianProject).status)
        rule.runOnIdle { editor.vaults.open(id) }
        settle()
        tap("Projects")
        rule.onNode(hasScrollAction()).performScrollToNode(hasText(ObsidianProject.NAME))
        tap(ObsidianProject.NAME)
        tap("План посадки 🌲")
    }
    private fun follow(name: String, below: Float = 0f) {
        // Only the blocks in sight are laid out.
        rule.onNode(hasScrollAction() and !hasSetTextAction()).run {
            performScrollToNode(hasText(name, substring = true))
            if (below > 0f) performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> assertTrue(scroll(0f, below)) }
        }
        rule.waitForIdle()
        // The sign of a list row is a text of its own, so the row is looked at in parts.
        val line = rule.onAllNodes(hasText(name, substring = true) and hasAnyAncestor(hasScrollAction()), useUnmergedTree = true).onFirst()
        val text = line.fetchSemanticsNode().config[SemanticsProperties.Text].single()
        line.performFirstLinkClick { text.substring(it.start, it.end).startsWith(name) }
        settle()
    }
    private fun page() = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Description")))
        .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    @Test fun linksLeadThroughCardsAndBackToTheSameLine() {
        openPlan()
        follow("#Приёмка")
        rule.onNodeWithText("Приёмка").assertIsDisplayed()
        assertNull(editor.session.landing)
        assertTrue(page() > 0)
        follow("Корни", below = 60f)
        assertEquals(0f, page())
        rule.onNodeWithText("Корни: й и ё").assertIsDisplayed()
        follow("Назад к плану")
        assertEquals(0f, page())
        rule.runOnIdle { back.onBackPressed() }
        settle()
        // The card below is seen during the gesture, with its text and where it was left.
        swipe()
        rule.onNodeWithText("Что связано").assertExists()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertNull(editor.session.place?.linked)
        rule.onNodeWithText("План посадки 🌲").assertExists()
        assertTrue(page() > 0)
        follow("Решения")
        assertEquals(ObsidianProject.NOTES, editor.notes.document?.id?.path)
        rule.runOnIdle { back.onBackPressed() }
        settle()
        follow("мысль")
        // The entry lies on the card with the link, so the list of projects stays below both.
        assertEquals(Route.Inbox, editor.session.place?.route)
        assertEquals(Area.PROJECTS, editor.session.area)
        rule.runOnIdle { back.onBackPressed() }
        settle()
        rule.onNodeWithText("План посадки 🌲").assertExists()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        rule.onNodeWithText("Description").assertDoesNotExist()
        assertEquals(ObsidianProject.NAME, editor.session.place?.project)
    }

    /** A long note with a heading far below and links on its first lines. */
    @Test fun boldWordsOfALongTextAreSeenInTheField() {
        openExample()
        rule.runOnIdle {
            val part = "Plant the cedar and water it.\n\n"
            (editor.session.storage as WorkingBrowser).vault.create("Deep.md", part.repeat(MarkdownHighlighter.QUICK / part.length + 2))
            editor.session.send(WindowIntent.Reload)
        }
        settle()
        rule.runOnIdle { editor.navigator.open("Deep.md") }
        settle()
        button("Edit note").performClick()
        rule.waitForIdle()
        val at = editor.notes.draft.text.indexOf("cedar")
        fun bold(): Boolean {
            val found = mutableListOf<TextLayoutResult>()
            rule.onNode(hasContentDescription("Note text") and hasSetTextAction())
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(found)) }
            return found.single().layoutInput.text.spanStyles.any { it.start == at + 2 && it.item.fontWeight == FontWeight.Bold }
        }
        rule.runOnIdle { editor.notes.textState.edit { selection = TextRange(at + 2) } }
        rule.onNodeWithContentDescription("Bold").performClick()
        rule.waitForIdle()
        assertEquals("**cedar**", editor.notes.draft.text.substring(at, at + 9))
        assertEquals(TextRange(at + 4), editor.notes.draft.selection)
        rule.waitUntil(10_000) { bold() }
        rule.onNodeWithContentDescription("Bold").performClick()
        rule.waitUntil(10_000) { !bold() }
        assertEquals("cedar", editor.notes.draft.text.substring(at, at + 5))
    }

    private fun edit(text: String) {
        openExample()
        rule.runOnIdle {
            (editor.session.storage as WorkingBrowser).vault.create("Live.md", text)
            editor.session.send(WindowIntent.Reload)
        }
        settle()
        rule.runOnIdle { editor.navigator.open("Live.md") }
        settle()
        button("Edit note").performClick()
        noteField().requestFocus()
        rule.waitForIdle()
    }

    private fun noteField() = rule.onNode(hasContentDescription("Note text") and hasSetTextAction())

    private fun layoutOfField(): TextLayoutResult {
        val found = mutableListOf<TextLayoutResult>()
        noteField().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(found)) }
        return found.single()
    }

    private fun touch(place: Int) {
        val box = layoutOfField().getBoundingBox(place).center
        noteField().performTouchInput { click(box) }
        rule.waitForIdle()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun aTouchTicksACheckAndLeavesTheCursor() {
        val text = "Words\n\n- [ ] cedar\n- [x] maple\n"
        edit(text)
        rule.runOnIdle { editor.notes.textState.edit { selection = TextRange(3) } }
        rule.waitForIdle()
        touch(text.indexOf("[ ]") + 1)
        assertEquals("Words\n\n- [x] cedar\n- [x] maple\n", editor.notes.draft.text)
        assertEquals(TextRange(3), editor.notes.draft.selection)
        touch(text.indexOf("[x]") + 1)
        assertEquals("Words\n\n- [x] cedar\n- [ ] maple\n", editor.notes.draft.text)
        // Beside the box it is the field that is touched.
        touch(text.indexOf("maple") + 2)
        assertEquals("Words\n\n- [x] cedar\n- [ ] maple\n", editor.notes.draft.text)
        assertTrue(editor.notes.textState.selection.min >= text.indexOf("maple"))
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun draggingFromACheckboxScrollsWithoutTicking() {
        val text = "Water the maple.\n".repeat(10) + "- [ ] cedar\n" + "Water the maple.\n".repeat(100)
        edit(text)
        fun scrolled() = rule.onNode(hasScrollAction() and hasAnyDescendant(hasContentDescription("Note text")))
            .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        // Move cursor off the checkbox so it stays collapsed in Live Preview.
        rule.runOnIdle { editor.notes.textState.edit { selection = TextRange(3) } }
        rule.waitForIdle()
        val box = layoutOfField().getBoundingBox(text.indexOf("[ ]") + 1).center
        // Swiping vertically starting directly on the checkbox scrolls instead of toggling it.
        val before = scrolled()
        noteField().performTouchInput {
            swipe(start = box, end = box + Offset(0f, -260f), durationMillis = 100)
        }
        rule.waitForIdle()
        assertTrue("expected scroll above $before, got ${scrolled()}", scrolled() > before)
        assertEquals(text, editor.notes.draft.text)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun draggingAwayFromACheckboxCancelsTick() {
        val text = "Water the maple.\n".repeat(10) + "- [ ] cedar\n" + "Water the maple.\n".repeat(100)
        edit(text)
        rule.runOnIdle { editor.notes.textState.edit { selection = TextRange(3) } }
        rule.waitForIdle()
        val box = layoutOfField().getBoundingBox(text.indexOf("[ ]") + 1).center
        noteField().performTouchInput {
            down(box)
            moveBy(Offset(140f, 0f))
            up()
        }
        rule.waitForIdle()
        assertEquals(text, editor.notes.draft.text)
    }

    /** The address of a link takes many lines while the cursor is in the link. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun theLineOfTheCursorStaysWhenSignsAboveItGo() {
        val text = "[cedar](https://example.org/${"a".repeat(600)})\n" + "Water the maple.\n".repeat(100)
        edit(text)
        val place = text.length / 2
        fun scrolled() = rule.onNode(hasScrollAction() and hasAnyDescendant(hasContentDescription("Note text")))
            .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        fun height() = layoutOfField().run { getLineTop(getLineForOffset(place)) } - scrolled()
        rule.runOnIdle { editor.notes.textState.edit { selection = TextRange(place) } }
        rule.waitForIdle()
        val short = layoutOfField().lineCount
        rule.runOnIdle { editor.notes.textState.edit { selection = TextRange(3) } }
        rule.waitForIdle()
        assertTrue(layoutOfField().lineCount > short + 5)
        while (height() > 200) {
            noteField().performTouchInput { swipeUp(startY = visibleSize.height * 0.5f, endY = visibleSize.height * 0.5f - 150f) }
            rule.waitForIdle()
        }
        val before = height()
        assertTrue("$before", before > 0)
        rule.runOnIdle { editor.notes.textState.edit { selection = TextRange(place) } }
        rule.waitForIdle()
        assertEquals(short, layoutOfField().lineCount)
        assertEquals(before, height(), 1f)
    }

    private fun openLongNote() {
        openExample()
        rule.runOnIdle {
            val vault = (editor.session.storage as WorkingBrowser).vault
            val lines = (1..200).joinToString("\n\n") { "Line $it of the forest" }
            vault.create("Long.md", "# Long\n\n[[Short]] and [[#Far]]\n\n$lines\n\n## Far\n\nThe end.\n")
            vault.create("Short.md", "Back to [[Long#Far]]")
            editor.session.send(WindowIntent.Reload)
        }
        settle()
        rule.runOnIdle { editor.navigator.open("Long.md") }
        settle()
    }
    private fun pageOfNote() = rule.onNode(hasContentDescription("Note text") and hasScrollAction())

    /** The title of a note may have the same words. */
    private fun onPage(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(hasContentDescription("Note text")))

    @Test fun noteIsReadAndEditedAtTheSamePlace() {
        openLongNote()
        rule.onNodeWithText("Line 1 of the forest").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        pageOfNote().performScrollToNode(hasText("Line 90 of the forest"))
        rule.waitForIdle()
        val top = editor.notes.anchor
        assertTrue(top > 0)
        button("Edit note").performClick()
        rule.waitForIdle()
        val field = rule.onNode(hasSetTextAction())
        field.assertTextContains("Line 90 of the forest", substring = true)
        assertEquals(top.toFloat(), editor.notes.anchor.toFloat(), 40f)
        assertEquals(false, editor.notes.typing)
        button("Read note").performClick()
        settle()
        field.assertDoesNotExist()
        rule.onNodeWithText("Line 90 of the forest").assertIsDisplayed()
        // The keyboard goes on in the text, and the page shows what it has written.
        rule.runOnIdle { assertTrue(input.requestInputMode(InputMode.Keyboard)) }
        rule.onNode(isRoot()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.E) } }
        rule.waitForIdle()
        field.assertIsFocused().performTextInput("NEW ")
        rule.onNode(isRoot()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.E) } }
        settle()
        field.assertDoesNotExist()
        rule.onNodeWithText("NEW ", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Save").assertIsEnabled()
    }

    @Test fun linksOfAPageLeadToHeadingsAndBack() {
        openLongNote()
        follow("#Far")
        rule.onNodeWithText("The end.").assertIsDisplayed()
        assertNull(editor.session.landing)
        pageOfNote().performScrollToNode(hasText("Long"))
        rule.waitForIdle()
        follow("Short")
        assertEquals("Short.md", editor.notes.document?.id?.path)
        // The page below is seen during the gesture.
        swipe()
        rule.onNodeWithText("Line 1 of the forest").assertExists()
        rule.runOnIdle { back.dispatchOnBackCancelled() }
        settle()
        follow("Long")
        rule.onNodeWithText("The end.").assertIsDisplayed()
        swipe()
        rule.onNode(hasText("Back to", substring = true) and hasAnyAncestor(hasContentDescription("Note text"))).assertExists()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertEquals("Short.md", editor.notes.document?.id?.path)
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertEquals("Long.md", editor.notes.document?.id?.path)
        rule.onNodeWithText("Line 1 of the forest").assertIsDisplayed()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertNull(editor.notes.document)
    }

    @Test fun openSearchDoesNotMoveThePageWhenItReplacesTheEditor() {
        openLongNote()
        button("Edit note").performClick()
        rule.waitForIdle()
        button("Find in note").performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription("Find in note") and hasSetTextAction()).performTextInput("line")
        rule.waitForIdle()
        // The search stands at its first match, and the user reads on.
        repeat(3) { rule.onNode(hasContentDescription("Note text")).performTouchInput { swipeUp() } }
        rule.waitForIdle()
        val top = editor.notes.anchor
        assertTrue(top > 0)
        button("Read note").performClick()
        settle()
        rule.onNodeWithText("1 / 200").assertIsDisplayed()
        rule.onNodeWithText("Line 1 of the forest").assertDoesNotExist()
        assertEquals(top.toFloat(), editor.notes.anchor.toFloat(), 60f)
    }

    @Test fun lettersTypedRightBeforeThePageReachTheDraft() {
        openLongNote()
        button("Edit note").performClick()
        rule.waitForIdle()
        // One frame takes both the letters and the page.
        rule.runOnIdle {
            editor.notes.textState.edit { append("Last letters") }
            editor.notes.read(true)
        }
        settle()
        assertTrue(editor.notes.page!!.text.endsWith("Last letters"))
        rule.onNodeWithText("Save").assertIsEnabled()
        val note = (editor.session.storage as WorkingBrowser).vault.read("Long.md").document!!
        assertTrue(note.hasDraft && note.initial.endsWith("Last letters"))
    }

    @Test fun placeAfterAHeadingIsKnownToTheEditor() {
        openLongNote()
        follow("Short")
        follow("Long")
        rule.onNodeWithText("The end.").assertIsDisplayed()
        assertTrue(editor.notes.anchor > editor.notes.draft.text.indexOf("Line 150"))
        pageOfNote().performScrollToNode(hasText("Line 60 of the forest"))
        rule.waitForIdle()
        button("Edit note").performClick()
        rule.waitForIdle()
        val text = editor.notes.draft.text
        assertTrue(editor.notes.anchor in text.indexOf("Line 30 ")..text.indexOf("Line 61 "))
    }

    @Test fun pageTurnsByKeysAndFindsItsWords() {
        openLongNote()
        rule.runOnIdle { assertTrue(input.requestInputMode(InputMode.Keyboard)) }
        rule.onNode(isRoot()).performKeyInput { pressKey(Key.MoveEnd) }
        rule.waitForIdle()
        rule.onNodeWithText("The end.").assertIsDisplayed()
        rule.onNode(isRoot()).performKeyInput { pressKey(Key.MoveHome) }
        rule.waitForIdle()
        rule.onNodeWithText("Line 1 of the forest").assertIsDisplayed()
        rule.onNode(isRoot()).performKeyInput { pressKey(Key.PageDown) }
        rule.waitForIdle()
        assertTrue(editor.notes.anchor > 0)
        button("Find in note").performClick()
        rule.waitForIdle()
        val query = rule.onNode(hasContentDescription("Find in note") and hasSetTextAction())
        query.performTextInput("line 15")
        rule.waitForIdle()
        rule.onNodeWithText("1 / 11").assertIsDisplayed()
        rule.onNodeWithText("Line 15 of the forest").assertIsDisplayed()
        button("Next match").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Line 150 of the forest").assertIsDisplayed()
        val caret = editor.notes.draft.selection
        button("Close find").performClick()
        rule.waitForIdle()
        query.assertDoesNotExist()
        assertEquals(caret, editor.notes.draft.selection)
        rule.onNodeWithText("Line 150 of the forest").assertIsDisplayed()
    }

    @Test fun switchingToReadingWithEmptyCodeBlockAndOpenFindDoesNotCrash() {
        openExample()
        rule.runOnIdle {
            (editor.session.storage as WorkingBrowser).vault.create("Fence.md", "```\n```\n")
            editor.session.send(WindowIntent.Reload)
        }
        settle()
        rule.runOnIdle { editor.navigator.open("Fence.md") }
        settle()
        button("Edit note").performClick()
        rule.waitForIdle()
        button("Find in note").performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription("Find in note") and hasSetTextAction()).performTextInput("`")
        rule.waitForIdle()
        button("Read note").performClick()
        settle()
        rule.onNodeWithText("0 / 0").assertIsDisplayed()
    }

    @Test fun ctrlBAndCtrlIToggleBoldAndItalic() {
        openExample()
        rule.runOnIdle {
            (editor.session.storage as WorkingBrowser).vault.create("Keys.md", "Plant cedar")
            editor.session.send(WindowIntent.Reload)
        }
        settle()
        rule.runOnIdle { editor.navigator.open("Keys.md") }
        settle()
        button("Edit note").performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertTrue(input.requestInputMode(InputMode.Keyboard))
            editor.notes.textState.edit { selection = TextRange(6, 11) }
        }
        val field = rule.onNode(hasSetTextAction())
        field.requestFocus()
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.B) } }
        rule.waitForIdle()
        assertEquals("Plant **cedar**", editor.notes.draft.text)
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.I) } }
        rule.waitForIdle()
        assertEquals("Plant ***cedar***", editor.notes.draft.text)
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.B) } }
        rule.waitForIdle()
        assertEquals("Plant *cedar*", editor.notes.draft.text)
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.F) } }
        rule.waitForIdle()
        rule.onNode(isRoot()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.B) } }
        rule.waitForIdle()
        assertEquals("Plant *cedar*", editor.notes.draft.text)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun tappingALiveLinkKeepsTheDraftAndCaret() {
        val sent = mutableListOf<String?>()
        editor.navigator.launchBrowser = { _, intent -> sent += intent.dataString }
        val url = "https://github.com/example/docs?q=1#test"
        val text = "Private words\n\n[Guide]($url) and [bad](intent://x)"
        edit(text)
        rule.runOnIdle {
            editor.notes.textState.edit {
                replace(0, 1, "p")
                selection = TextRange(3)
            }
        }
        rule.waitForIdle()
        assertTrue(sent.isEmpty())
        touch(text.indexOf("Guide") + 2)
        assertEquals(url, sent.single())
        assertEquals(TextRange(3), editor.notes.textState.selection)
        assertEquals(text.replaceFirst("P", "p"), editor.notes.textState.text.toString())
        touch(text.indexOf("bad") + 1)
        assertEquals(1, sent.size)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun liveLinksStayActiveWhileTheWriterIsBusy() {
        val sent = mutableListOf<Intent>()
        editor.navigator.launchBrowser = { _, intent -> sent += intent }
        val text = "Private words\n\n[Guide](https://пример.рф/путь?q=a|b)\n\n- [ ] task"
        edit(text)
        rule.runOnIdle { editor.session.send(WindowIntent.Reload) }
        rule.waitForIdle()
        assertTrue(editor.busy)
        val field = rule.onNode(hasContentDescription("Note text") and !hasSetTextAction())
        val layouts = mutableListOf<TextLayoutResult>()
        field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val layout = layouts.single()
        field.performTouchInput { click(layout.getBoundingBox(text.indexOf("Guide") + 2).center) }
        assertEquals("https://пример.рф/путь?q=a%7Cb", sent.single().dataString)
        field.performTouchInput { click(layout.getBoundingBox(text.indexOf("[ ]") + 1).center) }
        assertEquals(text, editor.notes.textState.text.toString())
        settle()
    }

    @Test fun invalidTargetsNeverReachTheBrowser() {
        val link = MarkdownLink(null, null, "file:///tmp/x")
        val result = openBrowser(RuntimeEnvironment.getApplication(), link) { _, _ -> error("unexpected intent") }
        assertEquals(BrowserResult.INVALID, result)
        assertEquals(LinkState.EXTERNAL, result.error)
    }

    @Test fun browserReceivesOnlyTheTappedDestination() {
        val sent = mutableListOf<android.content.Intent>()
        editor.navigator.launchBrowser = { _, intent -> sent += intent }
        openPlan()
        val place = editor.session.place
        assertTrue(sent.isEmpty())
        follow("сайт")
        val intent = sent.single()
        assertTrue(intent.hasCategory(android.content.Intent.CATEGORY_BROWSABLE))
        assertEquals("https://", intent.selector?.dataString)
        assertEquals(android.content.Intent.ACTION_VIEW, intent.action)
        assertEquals("https://example.invalid/кедр", android.net.Uri.decode(intent.dataString))
        assertTrue(intent.extras == null && intent.clipData == null && intent.flags == 0)
        assertEquals(place, editor.session.place)
        editor.navigator.launchBrowser = { _, _ -> throw android.content.ActivityNotFoundException() }
        follow("сайт")
        assertEquals(place, editor.session.place)
        assertTrue(editor.message.contains("browser"))
    }

    @Test fun unclearLinksAreMarkedAndExplained() {
        scale = 2f
        openPlan()
        for (sign in listOf("Удалённая (not found)", "README (several files)", "схема.png (attachment)", "сайт (web link)")) {
            rule.onNodeWithText(sign, substring = true).assertExists()
        }
        val place = editor.session.place
        follow("README")
        assertEquals(place, editor.session.place)
        rule.onNodeWithText("Several files fit the link \"README\"", substring = true).assertIsDisplayed()
    }

    @Test fun doneGroupAndStatusFollowReopenAndUndo() {
        openProject()
        val heading = rule.onNodeWithText("Done · 1")
        assertEquals("Collapsed", heading.state())
        rule.onNodeWithText("Buy seeds").assertDoesNotExist()
        heading.performClick()
        assertEquals("Expanded", heading.state())
        heading.performClick()
        tap("Status")
        tap("Done")
        rule.onNodeWithText("Open · 2").assertDoesNotExist()
        button("Reopen task: Buy seeds").performClick()
        settle()
        heading.assertDoesNotExist()
        rule.onNodeWithText("Tasks · 0 of 3").assertIsDisplayed()
        tap("Undo")
        rule.onNodeWithText("Tasks · 1 of 3").assertIsDisplayed()
        button("Reopen task: Buy seeds").assertIsDisplayed()
    }

    @Test fun filteredPriorityCanDisappearAndReturn() {
        openProject()
        tap("Priority")
        tap("High")
        button("Change priority: Plant cedar").performClick()
        tap("No priority")
        rule.onNodeWithText("No tasks match these filters.").assertIsDisplayed()
        tap("Undo")
        button("Close task: Plant cedar").performClick()
        settle()
        rule.onNodeWithText("Done · 1").assertIsDisplayed()
        rule.onNodeWithText("Plant cedar").assertDoesNotExist()
        tap("Undo")
        rule.onNodeWithText("Plant cedar").assertIsDisplayed()
    }

    @Test fun filtersCanBeResetAfterDeletingTheLastProjectTask() {
        openExample()
        tap("Projects")
        tap("Garden")
        tap("Priority")
        tap("Medium")
        rule.runOnIdle {
            val vault = (editor.session.storage as WorkingBrowser).vault
            val last = editor.session.board!!.openTasks.single().note
            assertEquals(Status.OK, vault.delete(last.version).status)
            editor.session.send(WindowIntent.Reload)
        }
        settle()
        rule.onNodeWithText("Tasks · 0 of 0").assertIsDisplayed()
        rule.onNodeWithText("No tasks match these filters.").assertIsDisplayed()
        tap("Reset")
        rule.onNodeWithText("No tasks here yet.").assertIsDisplayed()
        rule.onNodeWithText("Reset").assertDoesNotExist()
        rule.onNodeWithText("Priority").assertDoesNotExist()
    }

    @Test fun filtersWrapAndResetAtDoubleFontScale() {
        openProject()
        scale = 2f
        rule.waitForIdle()
        tap("Status")
        tap("Blocked")
        tap("Priority")
        tap("No priority")
        rule.onNodeWithText("Tasks · 0 of 3").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Reset").performScrollTo().performClick()
        // Without a filter only the tab counts the tasks.
        rule.onNodeWithText("Tasks ·", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Backlog · 2").assertIsDisplayed()
        rule.onNodeWithText("Reset").assertDoesNotExist()
    }

    @Test fun projectTitleStaysAboveScrolledBacklogAtDoubleFontScale() {
        fill(60)
        scale = 2f
        rule.waitForIdle()
        val list = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Row", substring = true)))
        list.performScrollToNode(hasText("Row 0030"))
        val title = rule.onNodeWithText("Forest").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(title.bottom <= list.getUnclippedBoundsInRoot().top)
        list.performScrollToIndex(0)
        val own = rule.onNodeWithText("Forest").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(own.top >= list.getUnclippedBoundsInRoot().top)
    }

    @Test fun projectTitleStaysAboveScrolledNotes() {
        fill(60, type = "note")
        tap("Notes · 60")
        val list = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Row", substring = true)))

        // The description of the project has the same name, but it is a row.
        fun titleTop() = rule.onNode(hasText("Forest") and isHeading()).assertIsDisplayed().getUnclippedBoundsInRoot().top
        assertTrue(titleTop() >= list.getUnclippedBoundsInRoot().top)
        list.performScrollToNode(hasText("Row 0030"))
        assertTrue(titleTop() < list.getUnclippedBoundsInRoot().top)
        // The other list stands at its own start, and this one is found where it was left.
        tap("Backlog · 2")
        rule.onNodeWithText("1 of 3 done").assertIsDisplayed()
        assertTrue(titleTop() >= rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Plant cedar"))).getUnclippedBoundsInRoot().top)
        tap("Notes · 60")
        assertTrue(titleTop() < list.getUnclippedBoundsInRoot().top)
    }

    @Test fun titleStaysAboveScrolledNotesWithoutProject() {
        fill(60, type = "note", project = null)
        rule.runOnIdle { editor.navigator.back() }
        settle()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("No project"))
        tap("No project")
        val list = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Row", substring = true)))
        fun titleTop() = rule.onNode(hasText("No project") and isHeading()).assertIsDisplayed().getUnclippedBoundsInRoot().top
        assertTrue(titleTop() >= list.getUnclippedBoundsInRoot().top)
        list.performScrollToNode(hasText("Row 0030"))
        assertTrue(titleTop() < list.getUnclippedBoundsInRoot().top)
        list.performScrollToIndex(0)
        assertTrue(titleTop() >= list.getUnclippedBoundsInRoot().top)
    }

    private fun resize(width: Int, height: Int) {
        rule.runOnIdle { window = DpSize(width.dp, height.dp) }
        settle()
    }

    @Test
    @Config(qualifiers = "w1280dp-h1000dp")
    fun filteredBacklogAndCardSurviveFoldingAndRotation() {
        resize(1280, 900)
        fill(60)
        tap("Priority")
        tap("Medium")
        val list = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Row", substring = true)))
        list.performScrollToNode(hasText("Row 0030"))
        val row = rule.onNode(hasText("Row 0030") and hasClickAction())
        rule.runOnIdle { assertTrue(input.requestInputMode(InputMode.Keyboard)) }
        row.requestFocus().performKeyInput { pressKey(Key.Enter) }
        settle()
        val title = rule.onNode(hasText("Row 0030") and isHeading())
        row.assertIsSelected()
        assertTrue(row.getUnclippedBoundsInRoot().right <= title.getUnclippedBoundsInRoot().left)
        val top = row.getUnclippedBoundsInRoot().top
        resize(410, 900)
        restoration.emulateSavedInstanceStateRestore()
        row.assertDoesNotExist()
        title.assertIsDisplayed()
        resize(900, 410)
        row.assertDoesNotExist()
        resize(1280, 900)
        row.assertIsSelected()
        assertEquals(top.value, row.getUnclippedBoundsInRoot().top.value, 2f)
        rule.runOnIdle { back.onBackPressed() }
        settle()
        title.assertDoesNotExist()
        list.performScrollToIndex(0)
        rule.onNodeWithText("Tasks · 61 of 63").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h1000dp")
    fun reviewKeepsDraftAcrossPaneChangesAndConfirmsBackAtDoubleScale() {
        resize(1000, 800)
        openExample()
        val text = "Ask neighbors about saplings"
        tap(text)
        val id = editor.inbox.entry!!
        val row = rule.onNode(hasText(text) and hasClickAction() and hasSetTextAction().not())
        row.assertIsSelected()
        val title = rule.onNodeWithText("Title")
        title.performTextClearance()
        title.performTextInput("Spring planting")
        resize(700, 1000)
        restoration.emulateSavedInstanceStateRestore()
        row.assertDoesNotExist()
        title.assertTextContains("Spring planting")
        rule.runOnIdle { scale = 2f }
        resize(840, 800)
        assertEquals(id, editor.inbox.entry)
        row.assertIsSelected().assertIsDisplayed()
        title.performScrollTo().assertTextContains("Spring planting")
        rule.runOnIdle { back.onBackPressed() }
        tap("Stay")
        title.assertTextContains("Spring planting")
        rule.runOnIdle { back.onBackPressed() }
        tap("Close")
        assertNull(editor.inbox.entry)
    }

    @Test
    @Config(qualifiers = "w1024dp-h900dp")
    fun emptyFilterKeepsCardAndAnotherSelectionReplacesIt() {
        openProject()
        tap("Plant cedar")
        val other = openTasks().filterNotNull().first { it != "Plant cedar" }
        tap(other)
        rule.onNode(hasText(other) and isHeading()).assertIsDisplayed()
        tap("Status")
        tap("Blocked")
        tap("Priority")
        tap("No priority")
        rule.onNodeWithText("No tasks match these filters.").performScrollTo().assertIsDisplayed()
        rule.onNode(hasText(other) and isHeading()).assertIsDisplayed()
        tap("Reset")
        rule.onNode(hasText(other) and hasClickAction()).assertIsSelected()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertNull(editor.session.task)
    }

    @Test fun filteredListKeepsPositionWhenReturningFromTask() {
        fill(60)
        tap("Priority")
        tap("Medium")
        val list = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Row", substring = true)))
        list.performScrollToNode(hasText("Row 0030"))
        val row = rule.onNode(hasText("Row 0030") and hasClickAction())
        val top = row.getUnclippedBoundsInRoot().top
        row.performClick()
        settle()
        rule.onNodeWithText("Close task").assertExists()
        rule.runOnIdle { editor.navigator.back() }
        settle()
        assertEquals(top.value, row.getUnclippedBoundsInRoot().top.value, 2f)
        list.performScrollToNode(hasText("Reset"))
        rule.onNodeWithText("Tasks · 61 of 63").assertExists()
    }

    private fun systemBack() {
        rule.runOnIdle { back.onBackPressed() }
        settle()
    }

    private fun captureFromInbox() {
        tap("Inbox")
        button("Write").performClick()
        rule.waitForIdle()
    }

    @Test fun captureFromInboxAfterLeavingScrolledBacklog() {
        fill(60)
        val list = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Row", substring = true)))
        list.performScrollToNode(hasText("Row 0030"))
        val row = rule.onNode(hasText("Row 0030") and hasClickAction())
        row.assertIsDisplayed()
        val before = row.getUnclippedBoundsInRoot().top
        rule.onNodeWithContentDescription("New thought").assertDoesNotExist()
        val count = editor.session.board!!.inbox.size
        // Capture belongs to Inbox now. Leave the project through the visible navigation.
        systemBack()
        captureFromInbox()
        val thought = rule.onNodeWithContentDescription("Thought")
        thought.checkKeyboard(sentences = true, multiline = true)
        thought.performTextInput("Check seedlings")
        tap("Add to Inbox")
        assertNull(editor.inbox.thought)
        assertEquals(count + 1, editor.session.board!!.inbox.size)
        rule.onNodeWithText("Check seedlings").assertIsDisplayed()
        tap("Projects")
        tap("Forest")
        row.assertIsDisplayed()
        assertEquals(before.value, row.getUnclippedBoundsInRoot().top.value, 2f)
    }

    @Test fun captureBackRevealsInboxAndProjectRemembersNotesTab() {
        openProject()
        tap("Notes · 0")
        rule.onNodeWithContentDescription("New thought").assertDoesNotExist()
        systemBack()
        captureFromInbox()
        swipe()
        rule.onNodeWithText("Ask neighbors about saplings").assertExists()
        systemBack()
        assertNull(editor.inbox.thought)
        rule.onNodeWithText("Ask neighbors about saplings").assertIsDisplayed()
        tap("Projects")
        tap("Forest")
        rule.onNodeWithText("Forest.md").assertIsDisplayed()
    }

    @Test fun cancelledInboxCaptureBackKeepsTheThoughtAndLeavesTaskUnchanged() {
        openProject()
        tap("Plant cedar")
        val version = editor.session.task!!.version
        rule.onNodeWithContentDescription("New thought").assertDoesNotExist()
        systemBack()
        systemBack()
        captureFromInbox()
        swipe()
        rule.onNodeWithText("Ask neighbors about saplings").assertExists()
        rule.runOnIdle { back.dispatchOnBackCancelled() }
        settle()
        rule.onNodeWithContentDescription("Thought").performTextInput("Check soil")
        rule.runOnIdle { back.onBackPressed() }
        rule.waitForIdle()
        tap("Stay")
        assertEquals("Check soil", editor.inbox.input.text.toString())
        tap("Add to Inbox")
        rule.onNodeWithText("Check soil").assertIsDisplayed()
        tap("Projects")
        tap("Forest")
        tap("Plant cedar")
        assertEquals(version, editor.session.task!!.version)
        rule.onNodeWithText("Close task").assertIsDisplayed()
        systemBack()
        rule.onNodeWithText("Plant cedar").assertIsDisplayed()
        rule.onNodeWithText("Close task").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1024dp-h900dp")
    fun newVaultFormStaysCenteredAndBoundedOnTablet() {
        openExample()
        openVaults()
        rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Open existing"))).performScrollToNode(hasText("Create local vault"))
        tap("Create local vault")
        val field = rule.onNode(hasSetTextAction()).getUnclippedBoundsInRoot()
        val root = rule.onNode(isRoot()).getUnclippedBoundsInRoot()
        val width = field.right - field.left
        assertTrue("The field must fit within the centered 580 dp form: $width", width in 540.dp..580.dp)
        assertEquals((root.left.value + root.right.value) / 2, (field.left.value + field.right.value) / 2, 2f)
    }

    @Test fun listStaysWhereItIsWhenItsFirstRowGoes() {
        fill(60)
        val list = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Row", substring = true)))
        list.performScrollToNode(hasText("Row 0030"))
        val visible = (0 until 60).map { "Row ${it.toString().padStart(4, '0')}" }
            .filter { rule.onAllNodes(hasText(it)).fetchSemanticsNodes().isNotEmpty() }
        fun top(title: String) = rule.onNode(hasText(title) and hasClickAction()).getUnclippedBoundsInRoot().top
        // The list holds on to the first of them. It is half under the tabs, so a click cannot be aimed at its middle.
        for (title in visible.take(3)) {
            val next = visible[visible.indexOf(title) + 1]
            val place = top(title)
            button("Close task: $title").performSemanticsAction(SemanticsActions.OnClick)
            settle()
            assertTrue(title !in openTasks())
            assertEquals("$next after $title", place.value, top(next).value, 2f)
            rule.mainClock.advanceTimeBy(1_000)
        }
        // The last one comes back into sight, below the tabs.
        val last = visible[2]
        tap("Undo")
        assertTrue(last in openTasks())
        val tabs = rule.onNodeWithText("Notes", substring = true).getUnclippedBoundsInRoot()
        assertTrue(top(last) >= tabs.bottom)
        rule.onNode(hasText(last) and hasClickAction()).assertIsDisplayed()
    }

    @Test fun secondHalfOfADoubleTapSparesTheNextRow() {
        fill(5)
        val before = openTasks()
        val (first, second) = before
        rule.mainClock.autoAdvance = false
        button("Close task: $first").performClick()
        rule.runOnUiThread { threads.settle() }
        rule.mainClock.advanceTimeBy(50)
        button("Close task: $second").performClick()
        rule.runOnUiThread { threads.settle() }
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals(before - first, openTasks())
        button("Close task: $second").performClick()
        rule.mainClock.autoAdvance = true
        settle()
        assertEquals(before - first - second, openTasks())
    }

    @Test fun rowsClosedOneAfterAnotherDoNotWaitForTheDisk() {
        fill(5)
        val before = openTasks()
        val rows = listOf(before[0], before[2], before[3])
        for (title in rows) {
            button("Close task: $title").performClick()
            rule.waitForIdle()
        }
        for (title in rows) assertEquals("Done, Saving…", button("Reopen task: $title").state())
        settle()
        assertEquals(before - rows.toSet(), openTasks())
    }

    @Test fun keyboardFocusGoesToTheNextRow() {
        fill(5)
        val (first, second) = openTasks()
        rule.runOnIdle { assertTrue(input.requestInputMode(InputMode.Keyboard)) }
        button("Close task: $first").requestFocus()
        button("Close task: $first").performKeyInput { pressKey(Key.Enter) }
        settle()
        assertTrue(first !in openTasks())
        button("Close task: $second").assertIsFocused()
    }

    @Test fun unsavedTextIsMarkedAndGivenUpFromTheCard() {
        openProject()
        tap("Plant cedar")
        rule.runOnIdle { editor.navigator.openFile() }
        settle()
        val field = rule.onNode(hasSetTextAction())
        field.performTextClearance()
        field.performTextInput("half a thought")
        settle()
        rule.runOnIdle { editor.navigator.back() }
        settle()
        rule.onNodeWithText("half a thought").assertExists()
        rule.onNodeWithText("Continue editing").assertDoesNotExist()
        rule.onNodeWithText("Close task").assertIsEnabled()

        // Only an end of the process or a refused write leaves a draft behind the card.
        rule.runOnIdle {
            val path = editor.session.task!!.path
            assertTrue((editor.session.storage as WorkingBrowser).vault.read(path).document!!.checkpoint("half a thought more"))
            editor.session.send(WindowIntent.Reload)
        }
        settle()
        rule.onNodeWithText("Close task").assertIsNotEnabled()
        rule.onNodeWithText("Continue editing").assertIsEnabled()
        rule.runOnIdle { editor.navigator.back() }
        settle()
        val row = rule.onNode(hasText("Plant cedar") and hasClickAction())
        assertTrue("Has unsaved changes" in row.fetchSemanticsNode().config[SemanticsProperties.ContentDescription])
        rule.runOnIdle { editor.navigator.back() }
        settle()
        rule.onNodeWithText("Unsaved changes in “Plant cedar”").assertIsDisplayed()

        tap("Forest")
        tap("Plant cedar")
        tap("Discard changes…")
        tap("Keep")
        rule.onNodeWithText("Close task").assertIsNotEnabled()
        tap("Discard changes…")
        tap("Discard changes")
        rule.onNodeWithText("Discard changes…").assertDoesNotExist()
        rule.onNodeWithText("Close task").assertIsEnabled()
    }

    @Test fun largeLettersPutThePriorityUnderTheTitle() {
        openProject()
        fun place(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(place("P1").left > place("Plant cedar").right)
        scale = 2f
        rule.waitForIdle()
        assertTrue(place("P1").top >= place("Plant cedar").bottom)
    }

    @Test fun problemOpensItsFile() {
        openExample()
        (editor.session.storage as WorkingBrowser).vault.create("Спор.md", "---\ntype: task\nproject: Forest\nstatus: куда-то\n---\nТекст")
        rule.runOnIdle { editor.navigator.turn(Area.INBOX) }
        settle()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Status not recognized", substring = true))
        rule.onNode(hasText("Status not recognized", substring = true) and hasClickAction()).performClick()
        settle()
        assertEquals("Спор.md", editor.notes.document?.id?.path)
        onPage("Текст").assertIsDisplayed()
        button("Edit note").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).assertTextContains("Текст").checkKeyboard(sentences = true, multiline = true)
    }

    @Test fun taskCardShowsPendingImmediatelyAndAcceptsRapidPriorityChange() {
        openProject()
        rule.onNode(hasText("Plant cedar") and hasClickAction()).performClick()
        settle()
        // Tap Close without settling the worker yet: pending UI must appear immediately.
        rule.onNode(hasText("Close task") and hasClickAction()).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Reopen").assertIsDisplayed()
        assertTrue(
            rule.onNode(hasText("Reopen") and hasClickAction())
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription) == "Saving…",
        )
        // Priority chip stays enabled during pending close so rapid follow-up edits aren't lost.
        rule.onNode(hasText("P1") and hasClickAction()).assertIsEnabled().performClick()
        rule.onNode(hasText("Low") and hasClickAction()).performClick()
        rule.waitForIdle()
        rule.onNode(hasText("P3") and hasClickAction()).assertIsDisplayed()
        // Settle the worker and verify both changes committed and pending cleared.
        settle()
        rule.onNodeWithText("Reopen").assertIsDisplayed()
        rule.onNode(hasText("P3") and hasClickAction()).assertIsDisplayed()
        assertTrue(editor.projects.pending.isEmpty())
        assertNull(
            rule.onNode(hasText("Reopen") and hasClickAction())
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    /** Both cards of the task are on the screen while one replaces the other. */
    @Test fun taskMovedToAnotherProjectStaysOpenThere() {
        openProject()
        rule.onNode(hasText("Plant cedar") and hasClickAction()).performClick()
        settle()
        val before = editor.session.task!!
        rule.onNode(hasText("Forest") and hasClickAction()).performClick()
        rule.onNode(hasText("Garden") and hasClickAction()).performClick()
        settle()
        val after = editor.session.board!!.note(before.version.noteId)!!
        assertEquals("Garden", after.project)
        assertEquals(before.title to before.priority, after.title to after.priority)
        assertEquals(before.status, after.status)
        rule.onNodeWithText("Close task").assertIsDisplayed()
        rule.onNode(hasText("Garden") and hasClickAction()).assertIsDisplayed()
    }

    @Test fun taskCardBackStackNavigatesCardToBacklogToProjects() {
        openProject()
        rule.onNode(hasText("Plant cedar") and hasClickAction()).performClick()
        settle()
        rule.onNodeWithText("Close task").assertIsDisplayed()
        // Edit the text in the card, then pop back through reading -> Backlog -> Projects.
        button("Edit description").performClick()
        settle()
        assertTrue(editor.notes.document != null)
        rule.runOnIdle { editor.navigator.back() }
        settle()
        assertNull(editor.notes.document)
        rule.onNodeWithText("Close task").assertIsDisplayed()
        rule.runOnIdle { editor.navigator.back() }
        settle()
        rule.onNodeWithText("Plant cedar").assertIsDisplayed()
        rule.onNodeWithText("Close task").assertDoesNotExist()
        rule.runOnIdle { editor.navigator.back() }
        settle()
        rule.onNodeWithText("Forest").assertIsDisplayed()
    }

    @Test fun predictiveBackFromTaskCardPreviewsItsFileAndCanBeCancelled() {
        openExample()
        val path = "Forest/Plan.md"
        tap("Vault")
        rule.runOnIdle { editor.navigator.open(path) }
        settle()
        val original = editor.notes.draft.text
        rule.runOnIdle { editor.navigator.openCard() }
        settle()
        // The page of the file, as it was left. Its heading is the title of the note.
        val page = rule.onNode(hasContentDescription("Note text") and hasScrollAction())
        page.assertDoesNotExist()
        swipe()
        page.assertIsDisplayed()
        assertNull(editor.notes.document)
        rule.runOnIdle { back.dispatchOnBackCancelled() }
        settle()
        rule.onNodeWithText("Close task").assertIsDisplayed()
        assertNull(editor.notes.document)
        page.assertDoesNotExist()
        // An edited file is seen as plain text.
        rule.runOnIdle { back.onBackPressed() }
        settle()
        button("Edit note").performClick()
        rule.waitForIdle()
        rule.runOnIdle { editor.navigator.openCard() }
        settle()
        swipe()
        rule.onNodeWithText(original).assertIsDisplayed()
        rule.runOnIdle { back.dispatchOnBackCancelled() }
        settle()
        swipe()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertEquals(path, editor.notes.document?.id?.path)
        assertEquals(original, editor.notes.draft.text)
        assertEquals(Area.FILES, editor.session.area)
    }

    /** The list of projects lies under the page and must not be seen through it. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun predictiveBackFromProjectMovesAnOpaquePage() {
        openProject()
        fun tab() = rule.onNodeWithText("Backlog · 2", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x
        val still = rule.onNode(isRoot()).captureToImage().toPixelMap()
        val before = tab()
        swipe()
        rule.onNodeWithText("Garden").assertExists()
        val moved = rule.onNode(isRoot()).captureToImage().toPixelMap()
        val shift = (tab() - before).roundToInt()
        assertTrue("the page follows the finger", shift in 1 until moved.width)
        // The last column is left out: the edge of the window cuts round shapes there, and they are smoothed in another way.
        for (y in 0 until moved.height) {
            for (x in shift + 1 until moved.width - 1) {
                assertTrue(
                    "something shows through at ($x, $y)",
                    alike(still[x - shift, y], moved[x, y]),
                )
            }
        }
        rule.runOnIdle { back.dispatchOnBackCancelled() }
        settle()
        rule.onNodeWithText("Plant cedar").assertIsDisplayed()
        assertEquals("Forest", editor.session.place?.project)
    }

    @Test fun projectKeepsItsRowsWhileItGoesAway() {
        openProject()
        swipe()
        whileLeaving({ back.onBackPressed() }) {
            rule.onNodeWithText("Retry").assertDoesNotExist()
            rule.onNodeWithText("Plant cedar").assertExists()
        }
        assertEquals(Area.PROJECTS, editor.session.area)
        assertNull(editor.session.place?.project)
        rule.onNodeWithText("Plant cedar").assertDoesNotExist()
        rule.onNodeWithText("Garden").assertIsDisplayed()
    }

    /** Runs the first frames in which one page replaces another and looks at both. */
    private fun whileLeaving(leave: () -> Unit, look: () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { leave() }
        repeat(4) {
            rule.runOnUiThread { threads.settle() }
            rule.mainClock.advanceTimeByFrame()
            look()
        }
        rule.mainClock.autoAdvance = true
        settle()
    }

    @Test fun compactConflictOpensActionsWithOneTapWhileTyping() {
        openExample()
        val store = editor.session.storage as WorkingBrowser
        store.vault.create("Conflict.md", "Original")
        resize(411, 230)
        rule.runOnIdle { editor.navigator.open("Conflict.md") }
        settle()
        val id = editor.notes.document!!.version!!.noteId
        val file = folder.root.walkTopDown().single { it.name == "$id.md" }
        button("Edit note").performClick()
        rule.waitForIdle()
        val field = rule.onNode(hasSetTextAction())
        field.performTextInput("Mine")
        settle()
        file.writeText("External")
        rule.runOnIdle { editor.notes.save() }
        settle()
        field.performClick().assertIsFocused()
        rule.runOnIdle {
            view.dispatchApplyWindowInsets(WindowInsets.Builder().setVisible(WindowInsets.Type.ime(), true).build())
        }
        tap("What to do")
        rule.onNodeWithText("Save my text separately").assertExists()
        assertTrue(editor.notes.draft.text.contains("Mine"))
        assertEquals("External", file.readText())
    }

    @Test fun noteKeepsItsTitleAndTextWhileItGoesAway() {
        openExample()
        (editor.session.storage as WorkingBrowser).vault.create("Fast.md", "Alpha")
        rule.runOnIdle { editor.navigator.open("Fast.md") }
        settle()
        onPage("Alpha").assertIsDisplayed()
        whileLeaving({ editor.navigator.back() }) { onPage("Alpha").assertExists() }
        onPage("Alpha").assertDoesNotExist()
        rule.runOnIdle { editor.navigator.open("Fast.md") }
        settle()
        button("Edit note").performClick()
        rule.waitForIdle()
        val field = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
        rule.onNode(field).assertTextContains("Alpha")
        whileLeaving({ editor.navigator.back() }) { rule.onNode(field).assertTextContains("Alpha") }
        rule.onNode(field).assertDoesNotExist()
    }

    /** Opens a page, leaves it and looks for the same words in every frame of the way out. */
    private fun staysWhole(words: String, open: () -> Unit, leave: () -> Unit) {
        rule.runOnIdle(open)
        settle()
        rule.onNodeWithText(words).assertExists()
        whileLeaving(leave) {
            rule.onNodeWithText("Retry").assertDoesNotExist()
            rule.onNodeWithText(words).assertExists()
        }
        rule.onNodeWithText(words).assertDoesNotExist()
    }

    @Test fun formStaysWholeWhileItGoesAway() {
        openProject()
        staysWhole("Create task", { editor.forms.propose(FormKind.Task) }, { editor.forms.close() })
    }

    @Test fun projectAndCardStayWholeWhileTheyGoAway() {
        openProject()
        val cedar = editor.session.board!!.openTasks.first { it.note.title == "Plant cedar" }.note
        staysWhole("Close task", { editor.navigator.openTask("Forest", cedar.version.noteId) }, { editor.navigator.back() })
        staysWhole("Water maple", {}, { editor.navigator.back() })
    }

    @Test fun thoughtAndReviewStayWholeWhileTheyGoAway() {
        openExample()
        staysWhole(
            "Купить лейку",
            {
                editor.inbox.startThought()
                editor.inbox.type("Купить лейку")
            },
            { editor.inbox.drop() },
        )
        val row = editor.session.board!!.inbox.first()
        staysWhole("Triage", { editor.navigator.openEntry(row.expected.noteId) }, { editor.inbox.leave(row.expected.noteId) })
    }

    /** The thought alone is enough. The button is safe from the second half of a double tap for a moment. */
    private fun file() {
        rule.mainClock.advanceTimeBy(1_000)
        tap("Create task")
    }

    private fun review(text: String) {
        rule.onNodeWithContentDescription("Write").performClick()
        rule.onNodeWithContentDescription("Thought").performTextInput(text)
        tap("Add to Inbox")
        val id = editor.session.board!!.inbox.first { it.text == text }.expected.noteId
        rule.runOnIdle { editor.navigator.openEntry(id) }
        settle()
    }

    @Test fun entryIsFiledWithoutTypingAndTheNextOneOpens() {
        openExample()
        review("Купить лейку\nзелёную")
        val id = editor.inbox.entry!!
        rule.onNode(hasSetTextAction() and hasText("Купить лейку")).assertExists()
        rule.onNodeWithText("Create task").assertIsNotEnabled()
        tap("Select project")
        tap("Garden")
        rule.onNode(hasText("Garden") and hasClickAction()).assertIsDisplayed()
        pulses.clear()
        file()
        assertEquals(listOf(HapticFeedbackType.Confirm), pulses)
        assertEquals("Garden", editor.session.board!!.note(id)?.project)
        assertEquals("Купить лейку", editor.session.board!!.note(id)?.title)
        // The next entry has its own title and the same project, and the notice leads to the task.
        assertTrue(editor.inbox.entry.let { it != null && it != id })
        rule.onNode(hasText("Garden") and hasClickAction()).assertIsDisplayed()
        tap("Open")
        assertEquals(id, editor.session.task?.version?.noteId)
    }

    @Test fun filedEntryComesBackFromTheNotice() {
        openExample()
        review("Купить лейку")
        val id = editor.inbox.entry!!
        tap("Select project")
        tap("Garden")
        file()
        assertTrue(editor.inbox.entry != id)
        rule.onNodeWithText("Task in \"Garden\"").assertIsDisplayed()
        rule.onNode(hasText("Open") and hasClickAction()).assertIsDisplayed()
        tap("Undo")
        assertEquals(id, editor.inbox.entry)
        assertTrue(editor.session.board!!.inbox.any { it.expected.noteId == id })
        rule.onNode(hasSetTextAction() and hasText("Купить лейку")).assertExists()
        rule.onNode(hasText("Garden") and hasClickAction()).assertIsDisplayed()
        rule.onNodeWithText("Entry is back in Inbox").assertIsDisplayed()
        rule.onNodeWithText("Undo").assertDoesNotExist()
    }

    @Test fun refusedReturnOfAFiledEntryIsNotFelt() {
        openExample()
        review("Купить лейку")
        val id = editor.inbox.entry!!
        val path = editor.session.board!!.inbox.first { it.expected.noteId == id }.expected.address.path
        tap("Select project")
        tap("Garden")
        file()
        // The former name is taken, so the entry stays filed and the notice comes anew.
        (editor.session.storage as WorkingBrowser).vault.create(path, "Theirs")
        val filed = editor.session.moved
        pulses.clear()
        tap("Undo")
        assertTrue(editor.session.board!!.inbox.none { it.expected.noteId == id })
        assertTrue("a new notice", editor.session.moved.let { it != null && it !== filed })
        assertTrue(pulses.isEmpty())
    }

    @Test fun projectIsCreatedDuringTheReview() {
        openExample()
        review("Купить лейку")
        val id = editor.inbox.entry!!
        rule.onNode(hasSetTextAction() and hasText("Купить лейку")).performTextInput("Большую ")
        settle()
        val title = editor.inbox.sorting.review(id).title
        tap("Select project")
        tap("New project…")
        rule.onNodeWithText("Name").performTextInput("Kitchen")
        tap("Create project")
        assertEquals(id, editor.inbox.entry)
        assertEquals(title, editor.inbox.sorting.review(id).title)
        rule.onNode(hasText("Kitchen") and hasClickAction()).assertIsDisplayed()
        file()
        assertEquals("Kitchen", editor.session.board!!.note(id)?.project)
    }

    @Test fun doubleTapFilesOneEntry() {
        openExample()
        review("Купить лейку")
        val before = editor.session.board!!.inbox.size
        assertTrue(before > 1) // there is another one to be filed by mistake
        rule.runOnIdle { editor.inbox.edit(editor.inbox.entry!!) { it.copy(project = "Garden") } }
        rule.mainClock.advanceTimeBy(1_000)
        rule.mainClock.autoAdvance = false
        repeat(2) {
            rule.onAllNodes(hasText("Create task") and hasClickAction()).onLast().performClick()
            rule.runOnUiThread { threads.settle() }
            rule.mainClock.advanceTimeBy(50)
        }
        rule.mainClock.autoAdvance = true
        settle()
        assertEquals(before - 1, editor.session.board!!.inbox.size)
    }

    @Test fun filedEntryStaysWholeWhileItGoesAway() {
        openExample()
        val id = editor.session.board!!.inbox.first().expected.noteId
        rule.runOnIdle { editor.navigator.openEntry(id) }
        settle()
        rule.runOnIdle { editor.inbox.edit(id) { it.copy(project = "Garden", title = "Саженцы") } }
        settle()
        whileLeaving({ editor.inbox.file(id) }) {
            rule.onNodeWithText("Retry").assertDoesNotExist()
            rule.onNodeWithText("They promised to share cherry cuttings.", substring = true).assertExists()
        }
        assertTrue(editor.session.board!!.inbox.none { it.expected.noteId == id })
    }

    private fun openFiles() {
        tap("Vault")
        scrollTap("Files")
        assertEquals(Area.FILES, editor.session.area)
    }

    /** The description of a project may have the same name as its folder. */
    private fun openFolder(name: String) {
        rule.onNode(hasText(name) and hasContentDescription("Folder") and hasClickAction()).performClick()
        settle()
    }

    private fun goBack() {
        rule.runOnIdle { back.onBackPressed() }
        settle()
    }

    /** The gesture shows what lies below, and only its end leads there. */
    private fun cancelThenGoBack() {
        val here = editor.session.place
        swipe()
        rule.runOnIdle { back.dispatchOnBackCancelled() }
        settle()
        assertEquals(here, editor.session.place)
        swipe()
        goBack()
    }

    @Config(sdk = [34])
    @Test
    fun theVaultReturnsToTheTabThatItWasOpenedFrom() {
        openExample()
        tap("Projects")
        val projects = editor.session.place
        openFiles()
        goBack()
        rule.onNodeWithText("About this vault").performScrollTo().assertIsDisplayed()
        goBack()
        assertEquals(projects, editor.session.place)
        rule.onNodeWithText("Garden").assertIsDisplayed()
        goBack()
        assertEquals(Area.INBOX, editor.session.area)
        tap("Vault")
        goBack()
        assertEquals(Area.INBOX, editor.session.area)
    }

    @Test fun foldersReturnOneByOneToTheVaultAndThenToProjects() {
        openExample()
        tap("Projects")
        val projects = editor.session.place
        openFiles()
        openFolder("Forest")
        val folderPlace = editor.session.place
        tap("Plant cedar")
        assertEquals("Forest/Plan.md", editor.notes.document?.id?.path)
        cancelThenGoBack()
        assertEquals(folderPlace, editor.session.place)
        cancelThenGoBack()
        assertEquals("", editor.session.folder)
        rule.onNodeWithContentDescription("New file").assertIsDisplayed()
        cancelThenGoBack()
        assertEquals(projects, editor.session.place)
        rule.onNodeWithText("About this vault").performScrollTo().assertIsDisplayed()
        cancelThenGoBack()
        assertEquals(projects, editor.session.place)
        rule.onNodeWithText("Garden").assertIsDisplayed()
    }

    /** From the notes of a project to an empty folder in it, to its first note and all the way back. */
    @Test fun aFolderIsMadeAndFilledFromTheNotesOfAProject() {
        openProject()
        rule.onNodeWithText("Notes · ", substring = true).performClick()
        settle()
        tap("New folder")
        rule.onNodeWithText("Create folder").assertIsNotEnabled()
        rule.onNodeWithText("Name").performTextInput("Design")
        rule.onNodeWithText("Full path: Forest/Design").assertIsDisplayed()
        tap("Create folder")
        assertNull(editor.forms.form)
        rule.onNodeWithText("Folder created: Forest/Design").assertIsDisplayed()
        rule.onNode(hasText("Design") and hasText("no notes") and hasClickAction()).performScrollTo().performClick()
        settle()
        assertEquals("Forest/Design", editor.session.place?.inside)
        rule.onNodeWithText("No notes of this project in this folder yet.").assertIsDisplayed()
        tap("Note")
        rule.onNodeWithText("Title").performTextInput("Colors")
        tap("Create note")
        assertEquals("Forest/Design/Colors.md", editor.notes.document?.id?.path)
        cancelThenGoBack()
        rule.onNode(hasText("Colors") and hasClickAction()).assertIsDisplayed()
        cancelThenGoBack()
        assertEquals(Route.Notes("Forest"), editor.session.place?.route)
        rule.onNode(hasText("Design") and hasText("1 note") and hasClickAction()).assertIsDisplayed()
        goBack()
        assertEquals(Route.Projects, editor.session.place?.route)
    }

    /** The gesture is held, let go, and leads nowhere. */
    private fun assertRootUnderTheGesture() {
        val above = rule.onNode(hasText("Garden") and hasContentDescription("Folder"))
        val here = editor.session.place
        above.assertDoesNotExist()
        swipe()
        above.assertExists()
        rule.runOnIdle { back.dispatchOnBackCancelled() }
        settle()
        assertEquals(here, editor.session.place)
    }

    /** The folder above was never on the screen. */
    @Test fun theGestureShowsTheFolderAboveOneThatACardHasLedTo() {
        openProject()
        tap("Plant cedar")
        button("Actions").performClick()
        rule.waitForIdle()
        tap("Show in Files")
        assertEquals("Forest", editor.session.folder)
        assertRootUnderTheGesture()
    }

    @Test fun theGestureShowsTheFolderAboveAfterARestart() {
        openExample()
        openFiles()
        openFolder("Forest")
        restoration.emulateSavedInstanceStateRestore()
        assertRootUnderTheGesture()
    }

    @Test fun theGestureShowsTheFolderUnderTheTrashAfterARestart() {
        openExample()
        openFiles()
        openFolder("Forest")
        rule.runOnIdle { editor.navigator.openTrash() }
        settle()
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Plant cedar").assertDoesNotExist()
        swipe()
        rule.onNodeWithText("Plant cedar").assertExists()
        rule.runOnIdle { back.dispatchOnBackCancelled() }
        settle()
    }

    @Test fun theGestureShowsTheRowsOfTheFolderAbove() {
        openExample()
        openFiles()
        openFolder("Forest")
        val above = rule.onNode(hasText("Garden") and hasContentDescription("Folder"))
        above.assertDoesNotExist()
        swipe()
        above.assertExists()
        rule.onNodeWithText("Plant cedar").assertExists()
        rule.runOnIdle { back.dispatchOnBackCancelled() }
        settle()
        rule.onNodeWithText("Plant cedar").assertIsDisplayed()
        assertEquals("Forest", editor.session.folder)
    }

    @Test fun trashOpensAtOnceAndReturnsToTheVault() {
        openExample()
        tap("Vault")
        rule.onNode(hasText("Trash") and hasClickAction()).performClick()
        rule.waitForIdle()
        // Its notes are not read yet, and its page is there already.
        assertTrue(editor.busy)
        assertNull(editor.session.trash)
        rule.onNodeWithContentDescription("Back").assertIsDisplayed()
        rule.onNodeWithText("Retry").assertDoesNotExist()
        settle()
        rule.onNodeWithText("Trash is empty.").assertIsDisplayed()
        cancelThenGoBack()
        assertEquals(Route.Inbox, editor.session.place?.route)
        rule.onNodeWithText("About this vault").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag(AREA_BAR_TAG).assertIsDisplayed()
    }

    @Test fun trashOpenedOverAFolderReturnsToIt() {
        openExample()
        openFiles()
        openFolder("Forest")
        val folderPlace = editor.session.place
        rule.runOnIdle { editor.navigator.openTrash() }
        settle()
        rule.runOnIdle { editor.navigator.openTrash() }
        settle()
        cancelThenGoBack()
        assertEquals(folderPlace, editor.session.place)
        rule.onNodeWithText("Plant cedar").assertIsDisplayed()
    }

    /** What the search has found lies over the tabs, and a page of the vault does not come back with it. */
    @Test fun aResultOfTheSearchLeavesThePagesOfTheVault() {
        openExample()
        openVaultPage("App settings")
        rule.runOnIdle { editor.search.open() }
        settle()
        rule.runOnIdle { editor.search.close() }
        settle()
        rule.onNodeWithText("Vault demo").assertDoesNotExist()
        rule.onNodeWithText("App settings").assertIsDisplayed()
        rule.runOnIdle { editor.navigator.openProject("Forest") }
        settle()
        rule.onNodeWithText("Plant cedar").assertIsDisplayed()
        goBack()
        rule.onNodeWithText("Garden").assertIsDisplayed()
        tap("Vault")
        rule.onNodeWithText("Files").assertIsDisplayed()
    }

    @Test fun trashStaysWholeWhileItGoesAway() {
        openExample()
        staysWhole("Trash is empty.", { editor.navigator.openTrash() }, { editor.navigator.back() })
    }

    @Test fun rapidEditorTypingPersistsFullTextOnImmediateSave() {
        openExample()
        (editor.session.storage as WorkingBrowser).vault.create("Fast.md", "")
        rule.runOnIdle { editor.navigator.open("Fast.md") }
        settle()
        val field = rule.onNode(hasSetTextAction())
        field.checkKeyboard(sentences = true, multiline = true)
        field.performTextInput("пример. ")
        field.performTextInput("lowercase\n")
        field.performTextInput("`val x`")
        // Press Save immediately without settling intermediate draft checkpoints.
        rule.onNode(hasText("Save") and hasClickAction()).performClick()
        settle()
        val saved = (editor.session.storage as WorkingBrowser).open("Fast.md").body
        assertEquals("пример. lowercase\n`val x`", saved)
    }

    @Test fun predictiveBackWorksOnCleanCaptureReviewFormAndNewVault() {
        openExample()
        // Clean Capture reveals Inbox underneath and dismisses on commit.
        rule.onNodeWithContentDescription("Write").performClick()
        rule.waitForIdle()
        swipe()
        rule.onNodeWithText("Ask neighbors about saplings").assertExists()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertNull(editor.inbox.thought)
        rule.onNodeWithText("Ask neighbors about saplings").assertIsDisplayed()

        // Clean Review reveals Inbox underneath and dismisses on commit.
        val id = editor.session.board!!.inbox.first().expected.noteId
        rule.runOnIdle { editor.navigator.openEntry(id) }
        settle()
        swipe()
        rule.onNode(hasText("Ask neighbors about saplings") and hasSetTextAction().not()).assertExists()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertNull(editor.inbox.entry)

        // Clean Form reveals Projects underneath and dismisses on commit.
        tap("Projects")
        rule.runOnIdle { editor.forms.propose(FormKind.Project) }
        settle()
        swipe()
        rule.onNodeWithText("Garden").assertExists()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        assertNull(editor.forms.form)

        // Clean NewVault reveals VaultHome underneath and dismisses on commit.
        openVaults()
        rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Open existing"))).performScrollToNode(hasText("Create local vault"))
        tap("Create local vault")
        rule.onNodeWithText("Choose location").assertExists()
        swipe()
        rule.onNodeWithText("Open now · switch vault").assertExists()
        rule.runOnIdle { back.onBackPressed() }
        settle()
        rule.onNodeWithText("Choose location").assertDoesNotExist()
    }

    @Test fun dirtyCaptureReviewAndFormStillConfirmOnBack() {
        openExample()
        // Dirty Capture confirms leave.
        rule.onNodeWithContentDescription("Write").performClick()
        rule.onNodeWithContentDescription("Thought").performTextInput("Unsaved thought")
        rule.runOnIdle { back.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithText("Stay").assertIsDisplayed()
        tap("Close")
        settle()
        assertNull(editor.inbox.thought)

        // Dirty Review confirms leave.
        val id = editor.session.board!!.inbox.first().expected.noteId
        rule.runOnIdle { editor.navigator.openEntry(id) }
        settle()
        rule.onNodeWithText("Title").performTextInput("Saplings")
        rule.runOnIdle { back.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithText("Stay").assertIsDisplayed()
        tap("Close")
        settle()
        assertNull(editor.inbox.entry)

        // Dirty Form confirms leave.
        rule.runOnIdle { editor.forms.propose(FormKind.Project) }
        settle()
        rule.onNodeWithText("Name").performTextInput("Orchard")
        rule.runOnIdle { back.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithText("Stay").assertIsDisplayed()
        tap("Close")
        settle()
        assertNull(editor.forms.form)
    }

    @Test fun predictiveBackFromProjectContinuesForwardWithoutBounceBack() {
        openProject()
        fun tabX() = rule.onNodeWithText("Backlog · 2", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x
        swipe()
        val beforeRelease = tabX()
        assertTrue("the page follows the finger", beforeRelease > 0f)
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { back.onBackPressed() }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        val afterRelease = tabX()
        assertTrue("released page continues exiting ($afterRelease >= $beforeRelease)", afterRelease >= beforeRelease)
        rule.mainClock.autoAdvance = true
        settle()
        assertNull(editor.session.place?.project)
    }

    @Test fun predictiveBackFromNoteEditorContinuesForwardWithoutBounceBack() {
        openExample()
        (editor.session.storage as WorkingBrowser).vault.create("Slide.md", "# Slide\nBody text")
        rule.runOnIdle { editor.navigator.open("Slide.md") }
        settle()
        val field = hasText("Body text")
        rule.onNode(field).assertIsDisplayed()
        fun titleX() = rule.onNode(field).fetchSemanticsNode().positionInRoot.x
        swipe()
        val beforeRelease = titleX()
        assertTrue("the note follows the finger", beforeRelease > 0f)
        rule.mainClock.autoAdvance = false
        // Commit back WITHOUT settling the background worker yet.
        rule.runOnUiThread { back.onBackPressed() }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        val afterRelease = titleX()
        assertTrue("released note continues exiting ($afterRelease >= $beforeRelease)", afterRelease >= beforeRelease)
        rule.mainClock.autoAdvance = true
        settle()
        assertNull(editor.notes.document)
    }

    @Test fun projectNotesTabStaysOnNotesWhileLeaving() {
        openProject()
        tap("Notes · 0")
        rule.onNodeWithText("Forest.md").assertIsDisplayed()
        swipe()
        rule.runOnIdle { back.dispatchOnBackCancelled() }
        settle()
        rule.onNodeWithText("Forest.md").assertIsDisplayed()
        swipe()
        whileLeaving({ back.onBackPressed() }) {
            rule.onNodeWithText("Retry").assertDoesNotExist()
            rule.onNodeWithText("Forest.md").assertExists()
            rule.onNodeWithText("Plant cedar").assertDoesNotExist()
        }
        assertEquals(Area.PROJECTS, editor.session.area)
        assertNull(editor.session.place?.project)
        rule.onNodeWithText("Garden").assertIsDisplayed()
    }

    @Test fun thoughtInputLocksImmediatelyWhileCaptureIsWriting() {
        openExample()
        rule.onNodeWithContentDescription("Write").performClick()
        rule.onNodeWithContentDescription("Thought").performTextInput("initial thought")
        // Click Add to Inbox WITHOUT settling the worker (well before 180ms visual busy delay).
        rule.onNode(hasText("Add to Inbox") and hasClickAction()).performClick()
        rule.waitForIdle()
        assertTrue(editor.busy)
        val isEditable = rule.onNodeWithContentDescription("Thought")
            .fetchSemanticsNode().config.getOrNull(SemanticsProperties.IsEditable)
        assertEquals(false, isEditable)
        rule.runOnIdle { editor.inbox.type("initial thought extra words") }
        assertEquals("initial thought", editor.inbox.input.text.toString())
        settle()
        assertNull(editor.inbox.thought)
        rule.onNodeWithText("initial thought").assertIsDisplayed()
        rule.onNodeWithText("extra words", substring = true).assertDoesNotExist()
    }

    @Test fun formAndReviewInputsLockImmediatelyWhileSubmitting() {
        openExample()
        val id = editor.session.board!!.inbox.first().expected.noteId
        rule.runOnIdle { editor.navigator.openEntry(id) }
        settle()
        rule.onNode(hasText("Select project") and hasClickAction()).performClick()
        rule.onNodeWithText("Garden").performClick()
        rule.onNodeWithText("Title").performTextInput("Saplings")
        // Click Create task WITHOUT settling the worker.
        rule.onNode(hasText("Create task") and hasClickAction()).performClick()
        rule.waitForIdle()
        assertTrue(editor.busy)
        val reviewEditable = rule.onNodeWithText("Title")
            .fetchSemanticsNode().config.getOrNull(SemanticsProperties.IsEditable)
        assertEquals(false, reviewEditable)
        settle()

        // New project form locks immediately while submitting.
        rule.runOnIdle { editor.forms.propose(FormKind.Project) }
        settle()
        rule.onNodeWithText("Name").performTextInput("Orchard")
        rule.onNode(hasText("Create project") and hasClickAction()).performClick()
        rule.waitForIdle()
        assertTrue(editor.busy)
        val formEditable = rule.onNodeWithText("Name")
            .fetchSemanticsNode().config.getOrNull(SemanticsProperties.IsEditable)
        assertEquals(false, formEditable)
        settle()
    }

    @Test fun onlyTheVaultHasTheAreaBarAndAFolderMakesFiles() {
        openExample()
        tap("Vault")
        rule.onNodeWithTag(AREA_BAR_TAG).assertIsDisplayed()
        rule.onNodeWithContentDescription("Write").assertIsDisplayed()
        rule.onNodeWithContentDescription("New file").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
        scrollTap("Files")
        rule.onNodeWithTag(AREA_BAR_TAG).assertDoesNotExist()
        openFolder("Forest")
        button("New file").performClick()
        settle()
        rule.onNodeWithText("New file").assertIsDisplayed()
        rule.onNode(hasSetTextAction() and hasText("Forest/New note.md")).assertExists()
        rule.onNodeWithText("Create file").assertIsDisplayed()
        rule.runOnIdle { editor.forms.close() }
        settle()
        rule.onNodeWithText("Plant cedar").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").performClick()
        settle()
        assertEquals("", editor.session.folder)
        rule.onNode(hasText("Forest") and hasContentDescription("Folder")).assertIsDisplayed()
    }

    @Test fun theDemoKeepsItsFilesAndItsSettings() {
        rule.runOnIdle { editor.vaults.open(null) }
        settle()
        rule.onNodeWithTag(AREA_BAR_TAG).assertDoesNotExist()
        rule.onNodeWithContentDescription("New file").assertDoesNotExist()
        rule.onNodeWithContentDescription("Settings").performClick()
        settle()
        scrollTap("Copies and transfer")
        rule.onNodeWithText("Restore backup").assertIsDisplayed()
        rule.onNodeWithText("Create backup").assertDoesNotExist()
        goBack()
        goBack()
        rule.onNodeWithContentDescription("Settings").assertIsDisplayed()
    }

    @Test fun taskCardShowsPropertiesAndKeepsItsPathInTheMenu() {
        openProject()
        val task = editor.session.board!!.openTasks.first { it.note.title == "Plant cedar" }.note
        tap("Plant cedar")
        rule.onNodeWithContentDescription("Status").assertIsDisplayed()
        rule.onNodeWithContentDescription("Priority").assertIsDisplayed()
        rule.onNodeWithContentDescription("Project").assertIsDisplayed()
        rule.onNodeWithText(task.path).assertDoesNotExist()
        button("Actions").performClick()
        rule.waitForIdle()
        rule.onNodeWithText(task.path).assertIsDisplayed()
        rule.onNodeWithText("Show in Files").assertIsDisplayed()
        // The file names no dates yet, so the menu does not either.
        rule.onNodeWithText("Updated: ", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Created: ", substring = true).assertDoesNotExist()
    }

    @Test fun menuOfACardTellsItsDates() {
        openProject()
        tap("Plant cedar")
        val task = editor.session.board!!.openTasks.first { it.note.title == "Plant cedar" }.note
        rule.runOnIdle { editor.projects.set(task, TaskStatus.ACTIVE) }
        settle()
        button("Actions").performClick()
        rule.waitForIdle()
        val updated = editor.session.board!!.note(task.version.noteId)!!.updated!!
        rule.onNodeWithText("Updated: " + updated.shown(Locale.US)).assertIsDisplayed()
        rule.onNodeWithText("Created: ", substring = true).assertDoesNotExist()
    }

    private fun field() = rule.onNode(hasContentDescription("Note text") and hasSetTextAction())
    private fun taskFile(title: String): File {
        val note = editor.session.board!!.let { it.openTasks + it.doneTasks }.first { it.note.title == title }.note
        val id = (editor.session.storage as WorkingBrowser).identity
        return folder.root.canonicalFile.resolve("home/Working/$id/${note.version.noteId}.md")
    }
    private fun fileOf(title: String) = taskFile(title).readText()

    @Test fun textIsEditedInItsCard() {
        openProject()
        tap("Plant cedar")
        val before = fileOf("Plant cedar")
        assertTrue("# Plant cedar" in before)
        // The heading of the file is the title of the card, and it is there only once.
        assertEquals(1, rule.onAllNodesWithText("Plant cedar").fetchSemanticsNodes().size)
        button("Edit description").performClick()
        settle()
        field().assertIsFocused()
        assertFalse("# Plant cedar" in editor.notes.draft.text)
        rule.onNodeWithText("Plant cedar").assertIsDisplayed()
        rule.onNodeWithContentDescription("Status").assertIsDisplayed()
        rule.onNodeWithText("Forest/Plan.md", substring = true).assertDoesNotExist()
        rule.runOnIdle { editor.notes.edit(editor.notes.opened, TextFieldValue("Dig **deep**.")) }
        settle()
        button("Read note").performClick()
        settle()
        assertNull(editor.notes.document)
        rule.onNodeWithText("Dig deep.").assertIsDisplayed()
        val after = fileOf("Plant cedar")
        assertEquals(before.substringBefore("# Plant cedar") + "# Plant cedar\nDig **deep**.", after.replace(Regex("updated: .*\r?\n"), ""))
        rule.onNodeWithText("Close task").assertIsDisplayed()
    }

    @Test fun propertiesChangeNextToTheTextThatIsTyped() {
        openProject()
        tap("Plant cedar")
        button("Edit description").performClick()
        settle()
        val session = editor.notes.opened
        field().performTextInput("Half a word")
        rule.waitForIdle()
        button("Status").performClick()
        rule.onNode(hasText("Done") and hasClickAction()).performClick()
        rule.waitForIdle() // the sheet leaves first
        // The command runs, and the letters go on.
        assertTrue(editor.busy)
        field().performTextInput(" and more")
        settle()
        settle()
        assertEquals(Phase.DRAFT, editor.notes.status.phase)
        assertEquals(session, editor.notes.opened)
        field().assertIsFocused()
        assertTrue(editor.notes.draft.text.startsWith("Half a word and more"))
        assertEquals("Half a word and more".length, editor.notes.draft.selection.start)
        assertTrue(fileOf("Plant cedar").let { "status: 'done'" in it && "Half a word" in it })
        button("Status").performClick()
        rule.onNode(hasText("Open") and hasClickAction()).performClick()
        settle()
        button("Priority").performClick()
        rule.onNode(hasText("Low") and hasClickAction()).performClick()
        settle()
        assertEquals(session, editor.notes.opened)
        button("Read note").performClick()
        settle()
        assertTrue(fileOf("Plant cedar").let { "status: 'open'" in it && "priority: high" !in it && "Half a word and more" in it })
    }

    /** Letters that are typed while the task moves stay, with the cursor and the keyboard. */
    @Test fun textGoesOnInTheNewProjectOfItsTask() {
        openProject()
        val target = "Garden"
        rule.runOnIdle {
            (editor.session.storage as WorkingBrowser).vault.create("Garden.md", "---\ntype: project\nproject: $target\n---\n")
            editor.session.send(WindowIntent.Reload)
        }
        settle()
        tap("Plant cedar")
        button("Edit description").performClick()
        settle()
        val session = editor.notes.opened
        field().performTextInput("Half a word")
        rule.waitForIdle()
        button("Project").performScrollTo().performClick()
        rule.onNode(hasText(target) and hasClickAction()).performClick()
        rule.waitForIdle()
        assertTrue(editor.busy)
        field().performTextInput(" and more")
        settle()
        settle()
        assertEquals(target, editor.session.place?.project)
        assertEquals(session, editor.notes.opened)
        assertTrue(editor.notes.draft.text.startsWith("Half a word and more"))
        assertEquals("Half a word and more".length, editor.notes.draft.selection.start)
        field().assertIsFocused()
        button("Read note").performClick()
        settle()
        assertTrue("Half a word and more" in fileOf("Plant cedar"))
    }

    /** A card that has just been opened takes the keys, too. */
    @Test fun keyboardOpensTheTextOfACard() {
        openProject()
        tap("Plant cedar")
        rule.onNode(isRoot()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.E) } }
        settle()
        field().assertIsFocused()
    }

    /** The place in a text that could not be opened means nothing to the next note. */
    @Test fun placeInACardIsNotThatOfTheNextNote() {
        openProject()
        tap("Plant cedar")
        val file = taskFile("Plant cedar")
        val bytes = file.readBytes()
        file.writeBytes(byteArrayOf(-1, -2, 0))
        rule.runOnIdle { editor.navigator.edit(5) }
        settle()
        assertNull(editor.notes.document)
        file.writeBytes(bytes)
        rule.runOnIdle { editor.navigator.openText(editor.session.board!!.projectNotes.first()) }
        settle()
        assertTrue(editor.notes.document != null)
        assertEquals(0, editor.notes.anchor)
        assertFalse(editor.notes.typing)
    }

    @Test fun conflictIsSettledInTheCard() {
        openProject()
        tap("Plant cedar")
        val file = taskFile("Plant cedar")
        button("Edit description").performClick()
        settle()
        field().performTextInput("Mine. ")
        settle()
        file.writeText(file.readText() + "\nTheirs")
        rule.runOnIdle { editor.session.send(WindowIntent.Reload) }
        settle()
        // The lists cannot be read by now, but the card knows its title, and the text waits for a choice.
        rule.onNodeWithText("Plant cedar").assertIsDisplayed()
        rule.onNodeWithText("File modified on disk").assertIsDisplayed()
        assertTrue(editor.notes.draft.text.startsWith("Mine. "))
        tap("Use disk version…")
        tap("Use disk")
        rule.onNodeWithText("File modified on disk").assertDoesNotExist()
        assertTrue(editor.notes.draft.text.endsWith("Theirs"))
        assertFalse("# Plant cedar" in editor.notes.draft.text)
        button("Priority").assertIsEnabled()
        button("Read note").performClick()
        settle()
        rule.onNodeWithText("Close task").assertIsEnabled()
    }

    @Test fun wholeFileIsAnActionOfTheMenu() {
        openProject()
        tap("Plant cedar")
        button("Edit description").performClick()
        settle()
        button("Note actions").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Forest/Plan.md").assertIsDisplayed()
        tap("Edit Markdown file")
        assertTrue(editor.notes.draft.text.let { it.startsWith("---") && "# Plant cedar" in it })
        rule.runOnIdle {
            editor.notes.edit(editor.notes.opened, TextFieldValue(editor.notes.draft.text.replace("priority: high", "priority: P2")))
        }
        settle()
        button("Note actions").performClick()
        rule.waitForIdle()
        tap("Save")
        button("Priority").assertTextContains("P2")
        button("Note actions").performClick()
        rule.waitForIdle()
        tap("Back to description")
        assertFalse(editor.notes.draft.text.startsWith("---"))
        assertFalse("# Plant cedar" in editor.notes.draft.text)
    }

    @Test fun longTextIsReadWholeAndEditedWhereItWasRead() {
        openProject()
        val text = (1..900).joinToString("\n\n") { "Step $it of a long description." }
        rule.runOnIdle {
            (editor.session.storage as WorkingBrowser).vault
                .create("Long.md", "---\ntype: task\ntitle: Long\nproject: Forest\nstatus: open\n---\n# Long\n\n$text")
            editor.session.send(WindowIntent.Reload)
        }
        settle()
        tap("Long")
        val page = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Description")))
        page.performScrollToNode(hasText("Step 900 of a long description."))
        page.performScrollToNode(hasText("Step 450 of a long description."))
        // The way to the editor stays in sight. The keyboard has the same way.
        button("Edit description").assertIsDisplayed().performClick()
        settle()
        val at = editor.notes.draft.run { text.substring(selection.start) }.substringAfter("Step ").substringBefore(" ").toInt()
        assertTrue("$at", at in 430..470)
        field().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.E) } }
        settle()
        assertNull(editor.notes.document)
        rule.onNodeWithText("Step $at of a long description.").assertIsDisplayed()
        rule.onNode(isRoot()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.E) } }
        settle()
        field().assertIsFocused()
    }

    @Test fun cardIsEditedInLargeLetters() {
        openProject()
        scale = 2f
        tap("Plant cedar")
        button("Edit description").performClick()
        settle()
        // The names stand in one line, which scrolls.
        val pill = button("Project").fetchSemanticsNode().size
        assertTrue("$pill", pill.width > pill.height)
        for (part in listOf("Read note", "Status")) {
            rule.onNode((hasText(part) or hasContentDescription(part)) and hasClickAction()).assertIsDisplayed()
        }
        field().performTextInput("Большие буквы ")
        settle()
        button("Read note").performClick()
        settle()
        rule.onNodeWithText("Большие буквы", substring = true).assertExists()
    }

    @Test fun aSheetIgnoresBackAndSecondRowWhileLeaving() {
        openExample()
        openVaults()
        rule.mainClock.autoAdvance = false
        val create = rule.onNode(hasText("Create local vault") and hasClickAction())
        val openExisting = rule.onNode(hasText("Open existing") and hasClickAction())
        create.performClick()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { back.onBackPressed() }
        openExisting.assertIsNotEnabled()
        rule.mainClock.autoAdvance = true
        settle()
        rule.onNodeWithText("Choose location").assertIsDisplayed()
        rule.onNodeWithText("Open existing").assertDoesNotExist()
    }

    @Test fun demoSettingsOpensSearchNoteDirectlyWithoutBeingTrapped() {
        rule.runOnIdle { editor.vaults.open(null) }
        settle()
        rule.onNodeWithContentDescription("Settings").performClick()
        settle()
        rule.runOnIdle { editor.navigator.open("Демо.md") }
        settle()
        assertEquals("Демо.md", editor.notes.document?.id?.path)
        rule.onNodeWithText("App settings").assertDoesNotExist()
    }

    @Test fun backupKeepsConfigOnPickerCancelShowsSingleCloseOnFailureAndStaysOpenWhenRestoredVaultFails() {
        openExample()
        copiesAction("Create backup")
        val draftsToggle = rule.onNode(isToggleable())
        draftsToggle.performClick()
        rule.onNode(isToggleable() and isOff()).assertExists()
        picked = null
        tap("Choose folder")
        rule.onNodeWithText("Choose folder").assertIsDisplayed()
        rule.onNode(isToggleable() and isOff()).assertExists()
        rule.runOnIdle { back.onBackPressed() }
        settle()

        // Valid backup for restore test, then corrupt archive for failure state.
        backupThroughPages()
        val copy = archive.readBytes()
        archive.writeText("damaged")
        copiesAction("Restore backup")
        picked = Uri.fromFile(archive)
        tap("Choose archive")
        rule.onNodeWithText("Cannot read or verify", substring = true).assertExists()
        val closeCount = rule.onAllNodesWithText("Close").fetchSemanticsNodes().size +
            rule.onAllNodesWithContentDescription("Close").fetchSemanticsNodes().size
        assertEquals(1, closeCount)
        tap("Close")

        // Corrupt restored vault so Open vault fails and keeps BackupScreen open with error banner.
        archive.writeBytes(copy)
        copiesAction("Restore backup")
        picked = Uri.fromFile(archive)
        tap("Choose archive")
        val restoredId = requireNotNull(editor.vaults.restored)
        folder.root.resolve("home/Working/$restoredId/index").writeText("broken")
        tap("Open vault")
        assertTrue(editor.vaults.openError.isNotEmpty())
        rule.onNodeWithText("Vault restored", substring = true).assertExists()
        rule.onNodeWithText(editor.vaults.openError).assertExists()
    }

    @Test
    @Config(qualifiers = "w1280dp-h1000dp")
    fun twoPaneFilesBackLeavesFolderInsteadOfOnlyClosingNote() {
        resize(1280, 900)
        openExample()
        openFiles()
        openFolder("Forest")
        tap("Plant cedar")
        assertEquals("Forest/Plan.md", editor.notes.document?.id?.path)
        assertEquals("Forest", editor.session.folder)
        rule.onNodeWithContentDescription("Back").performClick()
        settle()
        assertEquals("", editor.session.folder)
    }

    @Test fun demoSettingsExitsCleanlyIntoSampleVault() {
        rule.runOnIdle { editor.vaults.open(null) }
        settle()
        rule.onNodeWithContentDescription("Settings").performClick()
        settle()
        scrollTap("Create sample tasks")
        rule.onNodeWithText("Ask neighbors about saplings").assertIsDisplayed()
        rule.onNodeWithText("App settings").assertDoesNotExist()
    }
}
