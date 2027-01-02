package com.ifyou.axonory.files

import android.accounts.Account
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Stable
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
import com.ifyou.axonory.drive.APP_DATA_SCOPE
import com.ifyou.axonory.drive.DRIVE_ACCOUNT_PREFIX
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveHttpSession
import com.ifyou.axonory.drive.configuredClientId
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
)

internal sealed interface DriveSignInStep {
    data object Done : DriveSignInStep

    data class Consent(val intentSender: android.content.IntentSender) : DriveSignInStep

    data class Failed(val reason: String) : DriveSignInStep
}

/**
 * Android Drive authorization through Google Identity [AuthorizationClient].
 * Access tokens stay in memory and in the Play Services cache. Nothing is logged.
 */
@Stable
internal class DriveAuth(
    context: Context,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val revoker: DriveGrantRevoker? = null,
) {
    private val app = context.applicationContext
    private val worker = dispatcher.limitedParallelism(1)
    private val mutex = Mutex()
    private val clientId = configuredClientId(BuildConfig.DRIVE_OAUTH_CLIENT_ID)
    private val mutable = MutableStateFlow(DriveAuthState(available = clientId != null))
    val state: StateFlow<DriveAuthState> = mutable.asStateFlow()
    private val http = DriveHttpSession()
    private var accessToken: String? = null
    private var account: String? = null
    private var owner: Account? = null
    private var retry: RevokeTarget? = null
    private val unconfirmed = mutableSetOf<String>()
    private val tokens = DriveAccessTokenSource { refresh -> token(refresh) }

    suspend fun signIn(): DriveSignInStep = withContext(worker) {
        mutex.withLock {
            if (clientId == null) return@withLock DriveSignInStep.Failed("unavailable")
            mutable.value = mutable.value.copy(busy = true, status = "")
            finishing {
                val result = Identity.getAuthorizationClient(app).authorize(appDataRequest()).await()
                val pending = result.pendingIntent
                when {
                    !result.hasResolution() -> accept(result)
                    pending != null -> DriveSignInStep.Consent(pending.intentSender)
                    else -> refused("failed")
                }
            }
        }
    }

    suspend fun finishConsent(data: Intent?): DriveSignInStep = withContext(worker) {
        mutex.withLock {
            mutable.value = mutable.value.copy(busy = true, status = "")
            finishing {
                // No data means that the person closed the consent screen.
                if (data == null) return@finishing refused("")
                try {
                    accept(Identity.getAuthorizationClient(app).getAuthorizationResultFromIntent(data))
                } catch (error: ApiException) {
                    refused(if (error.statusCode == CommonStatusCodes.CANCELED) "" else "failed")
                }
            }
        }
    }

    suspend fun signOut(): Unit = withContext(worker) {
        mutex.withLock {
            clearLocal()
            retry = null
            mutable.value = DriveAuthState(available = clientId != null, earlierAccess = unconfirmed.isNotEmpty())
        }
    }

    /** Runs to the end even when the screen closes: a revocation cannot be taken back, and its result must be kept. */
    suspend fun revokeAccess(): Unit = withContext(worker + NonCancellable) {
        mutex.withLock {
            mutable.value = mutable.value.copy(busy = true)
            val target = account?.let { RevokeTarget(it, owner, accessToken) } ?: retry
            val outcome = runDriveRevoke(revoker ?: DriveGrantRevoker { playRevoke(target?.token, target?.owner) })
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
            )
        }
    }

    private suspend fun playRevoke(token: String?, account: Account?): Boolean {
        val client = Identity.getAuthorizationClient(app)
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

    private fun clearLocal() {
        accessToken = null
        account = null
        owner = null
    }

    suspend fun roundTrip(): String = runSignedIn {
        val note = "axonory-stage1-${System.currentTimeMillis()}"
        http.roundTrip(clientId.orEmpty(), account.orEmpty(), tokens, note)
    }

    suspend fun leaveTestNote(): String = runSignedIn {
        http.leave(clientId.orEmpty(), account.orEmpty(), tokens, "android", System.currentTimeMillis())
    }

    suspend fun readOtherTestNote(): String = runSignedIn {
        http.readOther(clientId.orEmpty(), account.orEmpty(), tokens, "android")
    }

    suspend fun deleteTestNotes(): String = runSignedIn {
        http.deleteAll(clientId.orEmpty(), account.orEmpty(), tokens)
    }

    private suspend fun runSignedIn(block: () -> String): String = withContext(worker) {
        mutex.withLock {
            mutable.value = mutable.value.copy(busy = true, status = "")
            val status = try {
                if (account.isNullOrBlank()) "signed_out" else block()
            } catch (_: Exception) {
                "failed"
            }
            mutable.value = mutable.value.finished(status)
            if (!mutable.value.signedIn) clearLocal()
            status
        }
    }

    /** Reports a failed sign-in and always ends the busy state. Cancellation is not a failure. */
    private inline fun finishing(step: () -> DriveSignInStep): DriveSignInStep = try {
        step()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        refused("failed")
    } finally {
        mutable.value = mutable.value.copy(busy = false)
    }

    private fun refused(status: String): DriveSignInStep {
        clearLocal()
        mutable.value = mutable.value.copy(signedIn = false, status = status)
        return DriveSignInStep.Failed(status)
    }

    private fun accept(result: AuthorizationResult): DriveSignInStep {
        val token = result.accessToken
        if (token.isNullOrBlank() || clientId == null) return refused("failed")
        val check = http.checkAccount(clientId, token)
        if (!check.startsWith(DRIVE_ACCOUNT_PREFIX)) return refused(check)
        val verified = check.removePrefix(DRIVE_ACCOUNT_PREFIX)
        accessToken = token
        account = verified
        owner = result.owner()
        // Revoking this session covers an earlier attempt for the same account. Another account stays unconfirmed.
        retry = null
        unconfirmed -= verified
        mutable.value = DriveAuthState(available = true, signedIn = true, busy = true, earlierAccess = unconfirmed.isNotEmpty())
        return DriveSignInStep.Done
    }

    /** Null means that Google wants the person to sign in again. Any other failure is thrown as transient. */
    private fun token(refresh: Boolean): String? {
        if (clientId == null) return null
        val client = Identity.getAuthorizationClient(app)
        if (refresh) {
            accessToken?.let { current ->
                try {
                    Tasks.await(client.clearToken(ClearTokenRequest.builder().setToken(current).build()))
                } catch (_: Exception) {
                    // The next authorize() call still asks Play Services for a fresh token.
                }
            }
            accessToken = null
        }
        accessToken?.let { return it }
        val result = try {
            Tasks.await(client.authorize(appDataRequest()))
        } catch (_: Exception) {
            throw TransportException(SyncFailure.TRANSIENT)
        }
        if (result.hasResolution()) return null
        return result.accessToken?.also { accessToken = it }
    }
}

private class RevokeTarget(val id: String, val owner: Account?, val token: String?)

/** A lost grant ends the local session, because only a signed-out screen offers to sign in again. */
internal fun DriveAuthState.finished(status: String): DriveAuthState =
    copy(signedIn = signedIn && status != "authorization" && status != "signed_out", busy = false, status = status)

private fun appDataRequest(): AuthorizationRequest = AuthorizationRequest.builder()
    .setRequestedScopes(listOf(Scope(APP_DATA_SCOPE)))
    .build()

/** The account to revoke later. Play Services offers it only through the deprecated type, and may leave it out. */
@Suppress("DEPRECATION")
private fun AuthorizationResult.owner(): Account? = toGoogleSignInAccount()?.account

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { value -> continuation.resume(value) }
    addOnFailureListener { error -> continuation.resumeWithException(error) }
    addOnCanceledListener { continuation.resumeWithException(IllegalStateException("Play Services cancelled the task")) }
}
