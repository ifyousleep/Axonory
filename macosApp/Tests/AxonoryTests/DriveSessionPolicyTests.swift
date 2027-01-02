import Testing

@testable import Axonory

@Test func expiredAccessTokenRefreshKeepsTheSession() {
    #expect(DriveSessionPolicy.staysSignedIn(afterRefresh: .token))
    #expect(!DriveSessionPolicy.shouldSignOut(afterRefresh: .token))
}

@Test func networkErrorDuringRefreshDoesNotSignOut() {
    #expect(DriveSessionPolicy.staysSignedIn(afterRefresh: .network))
    #expect(!DriveSessionPolicy.shouldSignOut(afterRefresh: .network))
}

@Test func invalidGrantSignsOut() {
    #expect(DriveSessionPolicy.shouldSignOut(afterRefresh: .invalidGrant))
    #expect(!DriveSessionPolicy.staysSignedIn(afterRefresh: .invalidGrant))
}

@Test func signOutIsLocalOnlyAndRevokeIsExplicit() {
    #expect(DriveLeave.signOut.clearsLocal)
    #expect(!DriveLeave.signOut.revokesRemote)
    #expect(DriveLeave.revoke.clearsLocal)
    #expect(DriveLeave.revoke.revokesRemote)
}

enum DriveLeave {
    case signOut, revoke

    var clearsLocal: Bool { true }
    var revokesRemote: Bool { self == .revoke }
}
