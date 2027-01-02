package com.ifyou.axonory.ui.vault

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ifyou.axonory.Stage1DriveCoordinator
import com.ifyou.axonory.Stage1OwnerPort
import com.ifyou.axonory.Stage2DriveCoordinator
import com.ifyou.axonory.designsystem.AxonoryTheme
import com.ifyou.axonory.files.DriveAuth
import com.ifyou.axonory.files.DriveStores
import com.ifyou.axonory.files.FakeGoogle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
        file.writeText("a")
    }

    private fun show(): DriveAuth {
        val drive = google.process(Dispatchers.IO)
        runBlocking { drive.restore() }
        rule.setContent {
            AxonoryTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    DriveSection(
                        drive,
                        Stage1DriveCoordinator(NoOwner),
                        Stage2DriveCoordinator(NoOwner, stores.stage2, stores.keys),
                        enabled = true,
                    )
                }
            }
        }
        return drive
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

    private object NoOwner : Stage1OwnerPort {
        override val busy = true
        override fun enter(work: () -> Unit, done: () -> Unit, failed: (String) -> Unit, closed: () -> Unit) = Unit
        override fun detached(work: () -> Unit, commit: () -> Unit, deliver: () -> Unit, closed: () -> Unit) = Unit
        override fun recover(work: () -> Unit, done: () -> Unit) = Unit
    }
}
