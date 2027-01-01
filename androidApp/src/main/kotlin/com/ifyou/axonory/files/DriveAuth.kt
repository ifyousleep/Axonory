package com.ifyou.axonory.files

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Stable
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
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
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class DriveAuthState(
    val available: Boolean,
    val signedIn: Boolean = false,
    val busy: Boolean = false,
    val status: String = "",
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
internal class DriveAuth(context: Context, private val dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val app = context.applicationContext
    private val clientId = configuredClientId(BuildConfig.DRIVE_OAUTH_CLIENT_ID)
    private val mutable = MutableStateFlow(DriveAuthState(available = clientId != null))
    val state: StateFlow<DriveAuthState> = mutable.asStateFlow()
    private val http = DriveHttpSession()
    private var accessToken: String? = null
    private var account: String? = null
    private val tokens = DriveAccessTokenSource { refresh -> token(refresh) }

    suspend fun signIn(): DriveSignInStep = withContext(dispatcher) {
        if (clientId == null) return@withContext DriveSignInStep.Failed("unavailable")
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
        }
    }

    suspend fun finishConsent(data: Intent?): DriveSignInStep = withContext(dispatcher) {
        mutable.value = mutable.value.copy(busy = true)
        try {
            val result = Identity.getAuthorizationClient(app).getAuthorizationResultFromIntent(data)
            accept(result.accessToken)
        } catch (_: ApiException) {
            mutable.value = DriveAuthState(available = true, status = "failed")
            DriveSignInStep.Failed("failed")
        }
    }

    suspend fun signOut() = withContext(dispatcher) {
        mutable.value = mutable.value.copy(busy = true)
        accessToken = null
        account = null
        try {
            Identity.getAuthorizationClient(app).revokeAccess(RevokeAccessRequest.builder().build()).await()
        } catch (_: Exception) {
            // Local state is cleared even if Play Services cannot revoke.
        }
        mutable.value = DriveAuthState(available = clientId != null)
    }

    suspend fun roundTrip(): String = withContext(dispatcher) {
        mutable.value = mutable.value.copy(busy = true, status = "")
        val currentAccount = account
        if (currentAccount.isNullOrBlank()) {
            mutable.value = mutable.value.copy(busy = false, status = "signed_out")
            return@withContext "signed_out"
        }
        val note = "axonory-stage1-${System.currentTimeMillis()}"
        val status = http.roundTrip(clientId.orEmpty(), currentAccount, tokens, note)
        mutable.value = mutable.value.copy(busy = false, signedIn = account != null, status = status)
        status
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
                    Identity.getAuthorizationClient(app)
                        .clearToken(ClearTokenRequest.builder().setToken(current).build())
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
            val result = com.google.android.gms.tasks.Tasks.await(
                Identity.getAuthorizationClient(app).authorize(request),
            )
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
