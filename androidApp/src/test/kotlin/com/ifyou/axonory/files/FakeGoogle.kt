package com.ifyou.axonory.files

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.google.android.gms.auth.api.identity.AuthorizationClient
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.ifyou.axonory.SyncKeyRing
import kotlinx.coroutines.CoroutineDispatcher
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.lang.reflect.Proxy

/** Play Services and the Drive account check as one script. Each [process] is a new run of the app over the same [file]. */
internal class FakeGoogle(private val file: File, var marker: File = File(file.path + "-signed-out")) {
    private val context: Context = RuntimeEnvironment.getApplication()
    val requests = mutableListOf<AuthorizationRequest>()
    val cleared = mutableListOf<String>()
    var authorize: () -> Task<AuthorizationResult> = { granted("token-a") }
    var consentResult: () -> AuthorizationResult = { error("no consent expected") }
    var check: (token: String) -> String = { token -> "account:" + token.removePrefix("token-") }

    private val client = Proxy.newProxyInstance(
        AuthorizationClient::class.java.classLoader,
        arrayOf(AuthorizationClient::class.java),
    ) { _, method, args ->
        when (method.name) {
            "authorize" -> {
                requests += args[0] as AuthorizationRequest
                authorize()
            }

            "clearToken" -> {
                cleared += (args[0] as ClearTokenRequest).token
                Tasks.forResult<Void>(null)
            }

            "getAuthorizationResultFromIntent" -> consentResult()

            else -> error("unexpected ${method.name}")
        }
    } as AuthorizationClient

    fun process(dispatcher: CoroutineDispatcher, revoker: DriveGrantRevoker? = null, keys: SyncKeyRing? = null) = DriveAuth(
        context,
        keys,
        dispatcher,
        revoker,
        clientId = "client",
        sessions = DriveSessionStore(file, marker),
        client = { client },
        checkAccount = { _, token -> check(token) },
    )

    fun result(token: String): AuthorizationResult = AuthorizationResult(null, token, null, emptyList(), null, null, Bundle.EMPTY)

    fun granted(token: String): Task<AuthorizationResult> = Tasks.forResult(result(token))

    fun needsConsent(): Task<AuthorizationResult> {
        val intent = PendingIntent.getActivity(context, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        return Tasks.forResult(AuthorizationResult(null, null, null, emptyList(), null, intent, Bundle.EMPTY))
    }

    fun offline(): Task<AuthorizationResult> = failed(CommonStatusCodes.NETWORK_ERROR)

    fun failed(code: Int): Task<AuthorizationResult> = Tasks.forException(ApiException(Status(code)))
}
