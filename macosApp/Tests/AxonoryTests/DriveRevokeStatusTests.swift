import Testing

@testable import Axonory

@Test func confirmedRevokeClearsRetry() {
    let session = DriveRevokeSession.apply("revoked")
    #expect(session.status == "revoked")
    #expect(!session.signedIn)
    #expect(!session.canRetry)
}

@Test func alreadyRevokedIsSuccessWithNote() {
    let session = DriveRevokeSession.apply("already_revoked")
    #expect(session.status == "already_revoked")
    #expect(!session.signedIn)
    #expect(!session.canRetry)
}

@Test func unconfirmedRevokeClearsLocallyAndOffersRetry() {
    let session = DriveRevokeSession.apply("revoke_unconfirmed")
    #expect(session.status == "revoke_unconfirmed")
    #expect(!session.signedIn)
    #expect(session.canRetry)
}
