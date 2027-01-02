import AuthenticationServices
import Foundation
import Testing

@testable import Axonory

@MainActor
@Test func launchWithoutNetworkKeepsTheSessionAndAllowsSignOut() async {
    let store = FakeDriveRefreshStore(token: "refresh-token")
    let remote = FakeDriveRemote()
    remote.refreshBody = ""
    let drive = DriveAuth(store: store, marker: FakeDriveSignedOutMarker(), remote: remote)
    await drive.restore()
    #expect(drive.signedIn)
    #expect(drive.status == "offline")
    #expect(store.token == "refresh-token")

    await drive.leaveTestNote()
    #expect(drive.signedIn)
    #expect(drive.status == "offline")
    #expect(!drive.busy)

    drive.signOut()
    #expect(!drive.signedIn)
    #expect(store.token == nil)
}

@MainActor
@Test func revokedGrantAtLaunchSignsOut() async {
    let store = FakeDriveRefreshStore(token: "refresh-token")
    let remote = FakeDriveRemote()
    remote.refreshBody = #"{"error":"invalid_grant"}"#
    let drive = DriveAuth(store: store, marker: FakeDriveSignedOutMarker(), remote: remote)
    await drive.restore()
    #expect(!drive.signedIn)
    #expect(drive.status == "authorization")
    #expect(store.token == nil)
}

@MainActor
@Test func closingTheSignInWindowIsNotAFailure() async {
    let drive = DriveAuth(
        store: FakeDriveRefreshStore(token: nil), marker: FakeDriveSignedOutMarker(),
        sessions: ScriptedDriveSessions(cancels: true), remote: FakeDriveRemote())
    await signIn(drive)
    #expect(!drive.signedIn)
    #expect(drive.status.isEmpty)
}

@MainActor
@Test func unverifiedSignInLeavesNoTokenBehind() async {
    let store = FakeDriveRefreshStore(token: nil)
    let remote = FakeDriveRemote()
    remote.verified = ""
    let drive = DriveAuth(
        store: store, marker: FakeDriveSignedOutMarker(), sessions: ScriptedDriveSessions(), remote: remote)
    await signIn(drive)
    #expect(!drive.signedIn)
    #expect(drive.status == "failed")
    #expect(store.token == nil)
}

@MainActor
@Test func newSignInReplacesAnUnconfirmedRevoke() async {
    let store = FakeDriveRefreshStore(token: nil)
    let remote = FakeDriveRemote()
    let drive = DriveAuth(
        store: store, marker: FakeDriveSignedOutMarker(), sessions: ScriptedDriveSessions(), remote: remote)
    remote.exchangeBody = tokens(refresh: "first")
    await signIn(drive)
    #expect(drive.signedIn)
    #expect(store.token == "first")

    remote.revokeOutcome = "revoke_unconfirmed"
    await drive.revokeAccess()
    #expect(drive.canRetryRevoke)

    remote.exchangeBody = tokens(refresh: "second")
    await signIn(drive)
    #expect(drive.signedIn)
    #expect(!drive.canRetryRevoke)

    remote.revokeOutcome = "revoked"
    await drive.revokeAccess()
    #expect(remote.revoked == ["first", "second"])
    #expect(drive.status == "revoked")
    #expect(!drive.signedIn)
}

private func tokens(refresh: String) -> String {
    #"{"access_token":"access","refresh_token":"\#(refresh)","expires_in":3600}"#
}

@MainActor
private func signIn(_ drive: DriveAuth) async {
    drive.signIn()
    for _ in 0..<250 where drive.busy { try? await Task.sleep(for: .milliseconds(20)) }
    #expect(!drive.busy)
}

/// The tests change the answers only while no call is running.
final class FakeDriveRemote: DriveRemote, @unchecked Sendable {
    var exchangeBody = #"{"access_token":"access","refresh_token":"refresh","expires_in":3600}"#
    var refreshBody = #"{"access_token":"access","expires_in":3600}"#
    var verified = "perm-1"
    var revokeOutcome = "revoked"
    private(set) var revoked: [String] = []

    func exchange(clientId: String, code: String, verifier: String, redirect: String) -> String { exchangeBody }
    func refresh(clientId: String, refreshToken: String) -> String { refreshBody }
    func account(clientId: String, accessToken: String) -> String { verified }
    func revoke(token: String) -> String {
        revoked.append(token)
        return revokeOutcome
    }
}

/// Answers the sign-in page at once, with a code for the expected state or as if its window was closed.
@MainActor
private struct ScriptedDriveSessions: DriveWebAuthSessionFactory {
    var cancels = false

    func makeSession(
        url: URL,
        callbackURLScheme: String,
        presentationContextProvider: ASWebAuthenticationPresentationContextProviding,
        completion: @escaping @Sendable (URL?, (any Error)?) -> Void
    ) -> any DriveWebAuthSession {
        let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems
        let state = items?.first { $0.name == "state" }?.value ?? ""
        let callback = URL(string: "\(callbackURLScheme):/oauth2redirect?state=\(state)&code=code")
        return ScriptedDriveSession { [cancels] in
            if cancels {
                completion(nil, ASWebAuthenticationSessionError(.canceledLogin))
            } else {
                completion(callback, nil)
            }
        }
    }
}

@MainActor
private final class ScriptedDriveSession: DriveWebAuthSession {
    private let answer: () -> Void

    init(answer: @escaping () -> Void) { self.answer = answer }

    func start() -> Bool {
        answer()
        return true
    }
}
