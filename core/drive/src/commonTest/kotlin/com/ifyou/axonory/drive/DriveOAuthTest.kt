package com.ifyou.axonory.drive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DriveOAuthTest {
    @Test fun pkceChallengeMatchesRfc7636AppendixB() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", pkceChallengeS256(verifier))
    }

    @Test fun generatedPkceUsesS256AndDistinctVerifiers() {
        var seed = 1
        val random = { size: Int -> ByteArray(size) { (seed++).toByte() } }
        val first = generatePkce(random)
        val second = generatePkce(random)
        assertEquals("S256", first.method)
        assertEquals(pkceChallengeS256(first.verifier), first.challenge)
        assertTrue(first.verifier.length in 43..128)
        assertNotEquals(first.verifier, second.verifier)
        assertFalse(first.challenge.contains('+') || first.challenge.contains('/') || first.challenge.contains('='))
        val secure = generatePkce()
        assertEquals("S256", secure.method)
        assertTrue(secure.verifier.length in 43..128)
        assertNotEquals(secure.verifier, generatePkce().verifier)
        assertNotEquals(generateOAuthState(), generateOAuthState())
    }

    @Test fun defaultPkceAndStateUseTheSecureGenerator() {
        val first = secureRandomBytes(32)
        val second = secureRandomBytes(32)
        assertEquals(32, first.size)
        assertFalse(first.contentEquals(second))
        assertFalse(first.all { it == 0.toByte() })
        val generated = generatePkce()
        assertEquals(pkceChallengeS256(generated.verifier), generated.challenge)
        assertTrue(generated.verifier.length in 43..128)
    }

    @Test fun reversedClientIdBecomesTheUrlScheme() {
        val clientId = "123-abc.apps.googleusercontent.com"
        assertEquals("com.googleusercontent.apps.123-abc", reversedClientIdScheme(clientId))
        assertEquals("com.googleusercontent.apps.123-abc:/oauth2redirect", macosRedirectUri(clientId))
        assertNull(reversedClientIdScheme("not-a-google-client"))
        assertNull(configuredClientId("  "))
        assertEquals("id.apps.googleusercontent.com", configuredClientId(" id.apps.googleusercontent.com "))
        assertEquals(
            "com.googleusercontent.apps.763644984812-0m1ersqnq9tc4mdijmtl64viefsir9c5",
            reversedClientIdScheme(DEFAULT_MACOS_OAUTH_CLIENT_ID),
        )
    }

    @Test fun missingConfigWithoutDefaultLeavesSignInUnavailable() {
        assertNull(resolveClientId(null, null, "macos.clientId", null))
        assertNull(resolveClientId("  ", "", "macos.clientId", null))
        assertEquals(
            DEFAULT_MACOS_OAUTH_CLIENT_ID,
            resolveClientId(null, null, "macos.clientId", DEFAULT_MACOS_OAUTH_CLIENT_ID),
        )
        assertEquals(
            "override.apps.googleusercontent.com",
            resolveClientId(
                "override.apps.googleusercontent.com",
                "macos.clientId=file.apps.googleusercontent.com",
                "macos.clientId",
                DEFAULT_MACOS_OAUTH_CLIENT_ID,
            ),
        )
        assertEquals(
            "file.apps.googleusercontent.com",
            resolveClientId(null, "macos.clientId=file.apps.googleusercontent.com\n", "macos.clientId", DEFAULT_MACOS_OAUTH_CLIENT_ID),
        )
    }

    @Test fun redirectParsingRequiresMatchingState() {
        val url = "com.googleusercontent.apps.123-abc:/oauth2redirect?code=abc%2Fdef&state=s1"
        val ok = parseOAuthRedirect(url, "s1")
        assertIs<DriveRedirectParse.Code>(ok)
        assertEquals("abc/def", ok.code)
        assertIs<DriveRedirectParse.Invalid>(parseOAuthRedirect(url, "other"))
        assertIs<DriveRedirectParse.Invalid>(parseOAuthRedirect("com.googleusercontent.apps.123-abc:/oauth2redirect?code=abc", "s1"))
        val denied = parseOAuthRedirect(
            "com.googleusercontent.apps.123-abc:/oauth2redirect?error=access_denied&state=s1",
            "s1",
        )
        assertIs<DriveRedirectParse.Denied>(denied)
        assertEquals("access_denied", denied.error)
    }

    @Test fun tokenResponseParsingAndInvalidGrant() {
        val ok = parseTokenResponse(
            """{"access_token":"at","refresh_token":"rt","expires_in":3599,"scope":"$APP_DATA_SCOPE","token_type":"Bearer"}""",
        )
        assertIs<DriveTokenParse.Ok>(ok)
        assertEquals("at", ok.tokens.accessToken)
        assertEquals("rt", ok.tokens.refreshToken)
        assertEquals(3599, ok.tokens.expiresInSeconds)
        val expired = parseTokenResponse("""{"error":"invalid_grant","error_description":"Token has been expired or revoked."}""")
        assertIs<DriveTokenParse.Failed>(expired)
        assertIs<DriveOAuthFailure.InvalidGrant>(expired.failure)
        val other = parseTokenResponse("""{"error":"invalid_client"}""")
        assertIs<DriveTokenParse.Failed>(other)
        assertIs<DriveOAuthFailure.Other>(other.failure)
    }

    @Test fun tokenFormsNeverIncludeAClientSecret() {
        val exchange = tokenExchangeForm("cid", "code", "verifier", "com.googleusercontent.apps.x:/oauth2redirect")
        val refresh = tokenRefreshForm("cid", "rt")
        val revoke = tokenRevokeForm("rt")
        assertFalse("client_secret" in exchange)
        assertFalse("client_secret" in refresh)
        assertFalse("client_secret" in revoke)
        assertTrue("token=rt" in revoke)
        assertTrue("code_verifier=verifier" in exchange)
        assertTrue("grant_type=refresh_token" in refresh)
    }

    @Test fun authorizationUrlRequestsOnlyAppData() {
        val url = authorizationUrl("cid", "com.googleusercontent.apps.x:/oauth2redirect", "challenge", "state")
        assertTrue("code_challenge_method=S256" in url)
        assertTrue("drive.appdata" in url)
        assertFalse("drive.file" in url)
        assertFalse("client_secret" in url)
    }

    @Test fun scopeMustBeExactlyAppData() {
        assertTrue(grantedScopeIsAppDataOnly(APP_DATA_SCOPE))
        assertFalse(grantedScopeIsAppDataOnly("$APP_DATA_SCOPE https://www.googleapis.com/auth/drive.file"))
        assertFalse(grantedScopeIsAppDataOnly(null))
    }
}
