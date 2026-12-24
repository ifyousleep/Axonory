import Foundation
import CryptoKit
import VaultCore

private let denied = CocoaError(.fileReadNoPermission)

extension VaultResult {
    func checked() throws -> VaultResult {
        guard status == .ok else {
            throw NSError(domain: "Vault", code: 1, userInfo: [NSLocalizedDescriptionKey:
                (status == .conflict ? "Конфликт файла, пути или ревизии." : "Операция не подтверждена.")
                    + (problem.map { " \($0)" } ?? "")])
        }
        return self
    }
}

final class WorkingBrowser: Browser {
    let vault: WorkingVault
    init(_ vault: WorkingVault) { self.vault = vault }
    var label: String { "Рабочий · " + vault.identity.prefix(8) }
    func list(_ folder: String) throws -> [Item] { try vault.list(folder: folder).checked().items }
    func open(_ path: String) throws -> VaultCore.Document {
        guard let document = try vault.read(path: path).checked().document else { throw denied }
        return document
    }
}

final class PrivateFiles: NSObject, WorkingFiles {
    let identity: String
    private let fd: Int32

    init(_ root: URL) throws {
        identity = root.lastPathComponent
        guard UUID(uuidString: identity)?.uuidString.lowercased() == identity else { throw denied }
        fd = try directory(root.path)
    }

    deinit { close(fd) }

    func digest(text: String) -> String {
        SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    func fetch(name: String) throws -> FileValue { FileValue(text: try get(name: name)) }

    private func get(name: String) throws -> String? {
        guard Paths.shared.validName(name: name) else { throw denied }
        let raw = openat(fd, name, O_RDONLY | O_NOFOLLOW | O_NONBLOCK | O_CLOEXEC)
        if raw < 0 && errno == ENOENT { return nil }
        guard raw >= 0 else { throw denied }
        let handle = FileHandle(fileDescriptor: raw, closeOnDealloc: true)
        defer { try? handle.close() }
        var info = stat()
        guard fstat(raw, &info) == 0, info.st_mode & S_IFMT == S_IFREG, info.st_nlink == 1,
              info.st_size <= 16777216 else { throw denied }
        let bytes = try handle.read(upToCount: 16777217) ?? Data()
        guard bytes.count == info.st_size else { throw denied }
        if name.hasSuffix(".bin") { return bytes.base64EncodedString() }
        let text = String(decoding: bytes, as: UTF8.self)
        guard text.utf8.elementsEqual(bytes) else { throw denied }
        return text
    }

    func put(name: String, expected: String?, value: String?) throws -> Status {
        guard Paths.shared.validName(name: name) else { throw denied }
        func matches(_ text: String?) throws -> Bool {
            try get(name: name).map { Data($0.utf8) } == text.map { Data($0.utf8) }
        }
        if let value {
            guard let data = name.hasSuffix(".bin") ? Data(base64Encoded: value) : Data(value.utf8),
                  data.count <= (name.hasSuffix(".draft") ? 16777216 : 4194304) else { throw denied }
            let temp = "." + UUID().uuidString
            let raw = openat(fd, temp, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0o600)
            guard raw >= 0 else { return .access }
            defer { unlinkat(fd, temp, 0) }
            let handle = FileHandle(fileDescriptor: raw, closeOnDealloc: true)
            try handle.write(contentsOf: data)
            try handle.synchronize()
            try handle.close()
            guard try matches(expected) else { return .conflict }
            if expected != nil && faccessat(fd, name, W_OK, AT_EACCESS) != 0 { return .access }
            guard renameatx_np(fd, temp, fd, name, expected == nil ? UInt32(RENAME_EXCL) : 0) == 0
            else { return .access }
        } else {
            guard name.hasSuffix(".draft"), expected != nil, try matches(expected) else { return .conflict }
            guard unlinkat(fd, name, 0) == 0 else { return .access }
        }
        return try matches(value) ? .ok : .failed
    }
}
