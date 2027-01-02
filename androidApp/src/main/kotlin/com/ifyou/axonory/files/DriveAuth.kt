package com.ifyou.axonory.files

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Stable
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.ifyou.axonory.BuildConfig
import com.ifyou.axonory.drive.APP_DATA_SCOPE
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveHttpSession
import com.ifyou.axonory.drive.configuredClientId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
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
    private val tokens = DriveAccessTokenSource { refresh -> token(refresh) }

    suspend fun signIn(): DriveSignInStep = withContext(worker) {
        mutex.withLock {
            if (clientId == null) return@withLock DriveSignInStep.Failed("unavailable")
            mutable.value = mutable.value.copy(busy = true, status = "")
            try {
                when (val step = authorize(interactive = true)) {
                    is DriveSignInStep.Consent -> step

                    is DriveSignInStep.Failed -> {
                        mutable.value = DriveAuthState(available = true, status = step.reason)
                        step
                    }

                    DriveSignInStep.Done -> {
                        mutable.value = DriveAuthState(available = true, signedIn = true)
                        DriveSignInStep.Done
                    }
                }
            } catch (_: Exception) {
                mutable.value = DriveAuthState(available = true, status = "failed")
                DriveSignInStep.Failed("failed")
            } finally {
                if (mutable.value.busy && mutable.value.status != "") {
                    mutable.value = mutable.value.copy(busy = false)
                } else if (mutable.value.busy) {
                    mutable.value = mutable.value.copy(busy = false)
                }
            }
        }
    }

    suspend fun finishConsent(data: Intent?): DriveSignInStep = withContext(worker) {
        mutex.withLock {
            mutable.value = mutable.value.copy(busy = true)
            try {
                val result = Identity.getAuthorizationClient(app).getAuthorizationResultFromIntent(data)
                accept(result.accessToken)
            } catch (_: Exception) {
                mutable.value = DriveAuthState(available = clientId != null, status = "failed")
                DriveSignInStep.Failed("failed")
            } finally {
                mutable.value = mutable.value.copy(busy = false)
            }
        }
    }

    suspend fun signOut(): Unit = withContext(worker) {
        mutex.withLock {
            mutable.value = mutable.value.copy(busy = true)
            clearLocal()
            mutable.value = DriveAuthState(available = clientId != null)
        }
    }

    suspend fun revokeAccess(): Unit = withContext(worker) {
        mutex.withLock {
            mutable.value = mutable.value.copy(busy = true)
            val token = accessToken
            val outcome = runDriveRevoke(revoker ?: DriveGrantRevoker { playRevoke(token) })
            clearLocal()
            mutable.value = DriveAuthState(
                available = clientId != null,
                signedIn = outcome.signedIn,
                status = outcome.status,
                canRetryRevoke = outcome.canRetry,
            )
        }
    }

    private suspend fun playRevoke(token: String?): Boolean {
        Identity.getAuthorizationClient(app).revokeAccess(RevokeAccessRequest.builder().build()).await()
        if (!token.isNullOrBlank()) {
            Identity.getAuthorizationClient(app)
                .clearToken(ClearTokenRequest.builder().setToken(token).build())
                .await()
        }
        return true
    }

    private fun clearLocal() {
        accessToken = null
        account = null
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
            try {
                if (account.isNullOrBlank()) {
                    mutable.value = mutable.value.copy(status = "signed_out")
                    return@withLock "signed_out"
                }
                val status = block()
                mutable.value = mutable.value.copy(signedIn = account != null, status = status)
                status
            } catch (_: Exception) {
                mutable.value = mutable.value.copy(status = "failed")
                "failed"
            } finally {
                mutable.value = mutable.value.copy(busy = false)
            }
        }
    }

    private suspend fun authorize(interactive: Boolean): DriveSignInStep {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(APP_DATA_SCOPE)))
            .build()
        val result = Identity.getAuthorizationClient(app).authorize(request).await()
        val pending = result.pendingIntent
        return when {
            result.hasResolution() && pending != null && interactive -> DriveSignInStep.Consent(pending.intentSender)
            result.hasResolution() -> DriveSignInStep.Failed("authorization")
            else -> accept(result.accessToken)
        }
    }

    private fun accept(token: String?): DriveSignInStep {
        if (token.isNullOrBlank() || clientId == null) {
            mutable.value = DriveAuthState(available = clientId != null, status = "failed")
            return DriveSignInStep.Failed("failed")
        }
        accessToken = token
        account = http.account(clientId, token)
        return if (account.isNullOrBlank()) {
            accessToken = null
            mutable.value = DriveAuthState(available = true, status = "failed")
            DriveSignInStep.Failed("failed")
        } else {
            mutable.value = DriveAuthState(available = true, signedIn = true)
            DriveSignInStep.Done
        }
    }

    private fun token(refresh: Boolean): String? {
        if (clientId == null) return null
        if (refresh) {
            accessToken?.let { current ->
                try {
                    Tasks.await(
                        Identity.getAuthorizationClient(app)
                            .clearToken(ClearTokenRequest.builder().setToken(current).build()),
                    )
                } catch (_: Exception) {
                    // The next authorize() call still asks Play Services for a fresh token.
                }
            }
            accessToken = null
        }
        accessToken?.let { return it }
        return try {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(APP_DATA_SCOPE)))
                .build()
            val result = Tasks.await(Identity.getAuthorizationClient(app).authorize(request))
            if (result.hasResolution()) return null
            result.accessToken?.also { accessToken = it }
        } catch (_: Exception) {
            null
        }
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { value -> continuation.resume(value) }
    addOnFailureListener { error -> continuation.resumeWithException(error) }
}
