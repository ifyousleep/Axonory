package com.ifyou.axonory.drive

import com.ifyou.axonory.sync.SyncDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

const val GOOGLE_AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
const val GOOGLE_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
const val GOOGLE_REVOKE_ENDPOINT = "https://oauth2.googleapis.com/revoke"
const val GOOGLE_TOKENINFO_ENDPOINT = "https://oauth2.googleapis.com/tokeninfo"
const val DRIVE_ABOUT_ENDPOINT = "https://www.googleapis.com/drive/v3/about"
const val AXONORY_GOOGLE_PROJECT = "763644984812"
const val MACOS_OAUTH_REDIRECT_PATH = "/oauth2redirect"
const val DEFAULT_ANDROID_OAUTH_CLIENT_ID =
    "763644984812-a6mrho8q7h0mbdr8gcpip3i2ab9e6ua4.apps.googleusercontent.com"
const val DEFAULT_MACOS_OAUTH_CLIENT_ID =
    "763644984812-0m1ersqnq9tc4mdijmtl64viefsir9c5.apps.googleusercontent.com"

private const val PKCE_VERIFIER_BYTES = 32
private const val OAUTH_STATE_BYTES = 16
private const val CLIENT_ID_SUFFIX = ".apps.googleusercontent.com"
private const val PKCE_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

class DrivePkce(val verifier: String, val challenge: String, val method: String = "S256")

class DriveOAuthTokens(
    val accessToken: String,
    val refreshToken: String?,
    val expiresInSeconds: Long,
    val scope: String?,
    val tokenType: String?,
)

sealed interface DriveOAuthFailure {
    data object InvalidGrant : DriveOAuthFailure

    data class Other(val error: String) : DriveOAuthFailure
}

sealed interface DriveTokenParse {
    data class Ok(val tokens: DriveOAuthTokens) : DriveTokenParse

    data class Failed(val failure: DriveOAuthFailure) : DriveTokenParse
}

sealed interface DriveRedirectParse {
    data class Code(val code: String, val state: String) : DriveRedirectParse

    data class Denied(val error: String, val state: String?) : DriveRedirectParse

    data object Invalid : DriveRedirectParse
}

/** Blank or missing Client IDs make sign-in unavailable. */
fun configuredClientId(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }

fun oauthProperty(fileText: String?, key: String): String? {
    if (fileText == null) return null
    for (line in fileText.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#") || '=' !in trimmed) continue
        if (trimmed.substringBefore("=").trim() == key) {
            return configuredClientId(trimmed.substringAfter("="))
        }
    }
    return null
}

/**
 * Override, then the untracked properties file, then [defaultId].
 * A missing file with no default leaves sign-in unavailable.
 */
fun resolveClientId(override: String?, fileText: String?, key: String, defaultId: String?): String? =
    configuredClientId(override) ?: oauthProperty(fileText, key) ?: configuredClientId(defaultId)

fun reversedClientIdScheme(clientId: String): String? {
    val id = configuredClientId(clientId) ?: return null
    if (!id.endsWith(CLIENT_ID_SUFFIX)) return null
    val prefix = id.removeSuffix(CLIENT_ID_SUFFIX)
    if (prefix.isEmpty() || !prefix.all(::clientIdChar)) return null
    return "com.googleusercontent.apps.$prefix"
}

fun macosRedirectUri(clientId: String): String? = reversedClientIdScheme(clientId)?.let { "$it:$MACOS_OAUTH_REDIRECT_PATH" }

fun generatePkce(randomBytes: (Int) -> ByteArray = ::secureRandomBytes): DrivePkce {
    val verifier = base64Url(randomBytes(PKCE_VERIFIER_BYTES))
    require(verifier.length in 43..128 && verifier.all { it in PKCE_ALPHABET })
    return DrivePkce(verifier, pkceChallengeS256(verifier))
}

fun pkceChallengeS256(verifier: String): String {
    val hex = SyncDigest.of(verifier.encodeToByteArray()).sha256
    val bytes = ByteArray(hex.length / 2) { index ->
        hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
    return base64Url(bytes)
}

fun generateOAuthState(randomBytes: (Int) -> ByteArray = ::secureRandomBytes): String = base64Url(randomBytes(OAUTH_STATE_BYTES))

fun authorizationUrl(clientId: String, redirectUri: String, challenge: String, state: String, scope: String = APP_DATA_SCOPE): String {
    val query = mapOf(
        "client_id" to clientId,
        "redirect_uri" to redirectUri,
        "response_type" to "code",
        "scope" to scope,
        "code_challenge" to challenge,
        "code_challenge_method" to "S256",
        "state" to state,
        "access_type" to "offline",
        "prompt" to "consent",
    )
    return encodeDriveUrl(GOOGLE_AUTH_ENDPOINT, query)
}

fun parseOAuthRedirect(url: String, expectedState: String): DriveRedirectParse {
    val query = redirectQuery(url) ?: return DriveRedirectParse.Invalid
    val state = query["state"]
    val error = query["error"]
    if (error != null) {
        if (state != null && state != expectedState) return DriveRedirectParse.Invalid
        return DriveRedirectParse.Denied(error, state)
    }
    val code = query["code"]?.takeIf { it.isNotBlank() } ?: return DriveRedirectParse.Invalid
    if (state.isNullOrBlank() || state != expectedState) return DriveRedirectParse.Invalid
    return DriveRedirectParse.Code(code, state)
}

fun parseTokenResponse(body: String): DriveTokenParse {
    val json = parseJsonObject(body) ?: return DriveTokenParse.Failed(DriveOAuthFailure.Other("invalid_json"))
    val error = json.optionalString("error")
    if (error != null) {
        return if (error == "invalid_grant") {
            DriveTokenParse.Failed(DriveOAuthFailure.InvalidGrant)
        } else {
            DriveTokenParse.Failed(DriveOAuthFailure.Other(error))
        }
    }
    val access = json.optionalString("access_token") ?: return DriveTokenParse.Failed(DriveOAuthFailure.Other("missing_token"))
    val expires = json.optionalLong("expires_in") ?: 0L
    return DriveTokenParse.Ok(
        DriveOAuthTokens(
            accessToken = access,
            refreshToken = json.optionalString("refresh_token"),
            expiresInSeconds = expires,
            scope = json.optionalString("scope"),
            tokenType = json.optionalString("token_type"),
        ),
    )
}

fun tokenExchangeForm(clientId: String, code: String, verifier: String, redirectUri: String): String = formBody(
    mapOf(
        "client_id" to clientId,
        "code" to code,
        "code_verifier" to verifier,
        "grant_type" to "authorization_code",
        "redirect_uri" to redirectUri,
    ),
)

fun tokenRefreshForm(clientId: String, refreshToken: String): String = formBody(
    mapOf(
        "client_id" to clientId,
        "refresh_token" to refreshToken,
        "grant_type" to "refresh_token",
    ),
)

fun tokenRevokeForm(token: String): String = formBody(mapOf("token" to token))

fun grantedScopeIsAppDataOnly(scope: String?): Boolean {
    val parts = scope.orEmpty().split(' ').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    return parts == setOf(APP_DATA_SCOPE)
}

internal fun parseJsonObject(body: String): JsonObject? = try {
    Json.parseToJsonElement(body) as? JsonObject
} catch (_: IllegalArgumentException) {
    null
}

internal fun JsonObject.optionalString(key: String): String? {
    val value = get(key) as? JsonPrimitive ?: return null
    return value.content.takeIf { value.isString && it.isNotBlank() }
}

internal fun JsonObject.optionalLong(key: String): Long? {
    val value = get(key) as? JsonPrimitive ?: return null
    return value.content.toLongOrNull()
}

private fun clientIdChar(ch: Char): Boolean = ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-'

private fun redirectQuery(url: String): Map<String, String>? {
    val query = url.substringAfter('?', missingDelimiterValue = "")
    if (query.isEmpty()) return emptyMap()
    return query.split('&').associate { pair ->
        val name = decodeQueryComponent(pair.substringBefore('='))
        val value = if ('=' in pair) decodeQueryComponent(pair.substringAfter('=')) else ""
        name to value
    }
}

private fun formBody(fields: Map<String, String>): String = fields.entries.joinToString("&") { (name, value) ->
    "${encodeQueryComponent(name)}=${encodeQueryComponent(value)}"
}

private fun decodeQueryComponent(value: String): String {
    val bytes = ArrayList<Byte>(value.length)
    var index = 0
    while (index < value.length) {
        val char = value[index]
        when {
            char == '+' -> {
                bytes += ' '.code.toByte()
                index++
            }

            char == '%' && index + 2 < value.length -> {
                val hex = value.substring(index + 1, index + 3)
                val decoded = hex.toIntOrNull(16) ?: return value
                bytes += decoded.toByte()
                index += 3
            }

            else -> {
                bytes += char.code.toByte()
                index++
            }
        }
    }
    return bytes.toByteArray().decodeToString()
}

private fun base64Url(bytes: ByteArray): String {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    val out = StringBuilder((bytes.size * 4 + 2) / 3)
    var index = 0
    while (index < bytes.size) {
        val remaining = bytes.size - index
        val b0 = bytes[index].toInt() and 0xff
        val b1 = if (remaining > 1) bytes[index + 1].toInt() and 0xff else 0
        val b2 = if (remaining > 2) bytes[index + 2].toInt() and 0xff else 0
        out.append(alphabet[b0 shr 2])
        out.append(alphabet[((b0 and 0x03) shl 4) or (b1 shr 4)])
        if (remaining > 1) out.append(alphabet[((b1 and 0x0f) shl 2) or (b2 shr 6)])
        if (remaining > 2) out.append(alphabet[b2 and 0x3f])
        index += 3
    }
    return out.toString()
}
