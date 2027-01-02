import AuthenticationServices
import Foundation

@MainActor
protocol DriveWebAuthSession: AnyObject {
    func start() -> Bool
}

@MainActor
protocol DriveWebAuthSessionFactory {
    func makeSession(
        url: URL,
        callbackURLScheme: String,
        presentationContextProvider: ASWebAuthenticationPresentationContextProviding,
        completion: @escaping @Sendable (URL?, (any Error)?) -> Void
    ) -> any DriveWebAuthSession
}

/// Builds a `@Sendable` AuthenticationServices completion that is not inferred `@MainActor`.
/// Safari may invoke the handler on a background queue; the hop to the main actor happens inside.
enum DriveWebAuth {
    static func mainActorCompletion(
        _ body: @escaping @MainActor @Sendable (URL?, (any Error)?) async -> Void
    ) -> @Sendable (URL?, (any Error)?) -> Void {
        { callback, error in
            Task { @MainActor in
                await body(callback, error)
            }
        }
    }
}

@MainActor
final class LiveDriveWebAuthSessionFactory: DriveWebAuthSessionFactory {
    func makeSession(
        url: URL,
        callbackURLScheme: String,
        presentationContextProvider: ASWebAuthenticationPresentationContextProviding,
        completion: @escaping @Sendable (URL?, (any Error)?) -> Void
    ) -> any DriveWebAuthSession {
        LiveDriveWebAuthSession(
            url: url,
            callbackURLScheme: callbackURLScheme,
            presentationContextProvider: presentationContextProvider,
            completion: completion
        )
    }
}

@MainActor
final class LiveDriveWebAuthSession: DriveWebAuthSession {
    private let session: ASWebAuthenticationSession

    init(
        url: URL,
        callbackURLScheme: String,
        presentationContextProvider: ASWebAuthenticationPresentationContextProviding,
        completion: @escaping @Sendable (URL?, (any Error)?) -> Void
    ) {
        let handler: @Sendable (URL?, (any Error)?) -> Void = { callback, error in
            completion(callback, error)
        }
        let session = ASWebAuthenticationSession(
            url: url,
            callbackURLScheme: callbackURLScheme,
            completionHandler: handler
        )
        session.presentationContextProvider = presentationContextProvider
        session.prefersEphemeralWebBrowserSession = false
        self.session = session
    }

    func start() -> Bool {
        session.start()
    }
}
