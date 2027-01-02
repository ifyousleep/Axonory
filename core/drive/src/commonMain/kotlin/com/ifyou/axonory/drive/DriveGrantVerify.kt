package com.ifyou.axonory.drive

import kotlinx.serialization.json.JsonObject

fun interface DriveAccessTokenSource {
    /** Return a current access token, refreshing when asked. Never log the token. */
    fun accessToken(refresh: Boolean): String?
}

/**
 * Turns a platform access token into a [DriveGrant] after checking scope, audience and the
 * stable Drive permission ID. Retry policy stays in [DriveSession].
 */
class DriveTokenAuthorization(
    private val project: String,
    private val clientId: String,
    private val tokens: DriveAccessTokenSource,
    private val http: DriveHttp,
) : DriveAuthorization {
    override fun grant(refresh: Boolean): DriveGrant? {
        val first = inspect(tokens.accessToken(refresh)?.takeIf { it.isNotBlank() } ?: return null)
        if (first != null) return first
        if (refresh) return null
        return inspect(tokens.accessToken(true)?.takeIf { it.isNotBlank() } ?: return null)
    }

    private fun inspect(token: String): DriveGrant? {
        val info = http.execute(DriveRequest(GOOGLE_TOKENINFO_ENDPOINT, emptyMap()), token, MAX_METADATA_BYTES) ?: return null
        if (info.status != 200) return null
        val tokenInfo = parseJsonObject(info.body.decodeToString()) ?: return null
        if (!grantedScopeIsAppDataOnly(tokenInfo.optionalString("scope"))) return null
        val audience = tokenInfo.optionalString("aud") ?: tokenInfo.optionalString("azp")
        if (audience != null && audience != clientId) return null
        val about = http.execute(
            DriveRequest(DRIVE_ABOUT_ENDPOINT, mapOf("fields" to "user(permissionId)")),
            token,
            MAX_METADATA_BYTES,
        ) ?: return null
        if (about.status != 200) return null
        val user = parseJsonObject(about.body.decodeToString())?.get("user") as? JsonObject ?: return null
        val account = user.optionalString("permissionId") ?: return null
        return DriveGrant(project, account, APP_DATA_SCOPE, token)
    }
}
