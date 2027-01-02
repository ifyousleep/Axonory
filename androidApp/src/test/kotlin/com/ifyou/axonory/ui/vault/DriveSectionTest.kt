package com.ifyou.axonory.ui.vault

import android.app.Activity
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import com.ifyou.axonory.Stage1DriveCoordinator
import com.ifyou.axonory.Stage1OwnerPort
import com.ifyou.axonory.Stage2DriveCoordinator
import com.ifyou.axonory.designsystem.AxonoryTheme
import com.ifyou.axonory.files.DriveAuth
import com.ifyou.axonory.files.DriveStores
import com.ifyou.axonory.files.FakeGoogle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Suppress("InjectDispatcher") // the section launches on the main thread and must see real background work
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w600dp-h891dp")
class DriveSectionTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val folder = TemporaryFolder()

    private val file by lazy { folder.root.resolve("drive-session") }
    private val google by lazy { FakeGoogle(file) }
    private val stores = DriveStores.inMemory()

    @Before fun signedInBefore() {
        file.writeText("a\n")
    }

    private fun show(): DriveAuth {
        val drive = google.process(Dispatchers.IO)
        runBlocking { drive.restore() }
        rule.setContent {
            Section(drive)
        }
        return drive
    }

    @Composable
    private fun Section(drive: DriveAuth) = AxonoryTheme {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            DriveSection(
                drive,
                Stage1DriveCoordinator(NoOwner),
                Stage2DriveCoordinator(NoOwner, stores.stage2, stores.keys),
                enabled = true,
            )
        }
    }

    @Test fun offlineOffersARetryInsteadOfSigningIn() {
        google.authorize = google::offline
        show()
        rule.onNodeWithText("Sign in to Drive").assertDoesNotExist()
        rule.onNodeWithText("Sign out of Drive").assertIsEnabled()
        google.authorize = { google.granted("token-a") }
        rule.onNodeWithText("Restore the Drive session").performScrollTo().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Signed in to Drive.").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Sign in to Drive").assertIsNotEnabled()
    }

    @Test fun aNeededConsentOffersToSignInAndToSignOut() {
        google.authorize = google::needsConsent
        val drive = show()
        rule.onNodeWithText("Sign in again to continue.").assertExists()
        rule.onNodeWithText("Sign in to Drive").assertIsEnabled()
        assertTrue(file.exists())
        rule.onNodeWithText("Sign out of Drive").performScrollTo().performClick()
        rule.waitUntil(5_000) { !drive.state.value.canSignOut }
        rule.onNodeWithText("Sign out of Drive").assertIsNotEnabled()
        assertFalse(file.exists())
    }

    private class Registry :
        ActivityResultRegistry(),
        ActivityResultRegistryOwner {
        val codes = mutableListOf<Int>()
        override val activityResultRegistry get() = this

        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            codes += requestCode
        }
    }

    /**
     * Opens the consent screen of Google, ends the process, runs [meanwhile] in a second one and delivers the answer
     * to the window of a third one.
     */
    private fun consentAfterRestart(before: () -> Unit = {}, meanwhile: suspend (DriveAuth) -> Unit = {}): DriveAuth {
        google.authorize = google::needsConsent
        google.consentResult = { google.result("token-b") }
        val registry = Registry()
        var drive = google.process(Dispatchers.IO)
        runBlocking { drive.restore() }
        val window = StateRestorationTester(rule)
        window.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry) { Section(drive) }
        }
        rule.onNodeWithText("Sign in to Drive").performScrollTo().performClick()
        rule.waitUntil(5_000) { registry.codes.size == 1 }

        before()
        runBlocking { meanwhile(google.process(Dispatchers.IO)) }
        drive = google.process(Dispatchers.IO)
        window.emulateSavedInstanceStateRestore()
        rule.runOnIdle { registry.dispatchResult(registry.codes.single(), Activity.RESULT_OK, Intent()) }
        return drive
    }

    @Test fun aConsentReachesTheRecreatedWindow() {
        val drive = consentAfterRestart()
        rule.waitUntil(5_000) { drive.state.value.signedIn }
        assertEquals("b\n", file.readText())
    }

    @Test fun aConsentFromBeforeASignOutDoesNotSignIn() {
        val drive = consentAfterRestart(meanwhile = { it.signOut() })
        // The answer is handled in order with this later call, so nothing is left running afterwards.
        rule.waitForIdle()
        runBlocking { drive.restore() }
        assertFalse(drive.state.value.signedIn)
        assertFalse(file.exists())
    }

    /** Nothing at all can be written, so only the window knows that the request has ended. */
    @Test fun aWindowDropsItsConsentWhenTheSignOutCannotBeRecorded() {
        google.marker = folder.newFile("not-a-folder").resolve("drive-signed-out")
        try {
            val drive = consentAfterRestart(before = {
                file.setReadOnly()
                folder.root.setReadOnly()
                assumeFalse("root ignores the permissions", file.canWrite())
                rule.onNodeWithText("Sign out of Drive").performScrollTo().performClick()
                rule.waitUntil(5_000) {
                    rule.onAllNodesWithText("Sign-out is not confirmed", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
            })
            rule.waitForIdle()
            google.authorize = google::offline
            runBlocking { drive.restore() }
            assertFalse(drive.state.value.signedIn)
        } finally {
            folder.root.setWritable(true)
            file.setWritable(true)
        }
    }

    private object NoOwner : Stage1OwnerPort {
        override val busy = true
        override fun enter(work: () -> Unit, done: () -> Unit, failed: (String) -> Unit, closed: () -> Unit) = Unit
        override fun detached(work: () -> Unit, commit: () -> Unit, deliver: () -> Unit, closed: () -> Unit) = Unit
        override fun recover(work: () -> Unit, done: () -> Unit) = Unit
    }
}
