import AuthenticationServices
import Foundation
import Testing

@testable import Axonory

@MainActor
@Test func authSessionCompletionFromBackgroundQueueUpdatesMainActorState() async {
    let factory = FakeDriveWebAuthSessionFactory()
    let drive = DriveAuth(
        store: FakeDriveRefreshStore(token: nil),
        marker: FakeDriveSignedOutMarker(),
        sessions: factory
    )
    drive.signIn()
    #expect(drive.busy)
    #expect(factory.started)

    await factory.waitUntilCompleted()
    #expect(factory.completedOnMainThread == false)

    for _ in 0..<50 {
        if !drive.busy { break }
        try? await Task.sleep(for: .milliseconds(20))
    }
    #expect(!drive.busy)
    #expect(drive.status == "failed")
    #expect(!drive.signedIn)
}

@Test func sendableAuthCompletionCanRunOnABackgroundQueue() async {
    let finished = DispatchSemaphore(value: 0)
    let completion = DriveWebAuth.mainActorCompletion { _, _ in
        finished.signal()
    }
    DispatchQueue.global().async {
        completion(nil, nil)
    }
    await withCheckedContinuation { continuation in
        DispatchQueue.global().async {
            finished.wait()
            continuation.resume()
        }
    }
}

@MainActor
final class FakeDriveWebAuthSessionFactory: DriveWebAuthSessionFactory {
    private(set) var started = false
    private(set) var completedOnMainThread: Bool?
    private var completion: (@Sendable (URL?, (any Error)?) -> Void)?
    private var completedWaiters: [CheckedContinuation<Void, Never>] = []

    func makeSession(
        url: URL,
        callbackURLScheme: String,
        presentationContextProvider: ASWebAuthenticationPresentationContextProviding,
        completion: @escaping @Sendable (URL?, (any Error)?) -> Void
    ) -> any DriveWebAuthSession {
        self.completion = completion
        return FakeDriveWebAuthSession(factory: self)
    }

    func startFromBackground() {
        started = true
        let completion = self.completion
        DispatchQueue.global().async {
            let onMain = Thread.isMainThread
            completion?(nil, NSError(domain: "axonory.drive.auth.test", code: 1))
            Task { @MainActor in
                self.finish(onMain: onMain)
            }
        }
    }

    func waitUntilCompleted() async {
        if completedOnMainThread != nil { return }
        await withCheckedContinuation { continuation in
            if completedOnMainThread != nil {
                continuation.resume()
            } else {
                completedWaiters.append(continuation)
            }
        }
    }

    private func finish(onMain: Bool) {
        completedOnMainThread = onMain
        let waiters = completedWaiters
        completedWaiters = []
        for waiter in waiters {
            waiter.resume()
        }
    }
}

@MainActor
final class FakeDriveWebAuthSession: DriveWebAuthSession {
    private let factory: FakeDriveWebAuthSessionFactory

    init(factory: FakeDriveWebAuthSessionFactory) {
        self.factory = factory
    }

    func start() -> Bool {
        factory.startFromBackground()
        return true
    }
}
