import Foundation
import Security
import Testing

@testable import Axonory

@MainActor
@Test func successfulSignOutDoesNotRestoreAfterRelaunch() async {
    let store = FakeDriveRefreshStore(token: "refresh-token")
    let marker = FakeDriveSignedOutMarker()
    let first = DriveAuth(store: store, marker: marker)
    first.signOut()
    #expect(store.token == nil)
    #expect(!marker.isSignedOut)
    #expect(!first.canRetryKeychainDelete)

    let relaunched = DriveAuth(store: store, marker: marker)
    await relaunched.restore()
    #expect(!relaunched.signedIn)
    #expect(store.token == nil)
}

@MainActor
@Test func failedKeychainDeleteSetsMarkerAndDoesNotRestore() async {
    let store = FakeDriveRefreshStore(token: "refresh-token")
    store.failDelete = true
    let marker = FakeDriveSignedOutMarker()
    let first = DriveAuth(store: store, marker: marker)
    first.signOut()
    #expect(store.token == "refresh-token")
    #expect(marker.isSignedOut)
    #expect(first.canRetryKeychainDelete)
    #expect(first.status == "keychain_delete_failed")
    #expect(!first.signedIn)

    let relaunched = DriveAuth(store: store, marker: marker)
    await relaunched.restore()
    #expect(!relaunched.signedIn)
    #expect(marker.isSignedOut)
    #expect(store.token == "refresh-token")
    #expect(relaunched.status == "keychain_delete_failed")
    #expect(!relaunched.signedIn)
}

@MainActor
@Test func nextLaunchRetriesFailedDeleteAndClearsMarker() async {
    let store = FakeDriveRefreshStore(token: "refresh-token")
    store.failDelete = true
    let marker = FakeDriveSignedOutMarker()
    DriveAuth(store: store, marker: marker).signOut()
    #expect(marker.isSignedOut)

    store.failDelete = false
    let relaunched = DriveAuth(store: store, marker: marker)
    await relaunched.restore()
    #expect(store.token == nil)
    #expect(!marker.isSignedOut)
    #expect(!relaunched.canRetryKeychainDelete)
    #expect(!relaunched.signedIn)
}

@Test func itemNotFoundIsSuccessfulDeleteWhenNothingRemains() {
    #expect(DriveKeychainDeletion.confirmed(status: errSecItemNotFound, remaining: .absent))
    #expect(DriveKeychainDeletion.confirmed(status: errSecSuccess, remaining: .absent))
    #expect(!DriveKeychainDeletion.confirmed(status: errSecItemNotFound, remaining: .present("refresh-token")))
    #expect(!DriveKeychainDeletion.confirmed(status: errSecAuthFailed, remaining: .absent))
    #expect(!DriveKeychainDeletion.confirmed(status: errSecSuccess, remaining: .failure(errSecAuthFailed)))
    #expect(!DriveKeychainDeletion.confirmed(status: errSecItemNotFound, remaining: .failure(errSecIO)))
}

@MainActor
@Test func revokeUsesTheSameKeychainDeleteMarker() async {
    let store = FakeDriveRefreshStore(token: "refresh-token")
    store.failDelete = true
    let marker = FakeDriveSignedOutMarker()
    let drive = DriveAuth(store: store, marker: marker)
    await drive.revokeAccess()
    #expect(marker.isSignedOut)
    #expect(drive.canRetryKeychainDelete)
    #expect(drive.status == "keychain_delete_failed")
    #expect(!drive.signedIn)

    let relaunched = DriveAuth(store: store, marker: marker)
    await relaunched.restore()
    #expect(!relaunched.signedIn)
    #expect(store.token == "refresh-token")
}

@MainActor
@Test func invalidGrantUsesTheSameKeychainDeleteMarker() async {
    let store = FakeDriveRefreshStore(token: "refresh-token")
    store.failDelete = true
    let marker = FakeDriveSignedOutMarker()
    let drive = DriveAuth(store: store, marker: marker)
    drive.signOut()
    #expect(DriveSessionPolicy.shouldSignOut(afterRefresh: .invalidGrant))
    #expect(marker.isSignedOut)
    #expect(drive.status == "keychain_delete_failed")

    let relaunched = DriveAuth(store: store, marker: marker)
    await relaunched.restore()
    #expect(!relaunched.signedIn)
    #expect(marker.isSignedOut)
}

@MainActor
@Test func deleteReadBackErrorLeavesDeletionUnconfirmed() async {
    let store = FakeDriveRefreshStore(token: "refresh-token")
    store.failRead = true
    let marker = FakeDriveSignedOutMarker()
    let first = DriveAuth(store: store, marker: marker)
    first.signOut()
    #expect(marker.isSignedOut)
    #expect(first.canRetryKeychainDelete)
    #expect(first.status == "keychain_delete_failed")
    #expect(!first.signedIn)

    let relaunched = DriveAuth(store: store, marker: marker)
    await relaunched.restore()
    #expect(!relaunched.signedIn)
    #expect(marker.isSignedOut)
    #expect(relaunched.canRetryKeychainDelete)
    #expect(relaunched.status == "keychain_delete_failed")
}

@MainActor
@Test func nextLaunchRetriesDeleteAfterReadBackError() async {
    let store = FakeDriveRefreshStore(token: "refresh-token")
    store.failRead = true
    let marker = FakeDriveSignedOutMarker()
    DriveAuth(store: store, marker: marker).signOut()
    #expect(marker.isSignedOut)

    store.failRead = false
    let relaunched = DriveAuth(store: store, marker: marker)
    await relaunched.restore()
    #expect(store.token == nil)
    #expect(!marker.isSignedOut)
    #expect(!relaunched.canRetryKeychainDelete)
    #expect(!relaunched.signedIn)
}

@MainActor
@Test func restoreReadErrorDoesNotRestoreOrClearMarker() async {
    let store = FakeDriveRefreshStore(token: "refresh-token")
    store.failRead = true
    let marker = FakeDriveSignedOutMarker()
    marker.isSignedOut = false
    let drive = DriveAuth(store: store, marker: marker)
    await drive.restore()
    #expect(!drive.signedIn)
    #expect(!marker.isSignedOut)
    #expect(store.token == "refresh-token")
    #expect(drive.status == "keychain_read_failed")
    #expect(drive.persistence == .memory)

    let relaunched = DriveAuth(store: store, marker: marker)
    await relaunched.restore()
    #expect(!relaunched.signedIn)
    #expect(!marker.isSignedOut)
    #expect(store.token == "refresh-token")
    #expect(relaunched.status == "keychain_read_failed")
}

@MainActor
@Test func restoreReadErrorKeepsExistingSignedOutMarker() async {
    let store = FakeDriveRefreshStore(token: "refresh-token")
    store.failDelete = true
    store.failRead = true
    let marker = FakeDriveSignedOutMarker()
    marker.isSignedOut = true
    let drive = DriveAuth(store: store, marker: marker)
    await drive.restore()
    #expect(!drive.signedIn)
    #expect(marker.isSignedOut)
    #expect(store.token == "refresh-token")
    #expect(drive.canRetryKeychainDelete)
    #expect(drive.status == "keychain_delete_failed")
}

@MainActor
@Test func saveReadBackErrorIsUnknownAndBlocksSilentRestore() async {
    let store = FakeDriveRefreshStore(token: nil)
    store.failReadAfterWrite = true
    let marker = FakeDriveSignedOutMarker()
    let first = DriveAuth(store: store, marker: marker)
    first.persistRefreshToken("refresh-token")
    #expect(first.persistence == .memory)
    #expect(marker.isSignedOut)
    #expect(first.canRetryKeychainDelete)
    #expect(first.status == "keychain_save_unknown")
    #expect(store.token == "refresh-token")

    store.failReadAfterWrite = false
    store.failRead = false
    let relaunched = DriveAuth(store: store, marker: marker)
    await relaunched.restore()
    #expect(!relaunched.signedIn)
    #expect(store.token == nil)
    #expect(!marker.isSignedOut)
}

@MainActor
@Test func confirmedAbsentSaveStaysInMemoryWithoutMarker() async {
    let store = FakeDriveRefreshStore(token: nil)
    store.dropWrites = true
    let marker = FakeDriveSignedOutMarker()
    let drive = DriveAuth(store: store, marker: marker)
    drive.persistRefreshToken("refresh-token")
    #expect(drive.persistence == .memory)
    #expect(!marker.isSignedOut)
    #expect(!drive.canRetryKeychainDelete)
    #expect(store.token == nil)

    let relaunched = DriveAuth(store: store, marker: marker)
    await relaunched.restore()
    #expect(!relaunched.signedIn)
    #expect(store.token == nil)
}

final class FakeDriveRefreshStore: DriveRefreshStore {
    var token: String?
    var failDelete = false
    var failRead = false
    var failReadAfterWrite = false
    var dropWrites = false
    var loadCount = 0

    init(token: String?) {
        self.token = token
    }

    func saveRefreshToken(_ token: String) -> DriveRefreshSave {
        guard deleteRefreshToken() else { return .unknown }
        if failReadAfterWrite {
            self.token = token
            failRead = true
            _ = deleteRefreshToken()
            return .unknown
        }
        if !dropWrites {
            self.token = token
        }
        switch loadRefreshToken() {
        case .present(let stored) where stored == token:
            return .keychain
        case .absent:
            return .memory
        case .present, .failure:
            _ = deleteRefreshToken()
            return .unknown
        }
    }

    func loadRefreshToken() -> DriveKeychainRead {
        loadCount += 1
        if failRead { return .failure(errSecAuthFailed) }
        if let token { return .present(token) }
        return .absent
    }

    func deleteRefreshToken() -> Bool {
        if failDelete { return false }
        let previous = token
        token = nil
        let remaining = loadRefreshToken()
        if remaining != .absent {
            token = previous
            return false
        }
        return DriveKeychainDeletion.confirmed(status: errSecSuccess, remaining: remaining)
    }
}

final class FakeDriveSignedOutMarker: DriveSignedOutMarker {
    var isSignedOut = false
}
