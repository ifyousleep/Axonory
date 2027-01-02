import AppKit
import AuthenticationServices
import Foundation
import VaultCore
import os

enum DrivePersistence { case keychain, memory }

enum DriveRefreshOutcome: Equatable {
    case token
    /// Google refused the grant: the refresh token, the account or the scope.
    case invalidGrant
    case network
}

/// Result of asking Google whose access token it is. Only `.refused` is an answer against the session.
enum DriveAccountCheck: Equatable {
    case verified(String)
    case refused
    case unavailable

    init(_ result: String) {
        let prefix = "account:"
        if result.hasPrefix(prefix), result.count > prefix.count {
            self = .verified(String(result.dropFirst(prefix.count)))
        } else {
            self = result == "authorization" ? .refused : .unavailable
        }
    }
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

/// Pure session rules used by DriveAuth and unit tests. Sign-out happens only for a refused grant.
enum DriveSessionPolicy {
    static func shouldSignOut(afterRefresh outcome: DriveRefreshOutcome) -> Bool {
        outcome == .invalidGrant
    }

    static func staysSignedIn(afterRefresh outcome: DriveRefreshOutcome) -> Bool {
        outcome != .invalidGrant
    }
}

/// A token whose revocation Google did not confirm. It stays in memory for a retry.
private struct PendingRevoke {
    let token: String
    /// Nil when the app started offline and never learned whose token it was.
    let account: String?
}

/// Coordinates cancellation of a timeout watchdog across the continuation callback and main actor.
private final class WatchdogBox: Sendable {
    private struct State {
        var cancelled = false
        var task: Task<Void, Never>?
    }

    private let state = OSAllocatedUnfairLock(initialState: State())

    func start(_ task: Task<Void, Never>) {
        let shouldCancel = state.withLock { current -> Bool in
            if current.cancelled { return true }
            current.task = task
            return false
        }
        if shouldCancel { task.cancel() }
    }

    func cancel() {
        let task = state.withLock { current -> Task<Void, Never>? in
            current.cancelled = true
            defer { current.task = nil }
            return current.task
        }
        task?.cancel()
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
        DriveStage1.shared.checkAccount(clientId: clientId, accessToken: accessToken)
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
    /// Signed out after a revocation that Google did not confirm.
    var canRetryRevoke: Bool { !signedIn && !pendingRevokes.isEmpty }
    /// Signed in, while the access of an account used before may still be active.
    var earlierAccess: Bool { signedIn && !pendingRevokes.isEmpty }
    /// An unknown account may be the one signed in now, and revoking it would end this session too.
    var canRetryEarlierRevoke: Bool { signedIn && pendingRevokes.contains { $0.account != nil } }
    var canRetryKeychainDelete = false
    var persistence = DrivePersistence.memory
    private let store: any DriveRefreshStore
    private let marker: any DriveSignedOutMarker
    private var pendingRevokes: [PendingRevoke] = []
    private(set) var clientId: String?
    private var accessToken: String?
    private var accessExpiresAt: Date?
    private var refreshToken: String?
    private var account: String?
    private let sessions: any DriveWebAuthSessionFactory
    private let remote: any DriveRemote
    private let coordinator: Stage1DriveCoordinator?
    private let sealed: Stage2DriveCoordinator?
    /// Keys of the encrypted test store, in memory only. They go when the person signs out or revokes the access.
    private let keys = SyncKeyRing(primitives: CryptoKitPrimitives(), cache: nil)
    private let operationTimeout: Duration
    private var session: (any DriveWebAuthSession)?
    private var activeHandle: Stage1OperationHandle?
    private var restored = false

    init(
        store: any DriveRefreshStore = DriveKeychainStore(),
        marker: any DriveSignedOutMarker = DriveDefaultsMarker(),
        sessions: any DriveWebAuthSessionFactory = LiveDriveWebAuthSessionFactory(),
        remote: any DriveRemote = LiveDriveRemote(),
        owner: (any Stage1OwnerPort)? = nil,
        stage1Store: (any Stage1StateStore)? = nil,
        stage2Store: (any Stage1StateStore)? = nil,
        operationTimeout: Duration = .seconds(180)
    ) {
        self.store = store
        self.marker = marker
        self.sessions = sessions
        self.remote = remote
        self.operationTimeout = operationTimeout
        coordinator = owner.map {
            Stage1DriveCoordinator(owner: $0, store: stage1Store ?? MacStage1StateStore(name: "stage1-drive-state.json"))
        }
        sealed = owner.map { [keys] in
            Stage2DriveCoordinator(
                owner: $0, store: stage2Store ?? MacStage1StateStore(name: "stage2-drive-state.json"), ring: keys)
        }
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
        keys.forget()
        clearLocal()
    }

    /// Revokes the access of this session, or repeats what was not confirmed when signed out.
    func revokeAccess() async {
        busy = true
        defer { busy = false }
        let current = (refreshToken ?? accessToken).map { PendingRevoke(token: $0, account: account) }
        let session = DriveRevokeSession.apply(await revoke(current.map { [$0] } ?? pendingRevokes))
        keys.forget()
        clearLocal()
        if !canRetryKeychainDelete {
            status = session.status
        }
    }

    /// Repeats the revocation of another account used before. The current session stays.
    func retryEarlierRevoke() async {
        guard canRetryEarlierRevoke else { return }
        busy = true
        status = ""
        defer { busy = false }
        let outcome = await revoke(pendingRevokes.filter { $0.account != nil })
        status = outcome == "revoked" ? outcome : "earlier_revoke_unconfirmed"
    }

    private func revoke(_ targets: [PendingRevoke]) async -> String {
        var confirmed = !targets.isEmpty
        for target in targets {
            let outcome = await Task.detached { [remote] in remote.revoke(token: target.token) }.value
            pendingRevokes.removeAll { $0.token == target.token }
            if DriveRevokeSession.apply(outcome).canRetry {
                confirmed = false
                pendingRevokes.append(target)
            }
        }
        return confirmed ? "revoked" : "revoke_unconfirmed"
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

    /// A coordinator, the client ID, the account, the access token and what to call with the result.
    private typealias Action<Coordinator> =
        @MainActor (Coordinator, String, String, String, @escaping (String) -> Void) -> Stage1OperationHandle

    func roundTrip() async {
        let note = "axonory-stage1-\(Int(Date().timeIntervalSince1970))"
        await run(coordinator) { coordinator, clientId, account, token, done in
            coordinator.roundTrip(clientId: clientId, account: account, accessToken: token, note: note, onResult: done)
        }
    }

    func leaveTestNote() async {
        let timestamp = Int64(Date().timeIntervalSince1970 * 1000)
        await run(coordinator) { coordinator, clientId, account, token, done in
            coordinator.leaveTestNote(
                clientId: clientId,
                account: account,
                accessToken: token,
                platform: "macos",
                timestamp: timestamp,
                onResult: done
            )
        }
    }

    func readOtherTestNote() async {
        await run(coordinator) { coordinator, clientId, account, token, done in
            coordinator.readOtherTestNote(
                clientId: clientId,
                account: account,
                accessToken: token,
                platform: "macos",
                onResult: done
            )
        }
    }

    func deleteTestNotes() async {
        await run(coordinator) { coordinator, clientId, account, token, done in
            coordinator.deleteTestNotes(clientId: clientId, account: account, accessToken: token, onResult: done)
        }
    }

    /// A key to show before it is used. The same one until an operation has used it.
    func newRecoveryKey(_ use: Stage2KeyUse) -> String? {
        guard signedIn, !busy else { return nil }
        return sealed?.nextRecoveryKey(use: use)
    }

    func use(_ key: String, for use: Stage2KeyUse) async {
        await runSealed { sealed, access, done in
            switch use {
            case .create: sealed.createStore(access: access, recoveryKey: key, onResult: done)
            case .change: sealed.changeRecoveryKey(access: access, recoveryKey: key, onResult: done)
            default: sealed.replaceKeys(access: access, recoveryKey: key, onResult: done)
            }
        }
    }

    func unlock(_ key: String) async {
        await runSealed { $0.unlock(access: $1, recoveryKey: key, onResult: $2) }
    }

    func leaveSealedNote() async {
        let timestamp = Int64(Date().timeIntervalSince1970 * 1000)
        await runSealed { $0.leaveNote(access: $1, platform: "macos", timestamp: timestamp, onResult: $2) }
    }

    func readSealedNote() async {
        await runSealed { $0.readOtherNote(access: $1, platform: "macos", onResult: $2) }
    }

    func deleteSealedStore() async {
        await runSealed { $0.deleteStore(access: $1, onResult: $2) }
    }

    /// Only on this Mac. It works without a session.
    func forgetKeys() {
        keys.forget()
        status = "key_forgotten"
    }

    private func runSealed(
        _ work: @escaping @MainActor (Stage2DriveCoordinator, Stage2Access, @escaping (String) -> Void) -> Stage1OperationHandle
    ) async {
        await run(sealed) { sealed, clientId, account, token, done in
            work(sealed, Stage2Access(clientId: clientId, account: account, accessToken: token), done)
        }
    }

    /// Runs one Drive operation through the single write owner. A rejected access token is refreshed once.
    private func run<Coordinator>(_ coordinator: Coordinator?, _ work: @escaping Action<Coordinator>) async {
        busy = true
        status = ""
        defer { busy = false }
        guard let clientId, let first = await currentSession() else { return }
        guard let coordinator else {
            status = "failed"
            return
        }
        var result = await invoke(coordinator, clientId: clientId, account: first.account, token: first.token, work)
        if result == "authorization" {
            forgetAccess()
            guard let second = await currentSession() else { return }
            result = await invoke(coordinator, clientId: clientId, account: second.account, token: second.token, work)
        }
        if result == "authorization" {
            // A fresh token was refused as well. Only a signed-out screen offers to sign in again.
            clearLocal()
            report(.invalidGrant)
        } else {
            status = result == "cancelled" ? "" : result
        }
    }

    private func invoke<Coordinator>(
        _ coordinator: Coordinator,
        clientId: String,
        account: String,
        token: String,
        _ work: @escaping Action<Coordinator>
    ) async -> String {
        let timeout = operationTimeout
        return await withCheckedContinuation { continuation in
            let watchdog = WatchdogBox()
            var finished = false
            let handle = work(coordinator, clientId, account, token) { [weak self] result in
                finished = true
                watchdog.cancel()
                self?.activeHandle = nil
                continuation.resume(returning: result)
            }
            guard !finished else { return }
            activeHandle = handle
            watchdog.start(
                Task { @MainActor [weak self] in
                    try? await Task.sleep(for: timeout)
                    guard !Task.isCancelled, let self, let current = self.activeHandle else { return }
                    self.activeHandle = nil
                    current.timeout()
                }
            )
        }
    }

    private func refreshFromStore() async {
        busy = true
        defer { busy = false }
        let outcome = await establish()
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
        var check = DriveAccountCheck.unavailable
        if let accessToken {
            check = await checkAccount(clientId: clientId, token: accessToken)
        } else if !body.isEmpty {
            status = "failed"
            return
        }
        guard case .verified(let verified) = check else {
            forgetAccess()
            status = check == .refused ? "authorization" : "offline"
            return
        }
        // Revoking this session covers an earlier attempt for the same account. Another account stays pending.
        pendingRevokes.removeAll { $0.account == verified }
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
        guard accessIsCurrent || refreshToken != nil else {
            clearLocal()
            if !canRetryKeychainDelete { status = "signed_out" }
            return nil
        }
        report(await establish())
        guard let account, let accessToken else { return nil }
        return (account, accessToken)
    }

    private var accessIsCurrent: Bool {
        guard accessToken != nil, let accessExpiresAt else { return false }
        return accessExpiresAt > Date()
    }

    /// Makes the access token current and its account verified. A refused account is asked about once more with a
    /// fresh token, because only the access token may be stale. A second refusal ends the session.
    private func establish() async -> DriveRefreshOutcome {
        var refreshed = false
        while true {
            if !accessIsCurrent {
                let outcome = await refreshAccessToken()
                guard outcome == .token else {
                    forgetAccess()
                    return outcome
                }
                refreshed = true
            }
            guard account == nil, let clientId, let token = accessToken else { return .token }
            switch await checkAccount(clientId: clientId, token: token) {
            case .verified(let verified):
                account = verified
                return .token
            case .unavailable:
                return .network
            case .refused:
                forgetAccess()
                if refreshed || refreshToken == nil {
                    clearLocal()
                    return .invalidGrant
                }
            }
        }
    }

    private func checkAccount(clientId: String, token: String) async -> DriveAccountCheck {
        DriveAccountCheck(
            await Task.detached { [remote] in
                remote.account(clientId: clientId, accessToken: token)
            }.value)
    }

    private func refreshAccessToken() async -> DriveRefreshOutcome {
        guard let clientId, let refreshToken else { return .network }
        let body = await Task.detached { [remote] in
            remote.refresh(clientId: clientId, refreshToken: refreshToken)
        }.value
        if DriveStage1.shared.tokenError(body: body) == "invalid_grant" {
            clearLocal()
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
