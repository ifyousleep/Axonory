import Foundation
import Security

/// Result of `SecItemCopyMatching`. Only `.absent` (`errSecItemNotFound`) means the item is gone.
enum DriveKeychainRead: Equatable {
    case present(String)
    case absent
    case failure(OSStatus)
}

/// Outcome of store-and-read-back. `.unknown` means a write may have succeeded.
enum DriveRefreshSave: Equatable {
    case keychain
    case memory
    case unknown
}

protocol DriveRefreshStore: AnyObject {
    func saveRefreshToken(_ token: String) -> DriveRefreshSave
    func loadRefreshToken() -> DriveKeychainRead
    /// True only when the delete status is success or not-found **and** a read-back is `.absent`.
    func deleteRefreshToken() -> Bool
}

protocol DriveSignedOutMarker: AnyObject {
    var isSignedOut: Bool { get set }
}

enum DriveKeychainDeletion {
    static func confirmed(status: OSStatus, remaining: DriveKeychainRead) -> Bool {
        (status == errSecSuccess || status == errSecItemNotFound) && remaining == .absent
    }
}

/// Legacy file-based login Keychain.
///
/// This path does **not** use the Data Protection Keychain. `kSecAttrAccessible*` values,
/// `ThisDeviceOnly`, and access groups do not apply here and are not set. The store is the
/// user's login keychain file. It is unlocked with the login session, is not hardware-bound,
/// and an ad-hoc signed build gets no entitlement-backed guarantee. Callers must store, read
/// back, and compare; if that fails, keep the refresh token in memory only. A read error is
/// never treated as confirmation that the token is absent.
final class DriveKeychainStore: DriveRefreshStore {
    static let service = "com.ifyou.axonory.drive"
    static let account = "refresh"

    func saveRefreshToken(_ token: String) -> DriveRefreshSave {
        guard deleteRefreshToken() else { return .unknown }
        let payload = Data(token.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: Self.service,
            kSecAttrAccount as String: Self.account,
            kSecValueData as String: payload,
        ]
        _ = SecItemAdd(query as CFDictionary, nil)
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
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: Self.service,
            kSecAttrAccount as String: Self.account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        switch status {
        case errSecSuccess:
            guard let data = item as? Data, let token = String(data: data, encoding: .utf8) else {
                return .failure(errSecDecode)
            }
            return .present(token)
        case errSecItemNotFound:
            return .absent
        default:
            return .failure(status)
        }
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
