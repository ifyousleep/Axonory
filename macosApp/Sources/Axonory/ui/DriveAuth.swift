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

/// Blocking Google calls of the Kotlin bridge. Call them off the main actor. Tests replace them.
protocol DriveRemote: Sendable {
    func exchange(clientId: String, code: String, verifier: String, redirect: String) -> String
    func refresh(clientId: String, refreshToken: String) -> String
    func account(clientId: String, accessToken: String) -> String
    func revoke(token: String) -> String
}

struct LiveDriveRemote: DriveRemote {
    func exchange(clientId: String, code: String, verifier: String, redirect: String) -> String {
        DriveStage1.shared.exchangeToken(clientId: clientId, code: code, verifier: verifier, redirectUri: redirect)
    }

    func refresh(clientId: String, refreshToken: String) -> String {
        DriveStage1.shared.refreshAccess(clientId: clientId, refreshToken: refreshToken)
    }

    func account(clientId: String, accessToken: String) -> String {
        DriveStage1.shared.verifiedAccount(clientId: clientId, accessToken: accessToken)
    }

    func revoke(token: String) -> String {
        DriveStage1.shared.revokeAccess(token: token)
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
    private let remote: any DriveRemote
    private var session: (any DriveWebAuthSession)?
    private var restored = false

    init(
        store: any DriveRefreshStore = DriveKeychainStore(),
        marker: any DriveSignedOutMarker = DriveDefaultsMarker(),
        sessions: any DriveWebAuthSessionFactory = LiveDriveWebAuthSessionFactory(),
        remote: any DriveRemote = LiveDriveRemote()
    ) {
        self.store = store
        self.marker = marker
        self.sessions = sessions
        self.remote = remote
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
        guard !busy else { return }
        guard let clientId, available else {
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
            outcome = await Task.detached { [remote] in remote.revoke(token: token) }.value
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
        let note = "axonory-stage1-\(Int(Date().timeIntervalSince1970))"
        await run { clientId, account, token in
            DriveStage1.shared.roundTrip(clientId: clientId, account: account, accessToken: token, note: note)
        }
    }

    func leaveTestNote() async {
        await run { clientId, account, token in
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
        await run { clientId, account, token in
            DriveStage1.shared.readOtherTestNote(clientId: clientId, account: account, accessToken: token, platform: "macos")
        }
    }

    func deleteTestNotes() async {
        await run { clientId, account, token in
            DriveStage1.shared.deleteTestNotes(clientId: clientId, account: account, accessToken: token)
        }
    }

    /// Runs one Drive operation off the main actor. A rejected access token is refreshed once.
    private func run(_ work: @escaping @Sendable (String, String, String) -> String) async {
        busy = true
        status = ""
        defer { busy = false }
        guard let clientId, let first = await currentSession() else { return }
        var result = await Task.detached { work(clientId, first.account, first.token) }.value
        if result == "authorization" {
            forgetAccess()
            guard let second = await currentSession() else { return }
            result = await Task.detached { work(clientId, second.account, second.token) }.value
        }
        status = result == "authorization" ? "failed" : result
    }

    private func refreshFromStore() async {
        busy = true
        defer { busy = false }
        let outcome = await refreshAccessToken()
        signedIn = DriveSessionPolicy.staysSignedIn(afterRefresh: outcome)
        report(outcome)
    }

    private func report(_ outcome: DriveRefreshOutcome) {
        switch outcome {
        case .token: break
        case .invalidGrant: if !canRetryKeychainDelete { status = "authorization" }
        case .network: status = "offline"
        }
    }

    private func finish(callback: URL?, error: Error?, verifier: String, state: String, redirect: String) async {
        defer {
            busy = false
            session = nil
        }
        // Closing the sign-in window is a choice, not a failure.
        if (error as? ASWebAuthenticationSessionError)?.code == .canceledLogin { return }
        guard error == nil, let callback, let clientId else {
            status = "failed"
            return
        }
        let code = DriveStage1.shared.redirectCode(url: callback.absoluteString, expectedState: state)
        guard !code.isEmpty else {
            status = "failed"
            return
        }
        let body = await Task.detached { [remote] in
            remote.exchange(clientId: clientId, code: code, verifier: verifier, redirect: redirect)
        }.value
        await accept(body, clientId: clientId)
    }

    /// Nothing is saved until the account and scope are verified, so a failed sign-in leaves no token behind.
    private func accept(_ body: String, clientId: String) async {
        if DriveStage1.shared.tokenError(body: body) == "invalid_grant" {
            status = "authorization"
            return
        }
        rememberAccess(body)
        guard let access = accessToken, let verified = await verifiedAccount(clientId: clientId, token: access) else {
            forgetAccess()
            status = "failed"
            return
        }
        // A retry kept from an earlier session must not revoke that account in place of this one.
        pendingRevokeToken = nil
        canRetryRevoke = false
        let refresh = DriveStage1.shared.refreshTokenFromJson(body: body)
        if !refresh.isEmpty {
            persistRefreshToken(refresh)
        }
        account = verified
        signedIn = true
        if status != "keychain_save_unknown" {
            status = persistence == .memory && refreshToken != nil ? "memory" : ""
        }
    }

    /// A current access token with its verified account. Nil leaves the reason in `status`.
    private func currentSession() async -> (account: String, token: String)? {
        if accessToken == nil || accessExpiresAt.map({ $0 <= Date() }) ?? true {
            guard refreshToken != nil else {
                clearLocal()
                if !canRetryKeychainDelete { status = "signed_out" }
                return nil
            }
            let outcome = await refreshAccessToken()
            guard outcome == .token else {
                report(outcome)
                return nil
            }
        }
        guard let clientId, let token = accessToken else { return nil }
        if account == nil { account = await verifiedAccount(clientId: clientId, token: token) }
        guard let account else {
            status = "failed"
            return nil
        }
        return (account, token)
    }

    private func verifiedAccount(clientId: String, token: String) async -> String? {
        let verified = await Task.detached { [remote] in
            remote.account(clientId: clientId, accessToken: token)
        }.value
        return verified.isEmpty ? nil : verified
    }

    private func refreshAccessToken() async -> DriveRefreshOutcome {
        guard let clientId, let refreshToken else { return .network }
        let body = await Task.detached { [remote] in
            remote.refresh(clientId: clientId, refreshToken: refreshToken)
        }.value
        if DriveStage1.shared.tokenError(body: body) == "invalid_grant" {
            signOut()
            return .invalidGrant
        }
        rememberAccess(body)
        return accessToken == nil ? .network : .token
    }

    private func forgetAccess() {
        accessToken = nil
        accessExpiresAt = nil
    }

    private func rememberAccess(_ body: String) {
        let access = DriveStage1.shared.accessTokenFromJson(body: body)
        guard !access.isEmpty else {
            forgetAccess()
            return
        }
        accessToken = access
        let expires = DriveStage1.shared.expiresInFromJson(body: body)
        let lifetime = expires > 60 ? expires - 60 : max(expires, 0)
        accessExpiresAt = Date().addingTimeInterval(TimeInterval(lifetime))
    }
}
