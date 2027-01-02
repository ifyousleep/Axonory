import Foundation
import Security

protocol DriveRefreshStore: AnyObject {
    func saveRefreshToken(_ token: String) -> Bool
    func loadRefreshToken() -> String?
    /// `errSecSuccess` and `errSecItemNotFound` are success only when a read-back finds no item.
    func deleteRefreshToken() -> Bool
}

protocol DriveSignedOutMarker: AnyObject {
    var isSignedOut: Bool { get set }
}

enum DriveKeychainDeletion {
    static func confirmed(status: OSStatus, remaining: String?) -> Bool {
        (status == errSecSuccess || status == errSecItemNotFound) && remaining == nil
    }
}

/// Legacy file-based login Keychain.
///
/// This path does **not** use the Data Protection Keychain. `kSecAttrAccessible*` values,
/// `ThisDeviceOnly`, and access groups do not apply here and are not set. The store is the
/// user's login keychain file. It is unlocked with the login session, is not hardware-bound,
/// and an ad-hoc signed build gets no entitlement-backed guarantee. Callers must store, read
/// back, and compare; if that fails, keep the refresh token in memory only.
final class DriveKeychainStore: DriveRefreshStore {
    static let service = "com.ifyou.axonory.drive"
    static let account = "refresh"

    func saveRefreshToken(_ token: String) -> Bool {
        guard deleteRefreshToken() else { return false }
        let payload = Data(token.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: Self.service,
            kSecAttrAccount as String: Self.account,
            kSecValueData as String: payload,
        ]
        guard SecItemAdd(query as CFDictionary, nil) == errSecSuccess else { return false }
        return loadRefreshToken() == token
    }

    func loadRefreshToken() -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: Self.service,
            kSecAttrAccount as String: Self.account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    func deleteRefreshToken() -> Bool {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: Self.service,
            kSecAttrAccount as String: Self.account,
        ]
        let status = SecItemDelete(query as CFDictionary)
        return DriveKeychainDeletion.confirmed(status: status, remaining: loadRefreshToken())
    }
}

final class DriveDefaultsMarker: DriveSignedOutMarker {
    static let key = "drive.signedOut"
    private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    var isSignedOut: Bool {
        get { defaults.bool(forKey: Self.key) }
        set { defaults.set(newValue, forKey: Self.key) }
    }
}
