// A line protocol around the library calls. No cryptographic construction lives here.
// Request: operation and hex arguments, "-" for empty. Answer: "ok <hex>…", "no" for a refusal, "bad <reason>" for misuse.
// Synthetic keys only: secrets travel over the pipe in the clear.
import Crypto
import Foundation

struct Misuse: Error { let reason: String }

func decode(_ text: Substring) throws -> Data {
    if text == "-" { return Data() }
    let digits = Array(text.utf8)
    guard digits.count.isMultiple(of: 2) else { throw Misuse(reason: "hex") }
    func value(_ digit: UInt8) throws -> UInt8 {
        switch digit {
        case 48...57: return digit - 48
        case 97...102: return digit - 87
        default: throw Misuse(reason: "hex")
        }
    }
    var bytes = Data(capacity: digits.count / 2)
    for index in stride(from: 0, to: digits.count, by: 2) {
        bytes.append(try value(digits[index]) << 4 | value(digits[index + 1]))
    }
    return bytes
}

func encode(_ bytes: Data) -> String {
    if bytes.isEmpty { return "-" }
    let digits = Array("0123456789abcdef".utf8)
    var text = [UInt8]()
    text.reserveCapacity(bytes.count * 2)
    for byte in bytes {
        text.append(digits[Int(byte >> 4)])
        text.append(digits[Int(byte & 15)])
    }
    return String(decoding: text, as: UTF8.self)
}

typealias Agreement = Curve25519.KeyAgreement
typealias Signing = Curve25519.Signing

/// RFC 9180 identifiers: KDF 1 to 3, AEAD 1 to 3. The KEM is always DHKEM(X25519, HKDF-SHA256).
func suite(_ identifiers: Data) throws -> HPKE.Ciphersuite {
    guard identifiers.count == 2 else { throw Misuse(reason: "suite") }
    let kdfs: [UInt8: HPKE.KDF] = [1: .HKDF_SHA256, 2: .HKDF_SHA384, 3: .HKDF_SHA512]
    let aeads: [UInt8: HPKE.AEAD] = [1: .AES_GCM_128, 2: .AES_GCM_256, 3: .chaChaPoly]
    guard let kdf = kdfs[identifiers.first!], let aead = aeads[identifiers.last!] else { throw Misuse(reason: "suite") }
    return HPKE.Ciphersuite(kem: .Curve25519_HKDF_SHA256, kdf: kdf, aead: aead)
}

func backend() -> String {
    #if canImport(CryptoKit)
        return "cryptokit"
    #else
        return "swift-crypto-boringssl"
    #endif
}

func perform(_ operation: Substring, _ a: [Data]) throws -> [Data] {
    func need(_ count: Int) throws {
        guard a.count == count else { throw Misuse(reason: "arguments") }
    }
    switch operation {
    case "backend":
        return [Data(backend().utf8)]
    case "hkdf":  // key material, salt, info, length as two bytes
        try need(4)
        let size = Int(a[3].first!) << 8 | Int(a[3].last!)
        let key = HKDF<SHA256>.deriveKey(
            inputKeyMaterial: SymmetricKey(data: a[0]), salt: a[1], info: a[2], outputByteCount: size)
        return [key.withUnsafeBytes { Data($0) }]
    case "x25519-generate":
        return [Agreement.PrivateKey().rawRepresentation]
    case "x25519-public":
        try need(1)
        return [try Agreement.PrivateKey(rawRepresentation: a[0]).publicKey.rawRepresentation]
    case "x25519":  // private, public
        try need(2)
        let secret = try Agreement.PrivateKey(rawRepresentation: a[0])
            .sharedSecretFromKeyAgreement(with: Agreement.PublicKey(rawRepresentation: a[1]))
        return [secret.withUnsafeBytes { Data($0) }]
    case "ed25519-generate":
        return [Signing.PrivateKey().rawRepresentation]
    case "ed25519-public":
        try need(1)
        return [try Signing.PrivateKey(rawRepresentation: a[0]).publicKey.rawRepresentation]
    case "ed25519-sign":  // seed, message
        try need(2)
        return [try Signing.PrivateKey(rawRepresentation: a[0]).signature(for: a[1])]
    case "ed25519-verify":  // public, message, signature
        try need(3)
        guard try Signing.PublicKey(rawRepresentation: a[0]).isValidSignature(a[2], for: a[1]) else {
            throw CryptoKitError.authenticationFailure
        }
        return []
    case "hpke-seal":  // suite, public, info, associated data, plaintext
        try need(5)
        var sender = try HPKE.Sender(
            recipientKey: Agreement.PublicKey(rawRepresentation: a[1]), ciphersuite: suite(a[0]), info: a[2])
        let sealed = try sender.seal(a[4], authenticating: a[3])
        return [sender.encapsulatedKey, sealed]
    case "hpke-open", "hpke-steps":  // suite, private, info, encapsulated key, pairs of associated data and ciphertext
        guard a.count >= 6, a.count.isMultiple(of: 2) else { throw Misuse(reason: "arguments") }
        var recipient = try HPKE.Recipient(
            privateKey: Agreement.PrivateKey(rawRepresentation: a[1]), ciphersuite: suite(a[0]), info: a[2],
            encapsulatedKey: a[3])
        let steps = stride(from: 4, to: a.count, by: 2)
        if operation == "hpke-open" { return try steps.map { try recipient.open(a[$0 + 1], authenticating: a[$0]) } }
        // Every step answers for itself: one and the plaintext, or zero. A refused step must not move the sequence.
        return steps.map { step in
            (try? recipient.open(a[step + 1], authenticating: a[step])).map { Data([1]) + $0 } ?? Data([0])
        }
    case "aes-gcm-seal":  // key, associated data, plaintext. Answers nonce, ciphertext and tag in one piece
        try need(3)
        return [try AES.GCM.seal(a[2], using: SymmetricKey(data: a[0]), authenticating: a[1]).combined!]
    case "aes-gcm-open":  // key, associated data, nonce with ciphertext and tag
        try need(3)
        return [try AES.GCM.open(AES.GCM.SealedBox(combined: a[2]), using: SymmetricKey(data: a[0]), authenticating: a[1])]
    default:
        throw Misuse(reason: "operation")
    }
}

while let line = readLine() {
    let words = line.split(separator: " ")
    do {
        guard let operation = words.first else { throw Misuse(reason: "empty") }
        let answer = try perform(operation, words.dropFirst().map(decode))
        print((["ok"] + answer.map(encode)).joined(separator: " "))
    } catch let misuse as Misuse {
        print("bad \(misuse.reason)")
    } catch {
        print("no")
    }
    fflush(nil)
}
