package com.ifyou.axonory.drive

import kotlinx.serialization.json.JsonObject

fun interface DriveAccessTokenSource {
    /** Return a current access token, refreshing when asked. Never log the token. */
    fun accessToken(refresh: Boolean): String?
}

/**
 * Turns a platform access token into a [DriveGrant] after checking scope, audience and the
 * stable Drive permission ID. Null means that Google or the platform rejected the grant. A failure
 * to ask throws [com.ifyou.axonory.sync.TransportException] instead, because losing the network is
 * not a lost authorization. Retry policy stays in [DriveSession].
 *
 * One token always belongs to one account and scope, so a verified token is not inspected again.
 */
class DriveTokenAuthorization(
    private val project: String,
    private val clientId: String,
    private val tokens: DriveAccessTokenSource,
    private val http: DriveHttp,
) : DriveAuthorization {
    private var verified: DriveGrant? = null

    override fun grant(refresh: Boolean): DriveGrant? {
        val token = token(refresh) ?: return null
        verified?.takeIf { !refresh && it.token == token }?.let { return it }
        verified = null
        val grant = inspect(token) ?: if (refresh) null else token(true)?.let(::inspect)
        verified = grant
        return grant
    }

    private fun token(refresh: Boolean): String? = tokens.accessToken(refresh)?.takeIf { it.isNotBlank() }

    private fun inspect(token: String): DriveGrant? {
        val info = ask(DriveRequest(GOOGLE_TOKENINFO_ENDPOINT, emptyMap()), token) ?: return null
        if (!grantedScopeIsAppDataOnly(info.optionalString("scope"))) return null
        val audience = info.optionalString("aud") ?: info.optionalString("azp")
        if (audience != null && audience != clientId) return null
        val about = ask(DriveRequest(DRIVE_ABOUT_ENDPOINT, mapOf("fields" to "user(permissionId)")), token) ?: return null
        val account = (about["user"] as? JsonObject)?.optionalString("permissionId") ?: return null
        return DriveGrant(project, account, APP_DATA_SCOPE, token)
    }

    /** Null only when Google rejects the token itself. */
    private fun ask(request: DriveRequest, token: String): JsonObject? {
        val response = http.execute(request, token, MAX_METADATA_BYTES)
        return when (response?.status) {
            200 -> parseJsonObject(response.body.decodeToString()) ?: invalid()
            400, 401 -> null
            else -> fail(classifyDriveFailure(response))
        }
    }
}
