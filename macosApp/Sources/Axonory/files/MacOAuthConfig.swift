import Foundation

enum MacOAuthConfig {
    static let defaultClientId = "763644984812-0m1ersqnq9tc4mdijmtl64viefsir9c5.apps.googleusercontent.com"

    static func clientId(
        environment: [String: String] = ProcessInfo.processInfo.environment,
        info: [String: Any]? = Bundle.main.infoDictionary,
        fileText: String? = nil
    ) -> String? {
        if let override = environment["AXONORY_MACOS_OAUTH_CLIENT_ID"] {
            return trimmed(override)
        }
        if let bundled = info?["AXONORYMacOSOAuthClientID"] as? String, let value = trimmed(bundled) {
            return value
        }
        if let fromFile = trimmed(property(fileText, key: "macos.clientId")) {
            return fromFile
        }
        return defaultClientId
    }

    static func unavailable(_ clientId: String?) -> Bool {
        trimmed(clientId) == nil
    }

    private static func trimmed(_ raw: String?) -> String? {
        let value = raw?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return value.isEmpty ? nil : value
    }

    private static func property(_ text: String?, key: String) -> String? {
        guard let text else { return nil }
        for line in text.split(whereSeparator: \.isNewline) {
            let trimmedLine = line.trimmingCharacters(in: .whitespaces)
            if trimmedLine.isEmpty || trimmedLine.hasPrefix("#") { continue }
            let parts = trimmedLine.split(separator: "=", maxSplits: 1)
            if parts.count == 2 && parts[0] == key { return String(parts[1]) }
        }
        return nil
    }
}
