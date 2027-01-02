package com.ifyou.axonory.files

import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.tasks.TaskCompletionSource
import com.ifyou.axonory.SyncKeyCache
import com.ifyou.axonory.SyncKeyCacheLoad
import com.ifyou.axonory.SyncKeyCacheState
import com.ifyou.axonory.SyncKeyRing
import com.ifyou.axonory.crypto.TinkPrimitives
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("InjectDispatcher") // blocking calls need a real thread besides the one of the test
@RunWith(RobolectricTestRunner::class)
class DriveAuthRestoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val file by lazy { folder.root.resolve("drive-session") }
    private val google by lazy { FakeGoogle(file) }

    private fun TestScope.process(revoker: DriveGrantRevoker? = null) = google.process(StandardTestDispatcher(testScheduler), revoker)

    /** Ends with account `a` signed in by an earlier process. */
    private suspend fun TestScope.signedInBefore() {
        assertEquals(DriveSignInStep.Done, process().signIn())
        google.requests.clear()
    }

    @Test fun aNewProcessRestoresTheSameAccountWithoutAWindow() = runTest {
        signedInBefore()
        assertEquals("a", file.readText())

        val drive = process()
        assertFalse(drive.state.value.signedIn)
        drive.restore()

        assertEquals(DriveAuthState(available = true, signedIn = true), drive.state.value)
        assertEquals(1, google.requests.size)
        assertEquals(AuthorizationRequest.Prompt.NOT_SET, google.requests.single().prompt)
        assertEquals("token-a", withContext(Dispatchers.IO) { drive.tokens().accessToken(false) })
        assertEquals("only the ID is on the disk", "a", file.readText())
    }

    @Test fun nobodyIsAskedBeforeTheFirstSignIn() = runTest {
        val drive = process()
        drive.restore()
        assertEquals(DriveAuthState(available = true), drive.state.value)
        assertTrue(google.requests.isEmpty())
    }

    @Test fun beingOfflineKeepsTheSessionForARetry() = runTest {
        signedInBefore()
        val online = google.check
        // Play Services has no answer, or hands out a cached token that nobody can check.
        for (offline in listOf<() -> Unit>({ google.authorize = google::offline }, { google.check = { "TRANSIENT" } })) {
            val drive = process()
            offline()
            drive.restore()
            val waiting = drive.state.value
            assertFalse(waiting.signedIn)
            assertFalse(waiting.busy)
            assertEquals("TRANSIENT", waiting.status)
            assertTrue(waiting.canRetryRestore)
            assertTrue(waiting.canSignOut)
            assertEquals("a", file.readText())

            google.authorize = { google.granted("token-a") }
            google.check = online
            drive.restore()
            assertTrue(drive.state.value.signedIn)
        }
    }

    @Test fun aSilentPlayServicesDoesNotBlockForever() = runTest {
        signedInBefore()
        google.authorize = { TaskCompletionSource<AuthorizationResult>().task }
        val drive = process()
        val restoring = launch { drive.restore() }
        runCurrent()
        assertEquals("restoring", drive.state.value.status)
        advanceTimeBy(30_001)
        assertTrue(restoring.isCompleted)
        assertTrue(drive.state.value.canRetryRestore)
        assertEquals("a", file.readText())
    }

    @Test fun anotherAccountIsNeitherAcceptedNorRemembered() = runTest {
        signedInBefore()
        google.authorize = { google.granted("token-b") }
        val drive = process()
        drive.restore()
        val state = drive.state.value
        assertFalse(state.signedIn)
        assertFalse(state.canRetryRestore)
        assertEquals("other_account", state.status)
        assertNull(withContext(Dispatchers.IO) { drive.tokens(started = -1).accessToken(false) })
        assertEquals("a", file.readText())

        // The next sign-in must not take the offered account without asking, even after signing out.
        drive.signOut()
        google.authorize = google::needsConsent
        assertTrue(drive.signIn() is DriveSignInStep.Consent)
        assertEquals(AuthorizationRequest.Prompt.SELECT_ACCOUNT, google.requests.last().prompt)
        google.consentResult = { google.result("token-b") }
        assertEquals(DriveSignInStep.Done, drive.finishConsent(Intent()))
        assertEquals("the person chose it", "b", file.readText())
    }

    @Test fun aNeededConsentOnlyOffersToSignIn() = runTest {
        signedInBefore()
        for (answer in listOf({ google.needsConsent() }, { google.failed(CommonStatusCodes.SIGN_IN_REQUIRED) })) {
            google.authorize = answer
            val drive = process()
            drive.restore()
            val state = drive.state.value
            assertFalse(state.signedIn)
            assertFalse(state.canRetryRestore)
            assertEquals("authorization", state.status)
            assertTrue(state.canSignOut)
        }
    }

    @Test fun aRefusedCachedTokenIsReplacedOnce() = runTest {
        signedInBefore()
        google.check = { if (it == "token-old") "authorization" else "account:a" }
        google.authorize = { google.granted(if (google.cleared.isEmpty()) "token-old" else "token-new") }
        val drive = process()
        drive.restore()
        assertTrue(drive.state.value.signedIn)
        assertEquals(listOf("token-old"), google.cleared)

        // Revoked elsewhere: Google refuses every token.
        google.check = { "authorization" }
        google.requests.clear()
        val revoked = process()
        revoked.restore()
        assertFalse(revoked.state.value.signedIn)
        assertEquals("authorization", revoked.state.value.status)
        assertEquals(2, google.requests.size)
    }

    @Test fun anExpiredTokenOfARestoredSessionIsRenewedSilently() = runTest {
        signedInBefore()
        val drive = process()
        drive.restore()
        val tokens = drive.tokens()
        google.authorize = { google.granted("token-next") }
        assertEquals("token-next", withContext(Dispatchers.IO) { tokens.accessToken(true) })
        assertEquals(listOf("token-a"), google.cleared)
        google.authorize = google::needsConsent
        assertNull(withContext(Dispatchers.IO) { tokens.accessToken(true) })
    }

    @Test fun signingOutLastsAcrossRestarts() = runTest {
        signedInBefore()
        val drive = process()
        drive.restore()
        drive.signOut()
        assertEquals(DriveAuthState(available = true), drive.state.value)
        assertFalse(file.exists())
        google.requests.clear()
        drive.restore()
        process().restore()
        assertTrue(google.requests.isEmpty())
    }

    @Test fun aRememberedSessionCanBeGivenUpOffline() = runTest {
        signedInBefore()
        google.authorize = google::offline
        val drive = process()
        drive.restore()
        drive.signOut()
        assertEquals(DriveAuthState(available = true), drive.state.value)
        assertFalse(file.exists())
    }

    @Test fun aLateAnswerDoesNotUndoSigningOut() = runTest {
        signedInBefore()
        val reply = TaskCompletionSource<AuthorizationResult>()
        google.authorize = { reply.task }
        val drive = process()
        val restoring = launch { drive.restore() }
        runCurrent()
        assertTrue("sign-out is offered meanwhile", drive.state.value.canSignOut)
        drive.signOut()
        assertEquals(DriveAuthState(available = true), drive.state.value)

        reply.setResult(google.result("token-a"))
        restoring.join()
        assertEquals(DriveAuthState(available = true), drive.state.value)
        assertFalse(file.exists())
    }

    @Test fun aLateSignInDoesNotUndoSigningOut() = runTest {
        val reply = TaskCompletionSource<AuthorizationResult>()
        google.authorize = { reply.task }
        val drive = process()
        val signingIn = async { drive.signIn() }
        runCurrent()
        drive.signOut()
        reply.setResult(google.result("token-a"))
        assertEquals(DriveSignInStep.Failed(""), signingIn.await())
        assertEquals(DriveAuthState(available = true), drive.state.value)
        assertFalse(file.exists())
    }

    @Test fun aLateConsentDoesNotUndoSigningOut() = runTest {
        google.authorize = google::needsConsent
        google.consentResult = { google.result("token-a") }
        val drive = process()
        assertTrue(drive.signIn() is DriveSignInStep.Consent)
        drive.signOut()
        assertEquals(DriveSignInStep.Failed(""), drive.finishConsent(Intent()))
        assertFalse(drive.state.value.signedIn)
        assertFalse(file.exists())
    }

    @Test fun aConsentThatOutlivesTheProcessStillCounts() = runTest {
        google.consentResult = { google.result("token-a") }
        val drive = process()
        assertEquals(DriveSignInStep.Done, drive.finishConsent(Intent()))
        assertEquals("a", file.readText())
    }

    @Test fun revokingForgetsTheSessionBeforeGoogleAnswers() = runTest {
        signedInBefore()
        val confirmed = listOf(true, false)
        for (answer in confirmed) {
            var rememberedDuringRequest = true
            val drive = process {
                rememberedDuringRequest = file.exists()
                answer
            }
            google.authorize = { google.granted("token-a") }
            drive.signIn()
            assertTrue(file.exists())
            drive.revokeAccess()
            assertFalse(rememberedDuringRequest)
            assertEquals(!answer, drive.state.value.canRetryRevoke)
            google.requests.clear()
            drive.restore()
            process().restore()
            assertTrue(google.requests.isEmpty())
        }
    }

    @Test fun aLateAnswerDoesNotUndoRevoking() = runTest {
        signedInBefore()
        val reply = TaskCompletionSource<AuthorizationResult>()
        google.authorize = { reply.task }
        val drive = process { true }
        val restoring = launch { drive.restore() }
        runCurrent()
        val revoking = launch { drive.revokeAccess() }
        runCurrent()
        assertFalse(file.exists())
        reply.setResult(google.result("token-a"))
        restoring.join()
        revoking.join()
        assertEquals(DriveAuthState(available = true, status = "revoked"), drive.state.value)
        assertFalse(file.exists())
    }

    @Test fun keysGoOnlyWhenThePersonEndsTheSession() = runTest {
        signedInBefore()
        var forgotten = 0
        val cache = object : SyncKeyCache {
            override fun load() = SyncKeyCacheLoad(SyncKeyCacheState.ABSENT)
            override fun save(bytes: ByteArray) = false
            override fun clear() {
                forgotten++
            }
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val drive = google.process(dispatcher, { true }, SyncKeyRing(TinkPrimitives(), cache))
        for (answer in listOf({
            google.offline()
        }, { google.needsConsent() }, { google.granted("token-b") }, { google.granted("token-a") })) {
            google.authorize = answer
            drive.restore()
        }
        assertTrue(drive.state.value.signedIn)
        assertEquals(0, forgotten)
        drive.signOut()
        assertEquals(1, forgotten)
        drive.signIn()
        drive.revokeAccess()
        assertEquals(2, forgotten)
    }

    @Test fun aClosedWindowLeavesTheRestoreRepeatable() = runTest {
        signedInBefore()
        google.authorize = { TaskCompletionSource<AuthorizationResult>().task }
        val drive = process()
        val restoring = launch { drive.restore() }
        runCurrent()
        restoring.cancel()
        restoring.join()
        assertFalse(drive.state.value.busy)
        assertTrue(drive.state.value.canRetryRestore)
        google.authorize = { google.granted("token-a") }
        drive.restore()
        assertTrue(drive.state.value.signedIn)
    }

    @Test fun aFailedForgetIsReportedAndNotUsedAgain() = runTest {
        // A folder in place of the file cannot be removed.
        file.mkdir()
        file.resolve("inside").writeText("x")
        val drive = process()
        drive.signIn()
        drive.signOut()
        assertTrue(drive.state.value.forgetFailed)
        assertTrue(drive.state.value.canSignOut)
        file.deleteRecursively()
        drive.signOut()
        assertFalse(drive.state.value.forgetFailed)
    }

    @Test fun operationsOfAnEndedSessionGetNoMoreTokens() = runTest {
        val drive = process()
        drive.signIn()
        val tokens = drive.tokens()
        drive.signOut()
        google.requests.clear()
        for (refresh in listOf(false, true)) assertNull(withContext(Dispatchers.IO) { tokens.accessToken(refresh) })
        assertTrue(google.requests.isEmpty())
    }

    /** The account check blocks its thread, so signing out must neither wait for it nor lose to it. */
    @Test fun signingOutDoesNotWaitForABlockedCheck() = runBlocking {
        val dispatcher: CoroutineDispatcher = Dispatchers.IO
        google.process(dispatcher).signIn()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        google.check = {
            entered.countDown()
            release.await(10, TimeUnit.SECONDS)
            "account:a"
        }
        val drive = google.process(dispatcher)
        val restoring = launch(dispatcher) { drive.restore() }
        try {
            withContext(dispatcher) { assertTrue(entered.await(10, TimeUnit.SECONDS)) }
            withTimeout(5_000) { drive.signOut() }
            assertFalse(file.exists())
        } finally {
            release.countDown()
        }
        restoring.join()
        assertEquals(DriveAuthState(available = true), drive.state.value)
        assertFalse(file.exists())
    }
}
