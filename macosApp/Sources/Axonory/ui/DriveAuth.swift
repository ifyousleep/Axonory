import AppKit
import AuthenticationServices
import Foundation
import VaultCore

enum DrivePersistence { case keychain, memory }

@MainActor
@Observable
final class DriveAuth: NSObject, ASWebAuthenticationPresentationContextProviding {
    var signedIn = false
    var busy = false
    var status = ""
    var persistence = DrivePersistence.memory
    private(set) var clientId: String?
    private var accessToken: String?
    private var refreshToken: String?
    private var account: String?
    private var session: ASWebAuthenticationSession?

    override init() {
        clientId = MacOAuthConfig.clientId()
        super.init()
        restore()
    }

    var available: Bool { !MacOAuthConfig.unavailable(clientId) }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        NSApp.keyWindow ?? NSApp.windows.first ?? ASPresentationAnchor()
    }

    func signIn() {
        guard let clientId, available, !busy else {
            status = "unavailable"
            return
        }
        busy = true
        status = ""
        let verifier = DriveStage1.shared.newPkceVerifier()
        let challenge = DriveStage1.shared.pkceChallenge(verifier: verifier)
        let state = DriveStage1.shared.newState()
        let redirect = DriveStage1.shared.macosRedirect(clientId: clientId)
        guard let scheme = redirect.split(separator: ":").first.map(String.init),
              let url = URL(string: DriveStage1.shared.authUrl(clientId: clientId, redirectUri: redirect, challenge: challenge, state: state))
        else {
            busy = false
            status = "failed"
            return
        }
        let auth = ASWebAuthenticationSession(url: url, callbackURLScheme: scheme) { [weak self] callback, error in
            Task { @MainActor in
                await self?.finish(callback: callback, error: error, verifier: verifier, state: state, redirect: redirect)
            }
        }
        auth.presentationContextProvider = self
        auth.prefersEphemeralWebBrowserSession = false
        session = auth
        if !auth.start() {
            busy = false
            status = "failed"
        }
    }

    func signOut() {
        accessToken = nil
        refreshToken = nil
        account = nil
        signedIn = false
        status = ""
        DriveKeychain.deleteRefreshToken()
        persistence = .memory
    }

    func roundTrip() async {
        busy = true
        status = ""
        defer { busy = false }
        guard let clientId, let token = await currentAccessToken(), let account else {
            status = "signed_out"
            signedIn = false
            return
        }
        let note = "axonory-stage1-\(Int(Date().timeIntervalSince1970))"
        let result = await Task.detached {
            DriveStage1.shared.roundTrip(clientId: clientId, account: account, accessToken: token, note: note)
        }.value
        status = result
        if result == "authorization" {
            signOut()
            status = "authorization"
        }
    }

    private func restore() {
        guard available else { return }
        if let stored = DriveKeychain.loadRefreshToken() {
            refreshToken = stored
            persistence = .keychain
            Task { await refreshFromStore() }
        }
    }

    private func refreshFromStore() async {
        busy = true
        defer { busy = false }
        if await currentAccessToken() != nil, account != nil {
            signedIn = true
        }
    }

    private func finish(callback: URL?, error: Error?, verifier: String, state: String, redirect: String) async {
        defer { busy = false }
        if error != nil || callback == nil {
            status = "failed"
            return
        }
        let code = DriveStage1.shared.redirectCode(url: callback!.absoluteString, expectedState: state)
        guard !code.isEmpty, let clientId else {
            status = "failed"
            return
        }
        let form = DriveStage1.shared.exchangeForm(clientId: clientId, code: code, verifier: verifier, redirectUri: redirect)
        guard let body = await postToken(form) else {
            status = "failed"
            return
        }
        await accept(body, clientId: clientId)
    }

    private func accept(_ body: String, clientId: String) async {
        let error = DriveStage1.shared.tokenError(body: body)
        if error == "invalid_grant" {
            signOut()
            status = "authorization"
            return
        }
        let access = DriveStage1.shared.accessTokenFromJson(body: body)
        guard !access.isEmpty else {
            status = "failed"
            return
        }
        accessToken = access
        let refresh = DriveStage1.shared.refreshTokenFromJson(body: body)
        if !refresh.isEmpty {
            refreshToken = refresh
            persistence = DriveKeychain.saveRefreshToken(refresh) ? .keychain : .memory
        }
        let verified = await Task.detached {
            DriveStage1.shared.verifiedAccount(clientId: clientId, accessToken: access)
        }.value
        if verified.isEmpty {
            signOut()
            status = "failed"
            return
        }
        account = verified
        signedIn = true
        status = persistence == .memory && refreshToken != nil ? "memory" : ""
    }

    private func currentAccessToken() async -> String? {
        if let accessToken { return accessToken }
        guard let clientId, let refreshToken else { return nil }
        let form = DriveStage1.shared.refreshForm(clientId: clientId, refreshToken: refreshToken)
        guard let body = await postToken(form) else { return nil }
        if DriveStage1.shared.tokenError(body: body) == "invalid_grant" {
            signOut()
            status = "authorization"
            return nil
        }
        let access = DriveStage1.shared.accessTokenFromJson(body: body)
        guard !access.isEmpty else { return nil }
        accessToken = access
        if account == nil {
            account = await Task.detached {
                DriveStage1.shared.verifiedAccount(clientId: clientId, accessToken: access)
            }.value.nilIfEmpty
        }
        signedIn = account != nil
        return accessToken
    }

    private func postToken(_ form: String) async -> String? {
        guard let url = URL(string: "https://oauth2.googleapis.com/token") else { return nil }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data(form.utf8)
        do {
            let (data, _) = try await URLSession.shared.data(for: request)
            return String(data: data, encoding: .utf8)
        } catch {
            return nil
        }
    }
}

private extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
}
