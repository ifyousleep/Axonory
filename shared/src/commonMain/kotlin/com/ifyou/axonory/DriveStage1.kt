package com.ifyou.axonory

import com.ifyou.axonory.drive.AXONORY_GOOGLE_PROJECT
import com.ifyou.axonory.drive.DriveOAuthClient
import com.ifyou.axonory.drive.DriveOAuthFailure
import com.ifyou.axonory.drive.DriveRedirectParse
import com.ifyou.axonory.drive.DriveTokenParse
import com.ifyou.axonory.drive.authorizationUrl
import com.ifyou.axonory.drive.checkDriveAccount
import com.ifyou.axonory.drive.configuredClientId
import com.ifyou.axonory.drive.driveStage1DeleteAll
import com.ifyou.axonory.drive.driveStage1Leave
import com.ifyou.axonory.drive.driveStage1ReadOther
import com.ifyou.axonory.drive.driveStage1RoundTrip
import com.ifyou.axonory.drive.generateOAuthState
import com.ifyou.axonory.drive.generatePkce
import com.ifyou.axonory.drive.macosRedirectUri
import com.ifyou.axonory.drive.parseOAuthRedirect
import com.ifyou.axonory.drive.parseTokenResponse
import com.ifyou.axonory.drive.pkceChallengeS256
import com.ifyou.axonory.drive.statusCode
import com.ifyou.axonory.drive.tokenExchangeForm
import com.ifyou.axonory.drive.tokenRefreshForm

/** Swift-facing Stage 1 helpers. Tokens stay in the platform session and are never logged. */
object DriveStage1 {
    const val PROJECT = AXONORY_GOOGLE_PROJECT

    fun clientIdOrEmpty(raw: String?): String = configuredClientId(raw).orEmpty()

    fun macosRedirect(clientId: String): String = macosRedirectUri(clientId).orEmpty()

    fun pkceVerifier(): String = generatePkce().verifier

    fun pkceChallenge(verifier: String): String = pkceChallengeS256(verifier)

    fun oauthState(): String = generateOAuthState()

    fun authUrl(clientId: String, redirectUri: String, challenge: String, state: String): String =
        authorizationUrl(clientId, redirectUri, challenge, state)

    fun redirectCode(url: String, expectedState: String): String = when (val parsed = parseOAuthRedirect(url, expectedState)) {
        is DriveRedirectParse.Code -> parsed.code
        else -> ""
    }

    fun exchangeForm(clientId: String, code: String, verifier: String, redirectUri: String): String =
        tokenExchangeForm(clientId, code, verifier, redirectUri)

    fun refreshForm(clientId: String, refreshToken: String): String = tokenRefreshForm(clientId, refreshToken)

    fun accessTokenFromJson(body: String): String = when (val parsed = parseTokenResponse(body)) {
        is DriveTokenParse.Ok -> parsed.tokens.accessToken
        else -> ""
    }

    fun expiresInFromJson(body: String): Long = when (val parsed = parseTokenResponse(body)) {
        is DriveTokenParse.Ok -> parsed.tokens.expiresInSeconds
        else -> 0L
    }

    fun refreshTokenFromJson(body: String): String = when (val parsed = parseTokenResponse(body)) {
        is DriveTokenParse.Ok -> parsed.tokens.refreshToken.orEmpty()
        else -> ""
    }

    fun tokenError(body: String): String = when (val parsed = parseTokenResponse(body)) {
        is DriveTokenParse.Failed -> when (val failure = parsed.failure) {
            is DriveOAuthFailure.InvalidGrant -> "invalid_grant"
            is DriveOAuthFailure.Other -> failure.error
        }

        else -> ""
    }

    /** `account:<id>`, `authorization` when Google refuses the grant, or the failure that prevented the check. */
    fun checkAccount(clientId: String, accessToken: String): String = checkDriveAccount(clientId, accessToken)

    fun roundTrip(clientId: String, account: String, accessToken: String, note: String): String =
        driveStage1RoundTrip(clientId, account, accessToken, note)

    fun leaveTestNote(clientId: String, account: String, accessToken: String, platform: String, timestamp: Long): String =
        driveStage1Leave(clientId, account, accessToken, platform, timestamp)

    fun readOtherTestNote(clientId: String, account: String, accessToken: String, platform: String): String =
        driveStage1ReadOther(clientId, account, accessToken, platform)

    fun deleteTestNotes(clientId: String, account: String, accessToken: String): String =
        driveStage1DeleteAll(clientId, account, accessToken)

    fun exchangeToken(clientId: String, code: String, verifier: String, redirectUri: String): String =
        DriveOAuthClient().use { it.exchange(clientId, code, verifier, redirectUri) }

    fun refreshAccess(clientId: String, refreshToken: String): String = DriveOAuthClient().use { it.refresh(clientId, refreshToken) }

    fun revokeAccess(token: String): String = DriveOAuthClient().use { it.revoke(token).statusCode() }
}
