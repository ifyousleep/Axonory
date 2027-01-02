package com.ifyou.axonory.files

import android.accounts.Account
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import androidx.compose.runtime.Stable
import com.google.android.gms.auth.api.identity.AuthorizationClient
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.ifyou.axonory.BuildConfig
import com.ifyou.axonory.Stage1DriveCoordinator
import com.ifyou.axonory.Stage1OperationHandle
import com.ifyou.axonory.Stage2Access
import com.ifyou.axonory.SyncKeyRing
import com.ifyou.axonory.drive.APP_DATA_SCOPE
import com.ifyou.axonory.drive.DRIVE_ACCOUNT_PREFIX
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveHttpSession
import com.ifyou.axonory.drive.configuredClientId
import com.ifyou.axonory.drive.defaultDriveWait
import com.ifyou.axonory.sync.SyncFailure
import com.ifyou.axonory.sync.TransportException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class DriveAuthState(
    val available: Boolean,
    val signedIn: Boolean = false,
    val busy: Boolean = false,
    val status: String = "",
    val canRetryRevoke: Boolean = false,
    /** Another account was signed in before, and Google did not confirm that its access was revoked. */
    val earlierAccess: Boolean = false,
    /** A session of an earlier run is remembered but not active. Only signing out or revoking forgets it. */
    val remembered: Boolean = false,
    /** The remembered session could not be checked, for example offline. */
    val canRetryRestore: Boolean = false,
    /** The person signed out, but nothing on the device could record it, so a restart may bring the session back. */
    val forgetFailed: Boolean = false,
) {
    /** A remembered session can be given up at any moment, even while it is being restored. */
    val canSignOut: Boolean get() = (signedIn && !busy) || remembered || forgetFailed
}

internal sealed interface DriveSignInStep {
    data object Done : DriveSignInStep

    /** Hand [request] back to [DriveAuth.finishConsent] with the answer of this very screen. */
    data class Consent(val intentSender: IntentSender, val request: String) : DriveSignInStep

    data class Failed(val reason: String) : DriveSignInStep
}

private fun interface DriveOperation {
    fun start(clientId: String, account: String, tokens: DriveAccessTokenSource, done: (String) -> Unit): Stage1OperationHandle
}

/** What Google says about the access without showing anything to the person. */
private sealed interface DriveAnswer {
    class Verified(val token: String, val account: String, val owner: Account?) : DriveAnswer

    class Consent(val intentSender: IntentSender) : DriveAnswer

    class Refused(val status: String) : DriveAnswer
}

/**
 * Android Drive authorization through Google Identity [AuthorizationClient].
 * Access tokens stay in memory and in the Play Services cache. Nothing is logged.
 *
 * Signing out and revoking start a new [epoch] at once, without waiting for a running request. Every request keeps
 * the epoch it started in, and [during] drops whatever it brings back after that epoch ended.
 */
@Stable
internal class DriveAuth(
    context: Context,
    /** Keys of the encrypted test store. They go with the session, when the person ends it or revokes the access. */
    private val keys: SyncKeyRing? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val revoker: DriveGrantRevoker? = null,
    private val operationTimeoutMillis: Long = STAGE1_OPERATION_TIMEOUT_MS,
    private val clientId: String? = configuredClientId(BuildConfig.DRIVE_OAUTH_CLIENT_ID),
    private val sessions: DriveSessionStore = DriveSessionStore(context.applicationContext),
    client: () -> AuthorizationClient = { Identity.getAuthorizationClient(context.applicationContext) },
    checkAccount: ((clientId: String, token: String) -> String)? = null,
) {
    private val client by lazy(client)
    private val worker = dispatcher.limitedParallelism(1)
    private val mutex = Mutex()
    private val mutable = MutableStateFlow(DriveAuthState(available = clientId != null))
    val state: StateFlow<DriveAuthState> = mutable.asStateFlow()
    private val http = DriveHttpSession()
    private val checkAccount = checkAccount ?: http::checkAccount

    private val epoch = AtomicInteger()

    /** Guards the session fields, [mutable] and [sessions]. Held only for memory and one small file, never for a request. */
    private val gate = Any()

    @Volatile private var accessToken: String? = null

    @Volatile private var account: String? = null
    private var owner: Account? = null
    private var retry: RevokeTarget? = null
    private val unconfirmed = mutableSetOf<String>()

    /** The person ended the session in this process, so a file that could not be removed is ignored. */
    private var forgotten = false

    /** Google offered another account than the remembered one, so the next sign-in lets the person choose. */
    private var chooseAccount = false

    /** The one consent request that may still answer. A new process reads it from [sessions], if this one knows none. */
    private var consent: String? = null
    private var consentKnown = false

    /**
     * Brings back the session of an earlier run without any screen, and only for the same verified account.
     * Every failure keeps the account remembered. Does nothing when there is no session to restore.
     */
    suspend fun restore() {
        val started = epoch.get()
        withContext(worker) {
            mutex.withLock {
                val saved = during(started) {
                    remembered()?.also {
                        mutable.value = mutable.value.copy(busy = true, status = "restoring", remembered = true, canRetryRestore = false)
                    }
                } ?: return@withLock
                var status = ""
                try {
                    val answer = ask(appDataRequest())
                    status = when (answer) {
                        is DriveAnswer.Consent -> "authorization"
                        is DriveAnswer.Refused -> answer.status
                        is DriveAnswer.Verified -> if (answer.account == saved) "" else OTHER_ACCOUNT
                    }
                    if (answer is DriveAnswer.Verified && status.isEmpty()) accept(started, answer)
                } finally {
                    // A closed window cancels the check. The next one may repeat it.
                    during(started) {
                        if (account == null) {
                            chooseAccount = chooseAccount || status == OTHER_ACCOUNT
                            mutable.value = mutable.value.copy(
                                busy = false,
                                status = status,
                                canRetryRestore = status != "authorization" && status != OTHER_ACCOUNT,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun remembered(): String? = if (clientId == null || account != null || forgotten) null else sessions.load().account

    suspend fun signIn(): DriveSignInStep {
        val started = epoch.get()
        return withContext(worker) {
            mutex.withLock {
                if (clientId == null) return@withLock DriveSignInStep.Failed("unavailable")
                finishing(started) {
                    // A new attempt takes the place of a consent screen that has not answered yet.
                    during(started) { expectConsent(null) }
                    when (val answer = ask(appDataRequest(chooseAccount))) {
                        is DriveAnswer.Verified -> accept(started, answer)

                        is DriveAnswer.Refused -> refused(started, answer.status)

                        is DriveAnswer.Consent -> during(started) {
                            val request = UUID.randomUUID().toString()
                            expectConsent(request)
                            DriveSignInStep.Consent(answer.intentSender, request)
                        } ?: CANCELLED
                    }
                }
            }
        }
    }

    /**
     * Takes the answer of a consent screen once, and only for the [request] that is still expected, also in a new process.
     * Signing out, revoking and a newer sign-in end the request. An answer to an ended one changes nothing.
     */
    suspend fun finishConsent(request: String, data: Intent?): DriveSignInStep {
        val started = epoch.get()
        return withContext(worker) {
            mutex.withLock {
                if (during(started) { takeConsent(request) } != true) return@withLock CANCELLED
                // No data means that the person closed the consent screen. A session restored meanwhile stays.
                if (data == null) return@withLock if (account == null) refused(started, "") else CANCELLED
                finishing(started) {
                    try {
                        when (val answer = check(client.getAuthorizationResultFromIntent(data))) {
                            is DriveAnswer.Verified -> accept(started, answer)
                            is DriveAnswer.Refused -> refused(started, answer.status)
                            is DriveAnswer.Consent -> refused(started, "failed")
                        }
                    } catch (error: ApiException) {
                        refused(started, if (error.statusCode == CommonStatusCodes.CANCELED) "" else error.driveStatus())
                    }
                }
            }
        }
    }

    /** Call under [gate]. */
    private fun takeConsent(request: String): Boolean {
        val expected = if (consentKnown) consent else sessions.load().request
        if (expected != request) return false
        expectConsent(null)
        return true
    }

    /**
     * Call under [gate]. The request before this one must not answer in a later process. If the file cannot say so, it is
     * given up together with the remembered account, and [request] works only in this process.
     */
    private fun expectConsent(request: String?) {
        consent = request
        consentKnown = true
        val saved = sessions.load()
        val next = DriveSaved(saved.account.takeUnless { forgotten }, request)
        // A file that cannot be read looks empty and may still hold a request, so an empty one is always cleared.
        if ((next != saved || next == DriveSaved()) && !sessions.save(next)) sessions.clear()
    }

    /** Takes effect at once, also while a request is running. Runs to the end even when the screen closes. */
    suspend fun signOut() {
        epoch.incrementAndGet()
        withContext(dispatcher + NonCancellable) {
            synchronized(gate) {
                val cleared = forget()
                clearLocal()
                retry = null
                mutable.value = DriveAuthState(
                    available = clientId != null,
                    earlierAccess = unconfirmed.isNotEmpty(),
                    forgetFailed = !cleared,
                )
            }
            keys?.forget()
        }
    }

    /** Runs to the end even when the screen closes: a revocation cannot be taken back, and its result must be kept. */
    suspend fun revokeAccess() {
        epoch.incrementAndGet()
        withContext(dispatcher + NonCancellable) {
            // Forgotten before the request: the process may end while Google answers.
            val (cleared, target) = synchronized(gate) {
                val current = account?.let { RevokeTarget(it, owner, accessToken) } ?: retry
                mutable.value = mutable.value.copy(busy = true, remembered = false, canRetryRestore = false)
                forget() to current
            }
            keys?.forget()
            withContext(worker) {
                mutex.withLock {
                    val outcome = runDriveRevoke(revoker ?: DriveGrantRevoker { playRevoke(target?.token, target?.owner) })
                    synchronized(gate) {
                        clearLocal()
                        // A retry must name the same account again.
                        retry = target.takeIf { outcome.canRetry }
                        target?.let { if (outcome.confirmed) unconfirmed -= it.id else unconfirmed += it.id }
                        mutable.value = DriveAuthState(
                            available = clientId != null,
                            signedIn = outcome.signedIn,
                            status = outcome.status,
                            canRetryRevoke = outcome.canRetry,
                            earlierAccess = unconfirmed.isNotEmpty(),
                            forgetFailed = !cleared,
                        )
                    }
                }
            }
        }
    }

    /** Call under [gate]. */
    private fun forget(): Boolean {
        forgotten = true
        consent = null
        consentKnown = true
        return sessions.clear()
    }

    private suspend fun playRevoke(token: String?, account: Account?): Boolean {
        val request = RevokeAccessRequest.builder().setScopes(listOf(Scope(APP_DATA_SCOPE)))
        if (account != null) request.setAccount(account)
        client.revokeAccess(request.build()).await()
        if (!token.isNullOrBlank()) {
            try {
                client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
            } catch (_: Exception) {
                // The grant is already revoked. A stale cached token does not make that unconfirmed.
            }
        }
        return true
    }

    /** Call under [gate]. */
    private fun clearLocal() {
        accessToken = null
        account = null
        owner = null
    }

    suspend fun roundTrip(coordinator: Stage1DriveCoordinator): String = runThroughOwner { id, acc, tokens, done ->
        val note = "axonory-stage1-${System.currentTimeMillis()}"
        coordinator.roundTripWithTokens(http.httpClient(), id, acc, tokens, note, onResult = done)
    }

    suspend fun leaveTestNote(coordinator: Stage1DriveCoordinator): String = runThroughOwner { id, acc, tokens, done ->
        val now = System.currentTimeMillis()
        coordinator.leaveTestNoteWithTokens(http.httpClient(), id, acc, tokens, "android", now, onResult = done)
    }

    suspend fun readOtherTestNote(coordinator: Stage1DriveCoordinator): String = runThroughOwner { id, acc, tokens, done ->
        coordinator.readOtherTestNoteWithTokens(http.httpClient(), id, acc, tokens, "android", onResult = done)
    }

    suspend fun deleteTestNotes(coordinator: Stage1DriveCoordinator): String = runThroughOwner { id, acc, tokens, done ->
        coordinator.deleteTestNotesWithTokens(http.httpClient(), id, acc, tokens, onResult = done)
    }

    /** One operation on the encrypted test store. */
    suspend fun encrypted(start: (access: Stage2Access, done: (String) -> Unit) -> Stage1OperationHandle): String =
        runThroughOwner { id, acc, tokens, done ->
            start(Stage2Access.through(http.httpClient(), id, acc, tokens, defaultDriveWait()), done)
        }

    /** Only on this device. It works without a session, because the key outlives one that was not ended. */
    suspend fun forgetKeys() {
        val started = epoch.get()
        withContext(worker) {
            mutex.withLock {
                keys?.forget()
                during(started) { mutable.value = mutable.value.copy(status = "key_forgotten") }
            }
        }
    }

    private suspend fun runThroughOwner(start: DriveOperation): String {
        val started = epoch.get()
        return withContext(worker) { mutex.withLock { runThroughOwner(started, start) } }
    }

    private suspend fun runThroughOwner(started: Int, start: DriveOperation): String {
        val acc = during(started) { account?.also { mutable.value = mutable.value.copy(busy = true, status = "") } }
        if (clientId.isNullOrBlank() || acc.isNullOrBlank()) {
            finish(started, "signed_out")
            return "signed_out"
        }
        val activeHandle = AtomicReference<Stage1OperationHandle?>()
        val status = try {
            withTimeoutOrNull(operationTimeoutMillis) {
                withContext(Dispatchers.Main.immediate) {
                    suspendCancellableCoroutine { continuation ->
                        val handle = start.start(clientId, acc, tokens(started)) { result ->
                            if (continuation.isActive) continuation.resume(result)
                        }
                        activeHandle.set(handle)
                    }
                }
            } ?: run {
                activeHandle.get()?.timeout()
                "failed"
            }
        } catch (error: CancellationException) {
            activeHandle.get()?.timeout()
            finish(started, "cancelled")
            throw error
        } catch (_: Exception) {
            activeHandle.get()?.timeout()
            "failed"
        }
        finish(started, status)
        return status
    }

    private fun finish(started: Int, status: String) {
        during(started) {
            mutable.value = mutable.value.finished(status)
            if (!mutable.value.signedIn) clearLocal()
        }
    }

    /** Runs [change] unless the person ended the session after [started]. Null means that nothing was done. */
    private inline fun <T> during(started: Int, change: () -> T): T? = synchronized(gate) {
        if (epoch.get() == started) change() else null
    }

    /** Reports a failed sign-in and always ends the busy state. Cancellation is not a failure. */
    private inline fun finishing(started: Int, step: () -> DriveSignInStep): DriveSignInStep {
        during(started) { mutable.value = mutable.value.copy(busy = true, status = "") } ?: return CANCELLED
        return try {
            step()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            refused(started, "failed")
        } finally {
            during(started) { mutable.value = mutable.value.copy(busy = false) }
        }
    }

    private fun refused(started: Int, status: String): DriveSignInStep {
        during(started) {
            clearLocal()
            mutable.value = mutable.value.copy(signedIn = false, status = status)
        }
        return DriveSignInStep.Failed(status)
    }

    private fun accept(started: Int, answer: DriveAnswer.Verified): DriveSignInStep = during(started) {
        accessToken = answer.token
        account = answer.account
        owner = answer.owner
        forgotten = false
        chooseAccount = false
        // Without the file the session still works, it only ends with the process.
        val saved = sessions.load()
        if (saved.account != answer.account && !sessions.save(saved.copy(account = answer.account))) sessions.clear()
        // Revoking this session covers an earlier attempt for the same account. Another account stays unconfirmed.
        retry = null
        unconfirmed -= answer.account
        mutable.value = DriveAuthState(available = true, signedIn = true, earlierAccess = unconfirmed.isNotEmpty())
        DriveSignInStep.Done
    } ?: CANCELLED

    /** Shows nothing. Play Services may still cache a token that Google refuses, so that one is replaced once. */
    private suspend fun ask(request: AuthorizationRequest): DriveAnswer = try {
        val first = authorize(request)
        val token = first?.accessToken
        val answer = check(first)
        if (answer is DriveAnswer.Refused && answer.status == "authorization" && token != null) {
            withTimeoutOrNull(PLAY_TIMEOUT_MS) { client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await() }
            check(authorize(request))
        } else {
            answer
        }
    } catch (e: CancellationException) {
        throw e
    } catch (error: ApiException) {
        DriveAnswer.Refused(error.driveStatus())
    } catch (_: Exception) {
        DriveAnswer.Refused("failed")
    }

    /** Null when Play Services does not answer in time. */
    private suspend fun authorize(request: AuthorizationRequest): AuthorizationResult? =
        withTimeoutOrNull(PLAY_TIMEOUT_MS) { client.authorize(request).await() }

    private fun check(result: AuthorizationResult?): DriveAnswer {
        if (result == null) return DriveAnswer.Refused(OFFLINE)
        if (result.hasResolution()) {
            return result.pendingIntent?.let { DriveAnswer.Consent(it.intentSender) } ?: DriveAnswer.Refused("failed")
        }
        val token = result.accessToken
        if (token.isNullOrBlank() || clientId == null) return DriveAnswer.Refused("failed")
        val check = checkAccount(clientId, token)
        if (!check.startsWith(DRIVE_ACCOUNT_PREFIX)) return DriveAnswer.Refused(check)
        return DriveAnswer.Verified(token, check.removePrefix(DRIVE_ACCOUNT_PREFIX), result.owner())
    }

    /** Tokens for one operation. After the session ends they stop, instead of quietly asking Play Services for another. */
    internal fun tokens(started: Int = epoch.get()) = DriveAccessTokenSource { refresh -> token(started, refresh) }

    /** Null means that Google wants the person to sign in again. Any other failure is thrown as transient. */
    private fun token(started: Int, refresh: Boolean): String? {
        if (clientId == null || epoch.get() != started) return null
        if (refresh) {
            accessToken?.let { current ->
                try {
                    Tasks.await(client.clearToken(ClearTokenRequest.builder().setToken(current).build()))
                } catch (_: Exception) {
                    // The next authorize() call still asks Play Services for a fresh token.
                }
            }
            during(started) { accessToken = null }
        }
        during(started) { accessToken }?.let { return it }
        val result = try {
            Tasks.await(client.authorize(appDataRequest()))
        } catch (_: Exception) {
            throw TransportException(SyncFailure.TRANSIENT)
        }
        if (result.hasResolution()) return null
        return result.accessToken?.let { token ->
            during(started) {
                accessToken = token
                token
            }
        }
    }
}

private const val STAGE1_OPERATION_TIMEOUT_MS = 180_000L
private const val PLAY_TIMEOUT_MS = 30_000L
private const val OFFLINE = "TRANSIENT"
private const val OTHER_ACCOUNT = "other_account"
private val CANCELLED = DriveSignInStep.Failed("")

private class RevokeTarget(val id: String, val owner: Account?, val token: String?)

/**
 * A lost grant ends the local session, because only a signed-out screen offers to sign in again. The person did not
 * sign out, so the account stays remembered.
 */
internal fun DriveAuthState.finished(status: String): DriveAuthState = copy(
    signedIn = signedIn && status != "authorization" && status != "signed_out",
    busy = false,
    status = if (status == "cancelled") "" else status,
    remembered = remembered || (signedIn && (status == "authorization" || status == "signed_out")),
)

private fun ApiException.driveStatus(): String = when (statusCode) {
    CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT -> OFFLINE
    CommonStatusCodes.SIGN_IN_REQUIRED, CommonStatusCodes.INVALID_ACCOUNT, CommonStatusCodes.RESOLUTION_REQUIRED -> "authorization"
    else -> "failed"
}

private fun appDataRequest(chooseAccount: Boolean = false): AuthorizationRequest = AuthorizationRequest.builder()
    .setRequestedScopes(listOf(Scope(APP_DATA_SCOPE)))
    .apply { if (chooseAccount) setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT) }
    .build()

/** The account to revoke later. Play Services offers it only through the deprecated type, and may leave it out. */
@Suppress("DEPRECATION")
private fun AuthorizationResult.owner(): Account? = toGoogleSignInAccount()?.account

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    // The coroutine has its own dispatcher, so the answer need not pass through the main thread.
    val direct = Executor { it.run() }
    addOnSuccessListener(direct) { value -> continuation.resume(value) }
    addOnFailureListener(direct) { error -> continuation.resumeWithException(error) }
    addOnCanceledListener(direct) { continuation.resumeWithException(IllegalStateException("Play Services cancelled the task")) }
}
