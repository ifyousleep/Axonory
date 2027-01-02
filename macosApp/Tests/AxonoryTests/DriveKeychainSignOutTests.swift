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
    #expect(DriveKeychainDeletion.confirmed(status: errSecItemNotFound, remaining: nil))
    #expect(DriveKeychainDeletion.confirmed(status: errSecSuccess, remaining: nil))
    #expect(!DriveKeychainDeletion.confirmed(status: errSecItemNotFound, remaining: "refresh-token"))
    #expect(!DriveKeychainDeletion.confirmed(status: errSecAuthFailed, remaining: nil))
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

final class FakeDriveRefreshStore: DriveRefreshStore {
    var token: String?
    var failDelete = false
    var loadCount = 0

    init(token: String?) {
        self.token = token
    }

    func saveRefreshToken(_ token: String) -> Bool {
        guard deleteRefreshToken() else { return false }
        self.token = token
        return loadRefreshToken() == token
    }

    func loadRefreshToken() -> String? {
        loadCount += 1
        return token
    }

    func deleteRefreshToken() -> Bool {
        if failDelete { return false }
        token = nil
        return loadRefreshToken() == nil
    }
}

final class FakeDriveSignedOutMarker: DriveSignedOutMarker {
    var isSignedOut = false
}
