import AuthenticationServices
import Foundation
import Testing
import VaultCore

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
@Test(arguments: [("authorization", "authorization"), ("TRANSIENT", "offline")])
func unverifiedSignInLeavesNoTokenBehind(check: String, status: String) async {
    let store = FakeDriveRefreshStore(token: nil)
    let remote = FakeDriveRemote()
    remote.check = check
    let drive = DriveAuth(
        store: store, marker: FakeDriveSignedOutMarker(), sessions: ScriptedDriveSessions(), remote: remote)
    await signIn(drive)
    #expect(!drive.signedIn)
    #expect(drive.status == status)
    #expect(store.token == nil)
}

@MainActor
@Test func refusedAccountAtLaunchSignsOut() async {
    let store = FakeDriveRefreshStore(token: "refresh-token")
    let remote = FakeDriveRemote()
    remote.check = "authorization"
    let drive = DriveAuth(store: store, marker: FakeDriveSignedOutMarker(), remote: remote)
    await drive.restore()
    #expect(!drive.signedIn)
    #expect(drive.status == "authorization")
    #expect(store.token == nil)
    #expect(remote.checks == 1)
}

@MainActor
@Test func failedAccountCheckAtLaunchKeepsTheSessionUntilGoogleAnswers() async {
    let store = FakeDriveRefreshStore(token: "refresh-token")
    let remote = FakeDriveRemote()
    remote.check = "TRANSIENT"
    let drive = DriveAuth(store: store, marker: FakeDriveSignedOutMarker(), remote: remote)
    await drive.restore()
    #expect(drive.signedIn)
    #expect(drive.status == "offline")
    #expect(store.token == "refresh-token")

    // The next operation asks again, and once more with a fresh token before it gives up.
    remote.check = "authorization"
    await drive.leaveTestNote()
    #expect(!drive.signedIn)
    #expect(drive.status == "authorization")
    #expect(store.token == nil)
    #expect(remote.checks == 3)
}

@Test func accountCheckResultsAreNotConfused() {
    #expect(DriveAccountCheck("account:perm-1") == .verified("perm-1"))
    #expect(DriveAccountCheck("authorization") == .refused)
    #expect(DriveAccountCheck("TRANSIENT") == .unavailable)
    #expect(DriveAccountCheck("account:") == .unavailable)
    #expect(DriveAccountCheck("") == .unavailable)
}

@MainActor
@Test func anotherAccountKeepsTheUnconfirmedRevokeOfTheEarlierOne() async {
    let store = FakeDriveRefreshStore(token: nil)
    let remote = FakeDriveRemote()
    let drive = DriveAuth(
        store: store, marker: FakeDriveSignedOutMarker(), sessions: ScriptedDriveSessions(), remote: remote)
    await signInAndFailToRevoke(drive, remote)
    #expect(store.token == nil)

    remote.exchangeBody = tokens(refresh: "second")
    remote.check = "account:perm-2"
    await signIn(drive)
    #expect(drive.signedIn)
    #expect(drive.earlierAccess)
    #expect(drive.canRetryEarlierRevoke)
    #expect(!drive.canRetryRevoke)

    await drive.retryEarlierRevoke()
    #expect(drive.status == "earlier_revoke_unconfirmed")
    #expect(drive.earlierAccess)

    remote.revokeOutcome = "revoked"
    await drive.retryEarlierRevoke()
    #expect(!drive.earlierAccess)
    #expect(drive.signedIn)
    #expect(store.token == "second")
    #expect(remote.revoked == ["first", "first", "first"])

    await drive.revokeAccess()
    #expect(remote.revoked.last == "second")
    #expect(drive.status == "revoked")
    #expect(!drive.signedIn)
    #expect(!drive.canRetryRevoke)
}

@MainActor
@Test func theSameAccountReplacesItsUnconfirmedRevoke() async {
    let remote = FakeDriveRemote()
    let drive = DriveAuth(
        store: FakeDriveRefreshStore(token: nil), marker: FakeDriveSignedOutMarker(),
        sessions: ScriptedDriveSessions(), remote: remote)
    await signInAndFailToRevoke(drive, remote)
    remote.exchangeBody = tokens(refresh: "second")
    await signIn(drive)
    #expect(drive.signedIn)
    #expect(!drive.earlierAccess)

    remote.revokeOutcome = "revoked"
    await drive.revokeAccess()
    #expect(remote.revoked == ["first", "second"])
}

@MainActor
@Test func unknownEarlierAccountIsNotRevokedDuringASession() async {
    let store = FakeDriveRefreshStore(token: "first")
    let remote = FakeDriveRemote()
    remote.refreshBody = ""
    remote.revokeOutcome = "revoke_unconfirmed"
    let drive = DriveAuth(
        store: store, marker: FakeDriveSignedOutMarker(), sessions: ScriptedDriveSessions(), remote: remote)
    await drive.restore()
    await drive.revokeAccess()
    #expect(drive.canRetryRevoke)

    // The same account again, which the app cannot know.
    remote.exchangeBody = tokens(refresh: "second")
    await signIn(drive)
    #expect(drive.signedIn)
    #expect(drive.earlierAccess)
    #expect(!drive.canRetryEarlierRevoke)
    remote.revokeOutcome = "revoked"
    await drive.retryEarlierRevoke()
    #expect(remote.revoked == ["first"])
    #expect(drive.signedIn)
    #expect(store.token == "second")

    // Without a session there is nothing to lose.
    drive.signOut()
    #expect(drive.canRetryRevoke)
    await drive.revokeAccess()
    #expect(remote.revoked == ["first", "first"])
    #expect(!drive.canRetryRevoke)
}

@MainActor
@Test func stage1ActionReportsBusyWithoutSigningOutWhenWriterIsBusy() async {
    let queue = DispatchQueue(label: "drive-busy-test")
    queue.suspend()
    defer {
        queue.resume()
        queue.sync {}
    }
    let writer = Writer(queue)
    writer.speaks = { _ in }
    let desk = WindowDesk(writer)
    let owner = MacStage1Owner(writer, desk)
    let store = FakeDriveRefreshStore(token: "refresh-token")
    let remote = FakeDriveRemote()
    let drive = DriveAuth(store: store, marker: FakeDriveSignedOutMarker(), remote: remote, owner: owner)
    await drive.restore()
    #expect(drive.signedIn)

    desk.step(attempt: .change, work: { Then(cause: nil, show: {}) }, failed: {})
    #expect(writer.busy)

    await drive.leaveTestNote()
    #expect(drive.status == "busy")
    #expect(drive.signedIn)
    #expect(!drive.busy)
}

@Test func macStage1StateStorePersistsAndClearsAtomically() throws {
    let dir = FileManager.default.temporaryDirectory.appendingPathComponent("stage1-store-\(UUID().uuidString)", isDirectory: true)
    defer { try? FileManager.default.removeItem(at: dir) }
    let file = dir.appendingPathComponent("stage1-drive-state.json")
    let store = MacStage1StateStore(fileURL: file)
    let empty = store.load()
    #expect(empty.status == .absent)
    #expect(empty.serialized == nil)

    let first = #"{"v":1,"entries":[{"provider":"p","account":"a","vault":"stage1test","incarnation":"plain"}]}"#
    #expect(store.save(serialized: first))
    let loadedFirst = store.load()
    #expect(loadedFirst.status == .loaded)
    #expect(loadedFirst.serialized == first)

    let second = #"{"v":1,"entries":[]}"#
    #expect(store.save(serialized: second))
    let loadedSecond = store.load()
    #expect(loadedSecond.status == .loaded)
    #expect(loadedSecond.serialized == second)

    store.clear()
    let cleared = store.load()
    #expect(cleared.status == .absent)
    #expect(cleared.serialized == nil)
}

@Test func macStage1StateStoreReportsDiskAndEncodingFailures() throws {
    let dir = FileManager.default.temporaryDirectory.appendingPathComponent("stage1-fail-\(UUID().uuidString)", isDirectory: true)
    defer { try? FileManager.default.removeItem(at: dir) }
    try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)

    let dirStore = MacStage1StateStore(fileURL: dir)
    #expect(dirStore.load().status == .failed)
    #expect(!dirStore.save(serialized: #"{"v":1,"entries":[]}"#))

    let parentFile = dir.appendingPathComponent("blocking-file")
    try Data("x".utf8).write(to: parentFile)
    let blockedStore = MacStage1StateStore(fileURL: parentFile.appendingPathComponent("state.json"))
    #expect(!blockedStore.save(serialized: #"{"v":1,"entries":[]}"#))

    let badUtf8File = dir.appendingPathComponent("bad-utf8.json")
    try Data([0xFF, 0xFE]).write(to: badUtf8File)
    let badUtf8Store = MacStage1StateStore(fileURL: badUtf8File)
    #expect(badUtf8Store.load().status == .failed)
}

@MainActor
@Test func stage1ActionTimesOutCleanlyWhenOwnerNeverReplies() async {
    let owner = SilentStage1Owner()
    let store = FakeDriveRefreshStore(token: "refresh-token")
    let remote = FakeDriveRemote()
    let drive = DriveAuth(
        store: store,
        marker: FakeDriveSignedOutMarker(),
        remote: remote,
        owner: owner,
        stage1Store: InMemoryStage1StateStore(),
        operationTimeout: .milliseconds(50)
    )
    await drive.restore()
    #expect(drive.signedIn)

    await drive.leaveTestNote()
    #expect(drive.status == "failed")
    #expect(drive.signedIn)
    #expect(!drive.busy)
}

@MainActor
private final class SilentStage1Owner: @preconcurrency Stage1OwnerPort {
    var busy: Bool { false }

    func enter(
        work: @escaping () -> Void,
        done: @escaping () -> Void,
        failed: @escaping (String) -> Void,
        closed: @escaping () -> Void
    ) {}

    func detached(
        work: @escaping () -> Void,
        commit: @escaping () -> Void,
        deliver: @escaping () -> Void,
        closed: @escaping () -> Void
    ) {}

    func recover(work: @escaping () -> Void, done: @escaping () -> Void) {}
}

@MainActor
private func signInAndFailToRevoke(_ drive: DriveAuth, _ remote: FakeDriveRemote) async {
    remote.exchangeBody = tokens(refresh: "first")
    await signIn(drive)
    #expect(drive.signedIn)
    remote.revokeOutcome = "revoke_unconfirmed"
    await drive.revokeAccess()
    #expect(drive.status == "revoke_unconfirmed")
    #expect(drive.canRetryRevoke)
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
    var check = "account:perm-1"
    private(set) var checks = 0
    var revokeOutcome = "revoked"
    private(set) var revoked: [String] = []

    func exchange(clientId: String, code: String, verifier: String, redirect: String) -> String { exchangeBody }
    func refresh(clientId: String, refreshToken: String) -> String { refreshBody }
    func account(clientId: String, accessToken: String) -> String {
        checks += 1
        return check
    }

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
