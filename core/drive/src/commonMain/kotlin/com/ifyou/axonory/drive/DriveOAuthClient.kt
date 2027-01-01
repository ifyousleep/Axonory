package com.ifyou.axonory.drive

/** Token exchange, refresh and revoke over the bounded OAuth HTTP client. Never logs tokens. */
class DriveOAuthClient(
    private val http: KtorOAuthHttp = KtorOAuthHttp(),
    private val tokenEndpoint: String = GOOGLE_TOKEN_ENDPOINT,
    private val revokeEndpoint: String = GOOGLE_REVOKE_ENDPOINT,
) : AutoCloseable {
    fun exchange(clientId: String, code: String, verifier: String, redirectUri: String): String =
        post(tokenEndpoint, tokenExchangeForm(clientId, code, verifier, redirectUri))

    fun refresh(clientId: String, refreshToken: String): String = post(tokenEndpoint, tokenRefreshForm(clientId, refreshToken))

    fun revoke(token: String): Boolean {
        val response = http.postForm(revokeEndpoint, tokenRevokeForm(token)) ?: return false
        return response.status in 200..299
    }

    private fun post(url: String, form: String): String = http.postForm(url, form)?.body?.decodeToString().orEmpty()

    override fun close() {
        http.close()
    }
}
