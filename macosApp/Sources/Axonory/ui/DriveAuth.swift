import AppKit
import AuthenticationServices
import Foundation
import VaultCore

enum DrivePersistence { case keychain, memory }

enum DriveRefreshOutcome: Equatable {
    case token
    case invalidGrant
    case network
}

/// Local session after a revoke attempt. Success is reported only when the transport confirms it.
enum DriveRevokeSession {
    static func apply(_ outcome: String) -> (status: String, signedIn: Bool, canRetry: Bool) {
        if outcome == "revoked" {
            return (outcome, false, false)
        }
        return ("revoke_unconfirmed", false, true)
    }
}

/// Pure session rules used by DriveAuth and unit tests. Sign-out happens only for invalid_grant.
enum DriveSessionPolicy {
    static func shouldSignOut(afterRefresh outcome: DriveRefreshOutcome) -> Bool {
        outcome == .invalidGrant
    }

    static func staysSignedIn(afterRefresh outcome: DriveRefreshOutcome) -> Bool {
        outcome != .invalidGrant
    }
}

@MainActor
@Observable
final class DriveAuth: NSObject, ASWebAuthenticationPresentationContextProviding {
    var signedIn = false
    var busy = false
    var status = ""
    var canRetryRevoke = false
    var canRetryKeychainDelete = false
    var persistence = DrivePersistence.memory
    private let store: any DriveRefreshStore
    private let marker: any DriveSignedOutMarker
    private var pendingRevokeToken: String?
    private(set) var clientId: String?
    private var accessToken: String?
    private var accessExpiresAt: Date?
    private var refreshToken: String?
    private var account: String?
    private let sessions: any DriveWebAuthSessionFactory
    private var session: (any DriveWebAuthSession)?
    private var restored = false

    init(
        store: any DriveRefreshStore = DriveKeychainStore(),
        marker: any DriveSignedOutMarker = DriveDefaultsMarker(),
        sessions: any DriveWebAuthSessionFactory = LiveDriveWebAuthSessionFactory()
    ) {
        self.store = store
        self.marker = marker
        self.sessions = sessions
        clientId = MacOAuthConfig.clientId()
        super.init()
    }

    var available: Bool { !MacOAuthConfig.unavailable(clientId) }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        NSApp.keyWindow ?? NSApp.windows.first ?? ASPresentationAnchor()
    }

    func restore() async {
        guard !restored else { return }
        restored = true
        guard available else { return }
        if marker.isSignedOut {
            _ = clearStoredRefresh()
            return
        }
        switch store.loadRefreshToken() {
        case .present(let stored):
            refreshToken = stored
            persistence = .keychain
            await refreshFromStore()
        case .absent:
            return
        case .failure:
            status = "keychain_read_failed"
        }
    }

    func signIn() {
        guard let clientId, available, !busy else {
            status = "unavailable"
            return
        }
        busy = true
        status = ""
        let verifier = DriveStage1.shared.pkceVerifier()
        let challenge = DriveStage1.shared.pkceChallenge(verifier: verifier)
        let state = DriveStage1.shared.oauthState()
        let redirect = DriveStage1.shared.macosRedirect(clientId: clientId)
        guard let scheme = redirect.split(separator: ":").first.map(String.init),
            let url = URL(
                string: DriveStage1.shared.authUrl(
                    clientId: clientId, redirectUri: redirect, challenge: challenge, state: state))
        else {
            busy = false
            status = "failed"
            return
        }
        let auth = sessions.makeSession(
            url: url,
            callbackURLScheme: scheme,
            presentationContextProvider: self,
            completion: DriveWebAuth.mainActorCompletion { [weak self] callback, error in
                await self?.finish(
                    callback: callback, error: error, verifier: verifier, state: state, redirect: redirect)
            }
        )
        session = auth
        if !auth.start() {
            busy = false
            status = "failed"
        }
    }

    func signOut() {
        pendingRevokeToken = nil
        clearLocal()
    }

    func revokeAccess() async {
        busy = true
        defer { busy = false }
        let token = pendingRevokeToken ?? refreshToken ?? accessToken
        let outcome: String
        if let token {
            outcome = await Task.detached {
                DriveStage1.shared.revokeAccess(token: token)
            }.value
        } else {
            outcome = "revoke_unconfirmed"
        }
        clearLocal()
        let session = DriveRevokeSession.apply(outcome)
        pendingRevokeToken = session.canRetry ? token : nil
        canRetryRevoke = session.canRetry
        if !canRetryKeychainDelete {
            status = session.status
        }
    }

    func retryKeychainDelete() {
        _ = clearStoredRefresh()
    }

    private func clearLocal() {
        accessToken = nil
        accessExpiresAt = nil
        refreshToken = nil
        account = nil
        signedIn = false
        status = ""
        canRetryRevoke = false
        persistence = .memory
        _ = clearStoredRefresh()
    }

    /// Clears the in-memory session separately. A failed Keychain delete keeps a signed-out marker.
    @discardableResult
    private func clearStoredRefresh() -> Bool {
        if store.deleteRefreshToken() {
            marker.isSignedOut = false
            canRetryKeychainDelete = false
            if status == "keychain_delete_failed" || status == "keychain_save_unknown" { status = "" }
            return true
        }
        marker.isSignedOut = true
        canRetryKeychainDelete = true
        status = "keychain_delete_failed"
        return false
    }

    /// Store-and-read-back. A read error is unknown: attempt delete and keep the signed-out marker.
    func persistRefreshToken(_ refresh: String) {
        refreshToken = refresh
        switch store.saveRefreshToken(refresh) {
        case .keychain:
            persistence = .keychain
            marker.isSignedOut = false
            canRetryKeychainDelete = false
        case .memory:
            persistence = .memory
            marker.isSignedOut = false
            canRetryKeychainDelete = false
        case .unknown:
            persistence = .memory
            _ = store.deleteRefreshToken()
            marker.isSignedOut = true
            canRetryKeychainDelete = true
            status = "keychain_save_unknown"
        }
    }

    func roundTrip() async {
        busy = true
        status = ""
        defer { busy = false }
        guard let clientId, await currentAccessToken() != nil, let account else {
            if status.isEmpty { status = refreshToken == nil ? "signed_out" : "failed" }
            return
        }
        let note = "axonory-stage1-\(Int(Date().timeIntervalSince1970))"
        var token = accessToken ?? ""
        var result = await runRoundTrip(clientId: clientId, account: account, token: token, note: note)
        if result == "authorization" {
            accessToken = nil
            accessExpiresAt = nil
            switch await refreshAccessToken() {
            case .token:
                token = accessToken ?? ""
                result = await runRoundTrip(clientId: clientId, account: account, token: token, note: note)
            case .invalidGrant:
                status = "authorization"
                return
            case .network:
                status = "failed"
                return
            }
        }
        status = result
        if result == "authorization" {
            status = "failed"
        }
    }

    func leaveTestNote() async {
        await runCrossDevice { clientId, account, token in
            DriveStage1.shared.leaveTestNote(
                clientId: clientId,
                account: account,
                accessToken: token,
                platform: "macos",
                timestamp: Int64(Date().timeIntervalSince1970 * 1000)
            )
        }
    }

    func readOtherTestNote() async {
        await runCrossDevice { clientId, account, token in
            DriveStage1.shared.readOtherTestNote(clientId: clientId, account: account, accessToken: token, platform: "macos")
        }
    }

    func deleteTestNotes() async {
        await runCrossDevice { clientId, account, token in
            DriveStage1.shared.deleteTestNotes(clientId: clientId, account: account, accessToken: token)
        }
    }

    private func runCrossDevice(_ work: @escaping @Sendable (String, String, String) -> String) async {
        busy = true
        status = ""
        defer { busy = false }
        guard let clientId, await currentAccessToken() != nil, let account, let token = accessToken else {
            if status.isEmpty { status = refreshToken == nil ? "signed_out" : "failed" }
            return
        }
        var result = await Task.detached { work(clientId, account, token) }.value
        if result == "authorization" {
            accessToken = nil
            accessExpiresAt = nil
            switch await refreshAccessToken() {
            case .token:
                let refreshed = accessToken ?? ""
                result = await Task.detached { work(clientId, account, refreshed) }.value
            case .invalidGrant:
                status = "authorization"
                return
            case .network:
                status = "failed"
                return
            }
        }
        status = result == "authorization" ? "failed" : result
    }

    private func refreshFromStore() async {
        busy = true
        defer { busy = false }
        switch await refreshAccessToken() {
        case .token:
            signedIn = account != nil
        case .invalidGrant:
            status = "authorization"
        case .network:
            status = "failed"
        }
    }

    private func finish(callback: URL?, error: Error?, verifier: String, state: String, redirect: String) async {
        defer { busy = false }
        if error != nil || callback == nil {
            status = "failed"
            return
        }
        let code = DriveStage1.shared.redirectCode(url: callback!.absoluteString, expectedState: state)
        guard !code.isEmpty, let clientId else {
            status = "failed"
            return
        }
        let body = await Task.detached {
            DriveStage1.shared.exchangeToken(clientId: clientId, code: code, verifier: verifier, redirectUri: redirect)
        }.value
        guard !body.isEmpty else {
            status = "failed"
            return
        }
        await accept(body, clientId: clientId)
    }

    private func accept(_ body: String, clientId: String) async {
        let error = DriveStage1.shared.tokenError(body: body)
        if error == "invalid_grant" {
            signOut()
            status = "authorization"
            return
        }
        rememberAccess(body)
        guard accessToken != nil else {
            status = "failed"
            return
        }
        let refresh = DriveStage1.shared.refreshTokenFromJson(body: body)
        if !refresh.isEmpty {
            persistRefreshToken(refresh)
        }
        let access = accessToken ?? ""
        let verified = await Task.detached {
            DriveStage1.shared.verifiedAccount(clientId: clientId, accessToken: access)
        }.value
        if verified.isEmpty {
            status = "failed"
            return
        }
        account = verified
        signedIn = true
        if status != "keychain_save_unknown" {
            status = persistence == .memory && refreshToken != nil ? "memory" : ""
        }
    }

    private func currentAccessToken() async -> String? {
        if let accessToken, let accessExpiresAt, accessExpiresAt > Date() {
            return accessToken
        }
        if accessToken != nil && accessExpiresAt == nil {
            return accessToken
        }
        switch await refreshAccessToken() {
        case .token:
            return accessToken
        case .invalidGrant, .network:
            return nil
        }
    }

    private func refreshAccessToken() async -> DriveRefreshOutcome {
        guard let clientId, let refreshToken else { return .network }
        let body = await Task.detached {
            DriveStage1.shared.refreshAccess(clientId: clientId, refreshToken: refreshToken)
        }.value
        guard !body.isEmpty else { return .network }
        if DriveStage1.shared.tokenError(body: body) == "invalid_grant" {
            signOut()
            return .invalidGrant
        }
        rememberAccess(body)
        guard accessToken != nil else { return .network }
        if account == nil, let accessToken {
            account = await Task.detached {
                DriveStage1.shared.verifiedAccount(clientId: clientId, accessToken: accessToken)
            }.value.nilIfEmpty
        }
        signedIn = account != nil || signedIn
        return .token
    }

    private func rememberAccess(_ body: String) {
        let access = DriveStage1.shared.accessTokenFromJson(body: body)
        guard !access.isEmpty else {
            accessToken = nil
            accessExpiresAt = nil
            return
        }
        accessToken = access
        let expires = DriveStage1.shared.expiresInFromJson(body: body)
        let lifetime = expires > 60 ? expires - 60 : max(expires, 0)
        accessExpiresAt = Date().addingTimeInterval(TimeInterval(lifetime))
    }

    private func runRoundTrip(clientId: String, account: String, token: String, note: String) async -> String {
        await Task.detached {
            DriveStage1.shared.roundTrip(clientId: clientId, account: account, accessToken: token, note: note)
        }.value
    }

}

extension String {
    fileprivate var nilIfEmpty: String? { isEmpty ? nil : self }
}
