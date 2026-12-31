// Standalone macOS experiment. Never use a default keychain or a real key.
import CryptoKit
import Foundation
import Security

struct Failure: Error {
    let step: String
    let status: OSStatus
}

func check(_ status: OSStatus, _ step: String, expecting expected: OSStatus = errSecSuccess) throws {
    guard status == expected else { throw Failure(step: step, status: status) }
}

func adHocProbe() throws {
    let query: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "org.axonory.experiment.e2ee." + UUID().uuidString,
        kSecAttrAccount as String: "probe",
        kSecUseDataProtectionKeychain as String: true,
        kSecAttrSynchronizable as String: false,
        kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly
    ]
    var add = query
    add[kSecValueData as String] = Curve25519.Signing.PrivateKey().rawRepresentation
    let status = SecItemAdd(add as CFDictionary, nil)
    print("Data Protection add", status)
    if status == errSecSuccess {
        try check(SecItemDelete(query as CFDictionary), "Data Protection cleanup")
    }
    try check(status, "ad hoc entitlement", expecting: errSecMissingEntitlement)
}

func worker(_ action: String, directory: URL, password: String) throws {
    var opened: SecKeychain?
    try check(SecKeychainOpen(directory.appendingPathComponent("probe.keychain").path, &opened), "open")
    guard let chain = opened else { throw Failure(step: "no keychain", status: errSecParam) }
    try check(SecKeychainUnlock(chain, UInt32(password.utf8.count), password, true), "unlock")
    let service = "org.axonory.experiment.e2ee"
    let length = UInt32(service.utf8.count)
    let witness = directory.appendingPathComponent("digest")
    func find(_ size: UnsafeMutablePointer<UInt32>?, _ data: UnsafeMutablePointer<UnsafeMutableRawPointer?>?,
              _ item: UnsafeMutablePointer<SecKeychainItem?>?) -> OSStatus {
        SecKeychainFindGenericPassword(chain, length, service, 4, "pair", size, data, item)
    }
    switch action {
    case "absent":
        try check(find(nil, nil, nil), action, expecting: errSecItemNotFound)
    case "add", "duplicate":
        let keys = Curve25519.Signing.PrivateKey().rawRepresentation +
            Curve25519.KeyAgreement.PrivateKey().rawRepresentation
        if action == "add" {
            try Data(SHA256.hash(data: keys)).write(to: witness)
        }
        let status = keys.withUnsafeBytes {
            SecKeychainAddGenericPassword(chain, length, service, 4, "pair", UInt32($0.count), $0.baseAddress!, nil)
        }
        try check(status, action, expecting: action == "add" ? errSecSuccess : errSecDuplicateItem)
    case "delete":
        var item: SecKeychainItem?
        try check(find(nil, nil, &item), "lookup")
        guard let item else { throw Failure(step: action, status: errSecItemNotFound) }
        try check(SecKeychainItemDelete(item), action)
    case "locked", "read":
        if action == "locked" { try check(SecKeychainLock(chain), "lock") }
        var size: UInt32 = 0
        var bytes: UnsafeMutableRawPointer?
        let status = find(&size, &bytes, nil)
        defer { if let bytes { SecKeychainItemFreeContent(nil, bytes) } }
        if action == "locked" {
            print("Locked read", status)
            guard status == errSecAuthFailed || status == errSecInteractionNotAllowed else {
                throw Failure(step: action, status: status)
            }
            guard bytes == nil else { throw Failure(step: "unexpected data", status: status) }
            return
        }
        try check(status, "read")
        guard let bytes, size == 64 else { throw Failure(step: "size", status: errSecDecode) }
        let keys = Data(bytes: bytes, count: Int(size))
        guard try Data(contentsOf: witness) == Data(SHA256.hash(data: keys)) else {
            throw Failure(step: "digest", status: errSecDecode)
        }
        let signing = try Curve25519.Signing.PrivateKey(rawRepresentation: keys.prefix(32))
        let agreement = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: keys.suffix(32))
        let message = agreement.publicKey.rawRepresentation
        guard try signing.publicKey.isValidSignature(signing.signature(for: message), for: message) else {
            throw Failure(step: "signature", status: errSecDecode)
        }
    default: throw Failure(step: "action", status: errSecParam)
    }
    // Simulate losing the result immediately after a successful operation.
    if interrupted.contains(action) { kill(getpid(), SIGKILL) }
}

func workspace(_ id: UUID) -> URL {
    FileManager.default.temporaryDirectory.appendingPathComponent("e2ee-" + id.uuidString)
}

let interrupted = ["add", "read", "delete"]

func run() throws {
    let id = UUID()
    let directory = workspace(id)
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false,
                                            attributes: [.posixPermissions: 0o700])
    defer {
        do { try FileManager.default.removeItem(at: directory) }
        catch { print("Temporary directory cleanup failed"); exit(1) }
    }
    let password = UUID().uuidString
    var created: SecKeychain?
    try check(SecKeychainCreate(directory.appendingPathComponent("probe.keychain").path,
                                UInt32(password.utf8.count), password, false, nil, &created), "create")
    guard let chain = created else { throw Failure(step: "create", status: errSecParam) }
    defer {
        if SecKeychainDelete(chain) != errSecSuccess {
            print("Keychain cleanup failed")
            exit(1)
        }
    }
    for action in ["absent", "add", "duplicate", "read", "locked", "read", "delete", "absent"] {
        let child = Process()
        child.executableURL = URL(fileURLWithPath: CommandLine.arguments[0])
        child.arguments = [action, id.uuidString]
        child.environment = ["E2EE_TEST_PASSWORD": password, "TMPDIR": FileManager.default.temporaryDirectory.path]
        try child.run()
        child.waitUntilExit()
        let killed = interrupted.contains(action)
        guard child.terminationReason == (killed ? .uncaughtSignal : .exit),
              child.terminationStatus == (killed ? SIGKILL : 0) else {
            throw Failure(step: action, status: child.terminationStatus)
        }
        print(action, killed ? "SIGKILL" : "OK")
    }
}

do {
    try check(SecKeychainSetUserInteractionAllowed(false), "disable UI")
    let args = CommandLine.arguments
    if args.count == 3, let id = UUID(uuidString: args[2]),
       let password = ProcessInfo.processInfo.environment["E2EE_TEST_PASSWORD"] {
        try worker(args[1], directory: workspace(id), password: password)
    } else if args.count == 1 {
        try adHocProbe()
        try run()
        print("Cleanup OK")
    } else { exit(2) }
} catch {
    print(error)
    exit(1)
}
