import AppKit
import Testing
import VaultCore

@testable import Axonory

@MainActor
private func signedIn(_ remote: FakeDriveRemote = FakeDriveRemote()) async -> DriveAuth {
    let drive = DriveAuth(
        store: FakeDriveRefreshStore(token: "refresh-token"), marker: FakeDriveSignedOutMarker(), remote: remote,
        owner: ClosedOwner(), stage1Store: InMemoryStage1StateStore(), stage2Store: InMemoryStage1StateStore())
    await drive.restore()
    return drive
}

@MainActor
@Test func aNewRecoveryKeyStaysTheSameUntilTheSessionEnds() async throws {
    let drive = await signedIn()
    let key = try #require(drive.newRecoveryKey(.create))
    #expect(key.filter { $0 != "-" }.count == 27)
    #expect(drive.newRecoveryKey(.create) == key)
    drive.signOut()
    #expect(drive.newRecoveryKey(.create) == nil)
}

@MainActor
@Test func forgettingTheKeyNeedsNoSession() async throws {
    let drive = await signedIn()
    let key = try #require(drive.newRecoveryKey(.create))
    drive.forgetKeys()
    #expect(drive.status == "key_forgotten")
    #expect(drive.signedIn)
    #expect(drive.newRecoveryKey(.create) != key)
}

@MainActor
@Test func aKeyIsCheckedBeforeAnythingIsSent() async {
    let drive = await signedIn()
    await drive.unlock("not a key")
    #expect(drive.status == "key_typo")
    #expect(drive.signedIn)
}

@Test func aCopiedKeyIsMarkedAsASecret() {
    let board = NSPasteboard.withUniqueName()
    defer { board.releaseGlobally() }
    board.setString("before", forType: .string)
    #expect(copyRecoveryKey("SYNTHETIC-KEY", to: board))
    #expect(board.pasteboardItems?.count == 1)
    #expect(board.string(forType: .string) == "SYNTHETIC-KEY")
    #expect(board.types?.contains(.concealed) == true)
}

@Test func everyEncryptedResultHasWords() {
    let results =
        ("key_ready:memory key_changed old_key_left rotated:2 sealed_left:macos:1 sealed_read:android:2 sealed_deleted:3 "
        + "key_forgotten key_needed key_typo key_refused key_exists key_in_use key_conflict note_conflict several_stores no_store "
        + "store_damaged corrupted_object pending_stale").split(separator: " ").map(String.init)
    for result in results {
        #expect(encryptedStatusText(result) != nil, "\(result)")
    }
    #expect(encryptedStatusText("something else") == nil)
}

@Test func cryptoKitRefusesInsteadOfStopping() {
    let primitives = CryptoKitPrimitives()
    let short = KotlinByteArray(size: 5)
    let key = KotlinByteArray(size: 32)
    #expect(primitives.randomBytes(size: 0) == nil)
    #expect(primitives.hkdfSha256(secret: key, salt: short, info: short, size: 8161) == nil)
    #expect(primitives.seal(key: short, plain: short, associated: short) == nil)
    #expect(primitives.open(key: short, sealed: key, associated: short) == nil)
    #expect(primitives.open(key: key, sealed: short, associated: short) == nil)
}

/// Nothing gets through it, so no test reaches Google.
@MainActor
private final class ClosedOwner: @preconcurrency Stage1OwnerPort {
    var busy: Bool { false }

    func enter(
        work: @escaping () -> Void,
        done: @escaping () -> Void,
        failed: @escaping (String) -> Void,
        closed: @escaping () -> Void
    ) { failed("busy") }

    func detached(
        work: @escaping () -> Void,
        commit: @escaping () -> Void,
        deliver: @escaping () -> Void,
        closed: @escaping () -> Void
    ) {}

    func recover(work: @escaping () -> Void, done: @escaping () -> Void) {}
}
