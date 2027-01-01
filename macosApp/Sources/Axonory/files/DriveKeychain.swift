import Foundation
import Security

/// Legacy file-based login Keychain.
///
/// This path does **not** use the Data Protection Keychain. `kSecAttrAccessible*` values,
/// `ThisDeviceOnly`, and access groups do not apply here and are not set. The store is the
/// user's login keychain file. It is unlocked with the login session, is not hardware-bound,
/// and an ad-hoc signed build gets no entitlement-backed guarantee. Callers must store, read
/// back, and compare; if that fails, keep the refresh token in memory only.
enum DriveKeychain {
    static let service = "com.ifyou.axonory.drive"
    static let account = "refresh"

    static func saveRefreshToken(_ token: String) -> Bool {
        deleteRefreshToken()
        let payload = Data(token.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecValueData as String: payload,
        ]
        guard SecItemAdd(query as CFDictionary, nil) == errSecSuccess else { return false }
        return loadRefreshToken() == token
    }

    static func loadRefreshToken() -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func deleteRefreshToken() {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
    }
}
