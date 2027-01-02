import CryptoKit
import Foundation
import Security
import VaultCore

/// The cryptography of the sync format on macOS. Tink does the same on Android, and one contract checks both.
/// Nothing here logs, and a refusal says only that it happened.
final class CryptoKitPrimitives: SyncPrimitives {
    private static let keyBytes = 32
    private static let derivedLimit = 255 * SHA256.byteCount

    func randomBytes(size: Int32) -> KotlinByteArray? {
        guard size > 0 else { return nil }
        var bytes = Data(count: Int(size))
        let status = bytes.withUnsafeMutableBytes { buffer in
            buffer.baseAddress.map { SecRandomCopyBytes(kSecRandomDefault, buffer.count, $0) } ?? errSecParam
        }
        return status == errSecSuccess ? bytes.kotlin : nil
    }

    func hkdfSha256(secret: KotlinByteArray, salt: KotlinByteArray, info: KotlinByteArray, size: Int32) -> KotlinByteArray? {
        guard size > 0, size <= Self.derivedLimit else { return nil }
        return HKDF<SHA256>.deriveKey(
            inputKeyMaterial: SymmetricKey(data: secret.data), salt: salt.data, info: info.data, outputByteCount: Int(size)
        ).withUnsafeBytes { Data($0).kotlin }
    }

    /// CryptoKit draws the nonce. Its combined form is the layout of the format: nonce, ciphertext, tag.
    func seal(key: KotlinByteArray, plain: KotlinByteArray, associated: KotlinByteArray) -> KotlinByteArray? {
        guard key.size == Self.keyBytes else { return nil }
        let box = try? AES.GCM.seal(plain.data, using: SymmetricKey(data: key.data), authenticating: associated.data)
        return box?.combined?.kotlin
    }

    func open(key: KotlinByteArray, sealed: KotlinByteArray, associated: KotlinByteArray) -> KotlinByteArray? {
        guard key.size == Self.keyBytes, let box = try? AES.GCM.SealedBox(combined: sealed.data) else { return nil }
        return (try? AES.GCM.open(box, using: SymmetricKey(data: key.data), authenticating: associated.data))?.kotlin
    }
}

extension KotlinByteArray {
    fileprivate var data: Data {
        var data = Data(count: Int(size))
        for index in 0..<size { data[Int(index)] = UInt8(bitPattern: get(index: index)) }
        return data
    }
}

extension Data {
    fileprivate var kotlin: KotlinByteArray {
        let bytes = KotlinByteArray(size: Int32(count))
        for (index, byte) in enumerated() { bytes.set(index: Int32(index), value: Int8(bitPattern: byte)) }
        return bytes
    }
}
