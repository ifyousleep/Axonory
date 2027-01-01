package com.ifyou.axonory.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.ifyou.axonory.designsystem.AxonoryTheme
import com.ifyou.axonory.ui.vault.AboutState
import com.ifyou.axonory.ui.vault.AboutVaultPage
import com.ifyou.axonory.ui.vault.KnownVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class AboutVaultTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var clipboard: ClipboardManager
    private val id = "0d5c7f6e-2b1a-4c3d-9e8f-7a6b5c4d3e2f"
    private val path = "Внутренняя память/Audiobooks/ПроектыДлинноеИмяБезПробелов/2027/Axonory-$id"

    @Test fun phone() = checkPage(1f)

    @Test fun largePhoneText() = checkPage(2f)

    @Test fun privateVaultWithLargeText() = checkPage(2f, linked = false)

    private fun checkPage(scale: Float, linked: Boolean = true) {
        val place = if (linked) path else "Inside the app"
        val vault = KnownVault(id, "Архив проектов и рабочих материалов за 2027 год", place, linked)
        val warning = "Vault disconnected. Files remain in \"$path\"."
        rule.setContent {
            clipboard = LocalContext.current.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                AxonoryTheme {
                    Surface { AboutVaultPage(AboutState(vault, place, message = warning), true, {}, {}) }
                }
            }
        }
        layout(warning)
        layout(vault.name)
        val location = layout(place)
        if (linked) {
            assertTrue(location.lineCount > 1)
            assertEquals('/', path[location.getLineStart(1) - 1])
        }
        copy(place)
        val result = layout(id)
        if (scale == 2f) assertTrue(result.lineCount in 2..3)
        for (line in 1 until result.lineCount) {
            assertEquals('-', id[result.getLineStart(line) - 1])
        }
        copy(id)
        val action = if (linked) "Disconnect…" else "Delete permanently…"
        rule.onNode(hasScrollAction()).performScrollToNode(hasText(action))
        rule.onNodeWithText(action).performScrollTo().assertIsDisplayed().assertIsEnabled()
    }

    private fun layout(value: String): TextLayoutResult {
        rule.onNodeWithText(value).performScrollTo().assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(value, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(results)) }
        return results.single().also {
            assertFalse("$value: ${it.size} ${it.multiParagraph.width} ${it.multiParagraph.height}", it.hasVisualOverflow)
            assertEquals(value, it.layoutInput.text.text)
            assertEquals(value.length, it.getLineEnd(it.lineCount - 1))
        }
    }

    private fun copy(value: String) {
        val node = rule.onNodeWithText(value, useUnmergedTree = true)
        node.performMouseInput {
            moveTo(topLeft)
            press()
            moveTo(center)
            moveTo(bottomRight)
            release()
        }
        node.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
        rule.runOnIdle { assertEquals(value, clipboard.primaryClip?.getItemAt(0)?.text?.toString()) }
    }
}
