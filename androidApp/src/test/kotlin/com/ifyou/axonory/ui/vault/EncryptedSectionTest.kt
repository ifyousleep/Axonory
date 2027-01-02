package com.ifyou.axonory.ui.vault

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.ifyou.axonory.Stage1OwnerPort
import com.ifyou.axonory.Stage2DriveCoordinator
import com.ifyou.axonory.Stage2KeyUse
import com.ifyou.axonory.designsystem.AxonoryTheme
import com.ifyou.axonory.files.DriveAuth
import com.ifyou.axonory.files.DriveAuthState
import com.ifyou.axonory.files.DriveStores
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EncryptedSectionTest {
    @get:Rule val rule = createComposeRule()
    private val stores = DriveStores.inMemory()

    private object NoOwner : Stage1OwnerPort {
        override val busy = true
        override fun enter(work: () -> Unit, done: () -> Unit, failed: (String) -> Unit, closed: () -> Unit) = Unit
        override fun detached(work: () -> Unit, commit: () -> Unit, deliver: () -> Unit, closed: () -> Unit) = Unit
        override fun recover(work: () -> Unit, done: () -> Unit) = Unit
    }

    private fun show(content: @Composable () -> Unit) =
        rule.setContent { AxonoryTheme { Column(Modifier.verticalScroll(rememberScrollState())) { content() } } }

    private fun section(signedIn: Boolean) = show {
        EncryptedSection(
            DriveAuth(RuntimeEnvironment.getApplication(), stores.keys),
            Stage2DriveCoordinator(NoOwner, stores.stage2, stores.keys),
            DriveAuthState(available = true, signedIn = signedIn),
            enabled = true,
        )
    }

    @Test fun aNewKeyIsShownBeforeItIsUsedAndStaysTheSame() {
        section(signedIn = true)
        val key = checkNotNull(stores.keys.nextRecoveryKey(Stage2KeyUse.CREATE))
        repeat(2) {
            rule.onNodeWithText("Create an encrypted test store").performScrollTo().performClick()
            rule.onNodeWithText(key).assertIsDisplayed()
            rule.onNodeWithText("Cancel").performClick()
            rule.onNodeWithText(key).assertDoesNotExist()
        }
    }

    @Test fun aKeyIsCopiedOnlyAfterAPressAndAsASecret() = copies("Copy the recovery key", "Key copied")

    @Config(qualifiers = "ru-w320dp-h480dp", fontScale = 1.5f)
    @Test
    fun aKeyIsCopiedInRussianOnASmallScreen() = copies("Скопировать ключ восстановления", "Ключ скопирован")

    private fun copies(button: String, done: String) {
        val clipboard = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)
        val key = checkNotNull(stores.keys.nextRecoveryKey(Stage2KeyUse.CREATE))
        var agreed = false
        show { NewKeyQuestion(key, close = {}) { agreed = true } }
        rule.onNodeWithText(key).performScrollTo().assertIsDisplayed()
        assertNull(clipboard.primaryClip)
        rule.onNodeWithText(done).assertDoesNotExist()
        rule.onNodeWithText(button).performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText(done).assertIsDisplayed()
        val clip = checkNotNull(clipboard.primaryClip)
        assertEquals(key, clip.getItemAt(0).text.toString())
        assertTrue(clip.description.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
        assertFalse(key in clip.description.toString())
        assertFalse(agreed)
    }

    @Test fun withoutASessionOnlyTheLocalKeyCanGo() {
        section(signedIn = false)
        for (label in listOf(
            "Create an encrypted test store",
            "Enter a recovery key",
            "Replace all keys",
            "Delete the encrypted test store",
        )) {
            rule.onNodeWithText(label).performScrollTo().assertIsNotEnabled()
        }
        rule.onNodeWithText("Forget the key on this device").performScrollTo().assertIsEnabled()
    }

    @Test fun aTypedKeyIsPassedOnAsItIs() {
        var typed: String? = null
        show { TypedKeyQuestion(close = {}) { typed = it } }
        rule.onNodeWithText("Open").assertIsNotEnabled()
        rule.onNodeWithText("Recovery key").performTextInput("0004 1061")
        rule.onNodeWithText("Open").performClick()
        assertEquals("0004 1061", typed)
    }

    @Test fun everyResultHasWords() {
        val results = (
            "key_ready:cached key_ready:memory key_changed old_key_left rotated:2 sealed_left:android:1 sealed_read:macos:2 " +
                "sealed_deleted:3 key_forgotten key_needed key_typo key_refused key_exists key_in_use key_conflict " +
                "note_conflict several_stores no_store store_damaged corrupted_object device_locked pending_stale"
            ).split(' ')
        val texts = mutableMapOf<String, String?>()
        show { for (result in results + "something else") texts[result] = encryptedStatusText(result) }
        rule.waitForIdle()
        for (result in results) assertNotNull(result, texts[result])
        assertNull(texts["something else"])
    }
}
