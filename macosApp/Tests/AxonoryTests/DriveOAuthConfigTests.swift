import Foundation
import Testing

@testable import Axonory

@Test func missingMacClientIdWithoutDefaultIsUnavailable() {
    #expect(MacOAuthConfig.unavailable(nil))
    #expect(MacOAuthConfig.unavailable(""))
    #expect(!MacOAuthConfig.unavailable(MacOAuthConfig.defaultClientId))
}

@Test func macClientIdPrefersEnvironmentThenBundleThenDefault() {
    let env = MacOAuthConfig.clientId(
        environment: ["AXONORY_MACOS_OAUTH_CLIENT_ID": "env.apps.googleusercontent.com"],
        info: ["AXONORYMacOSOAuthClientID": "bundled.apps.googleusercontent.com"]
    )
    #expect(env == "env.apps.googleusercontent.com")
    let bundled = MacOAuthConfig.clientId(
        environment: [:],
        info: ["AXONORYMacOSOAuthClientID": "bundled.apps.googleusercontent.com"]
    )
    #expect(bundled == "bundled.apps.googleusercontent.com")
    let fallback = MacOAuthConfig.clientId(environment: [:], info: [:])
    #expect(fallback == MacOAuthConfig.defaultClientId)
    let disabled = MacOAuthConfig.clientId(
        environment: ["AXONORY_MACOS_OAUTH_CLIENT_ID": ""],
        info: ["AXONORYMacOSOAuthClientID": MacOAuthConfig.defaultClientId]
    )
    #expect(disabled == nil)
}
