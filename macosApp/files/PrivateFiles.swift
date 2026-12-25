import Foundation
import CryptoKit
import VaultCore

private let denied = CocoaError(.fileReadNoPermission)

extension VaultResult {
    func checked() throws -> VaultResult {
        guard status == .ok else {
            throw NSError(domain: "Vault", code: 1, userInfo: [NSLocalizedDescriptionKey:
                (status == .conflict ? "Конфликт файла, пути или ревизии." : "Операция не подтверждена.")
                    + (problem.map { " " + $0.text } ?? "")])
        }
        return self
    }
}

final class WorkingBrowser: Browser {
    let vault: WorkingVault
    /// The folder of the user. A private vault has none, its files are reachable only through the app.
    let folder: URL?
    init(_ vault: WorkingVault, folder: URL? = nil) { (self.vault, self.folder) = (vault, folder) }
    var identity: String { vault.identity }
    var notes: VaultCore.Notes { vault }
    /// Projects, tasks, the Inbox and the trash of this vault.
    func scenarios() -> BoardController { BoardController(store: vault.store) }
    var label: String { folder?.lastPathComponent ?? WorkingBrowser.name(identity) }
    static func name(_ id: String) -> String { "Рабочий · " + id.prefix(8) }
    func list(_ folder: String) throws -> [Item] { try notes.list(folder: folder).checked().items }
    func folders(_ folder: String) throws -> [String] { try notes.folders(folder: folder).checked().items.map(\.name) }
    func open(_ path: String) throws -> VaultCore.Document {
        guard let document = try notes.read(path: path).checked().document else { throw denied }
        return document
    }
}

/// Reads and publishes files by name inside one open directory. A new text is staged on the same volume first.
struct Shelf {
    let fd: Int32
    /// Where unfinished files wait. Never the folder with the notes of the user.
    let stage: Int32
    /// Files of the user keep their permissions, tags and other attributes when they are replaced.
    var keeps = false

    func get(_ name: String, binary: Bool = false) throws -> String? {
        guard Paths.shared.validName(name: name) else { throw denied }
        let raw = openat(fd, name, O_RDONLY | O_NOFOLLOW | O_NONBLOCK | O_CLOEXEC)
        if raw < 0 && errno == ENOENT { return nil }
        guard raw >= 0 else { throw denied }
        let handle = FileHandle(fileDescriptor: raw, closeOnDealloc: true)
        defer { try? handle.close() }
        if keeps { try verifyName(raw, name) }
        var info = stat()
        guard fstat(raw, &info) == 0, info.st_mode & S_IFMT == S_IFREG, info.st_nlink == 1,
              info.st_size <= 16777216 else { throw denied }
        let bytes = try handle.read(upToCount: 16777217) ?? Data()
        guard bytes.count == info.st_size else { throw denied }
        if binary { return bytes.base64EncodedString() }
        let text = String(decoding: bytes, as: UTF8.self)
        guard text.utf8.elementsEqual(bytes) else { throw denied }
        return text
    }

    func put(_ name: String, expected: String?, value: String?, binary: Bool = false, limit: Int = 4194304) throws -> Status {
        guard Paths.shared.validName(name: name) else { throw denied }
        func matches(_ text: String?) throws -> Bool {
            try get(name, binary: binary).map { Data($0.utf8) } == text.map { Data($0.utf8) }
        }
        if let value {
            guard let data = binary ? Data(base64Encoded: value) : Data(value.utf8), data.count <= limit else { throw denied }
            let temp = "." + UUID().uuidString
            let raw = openat(stage, temp, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, keeps ? 0o644 : 0o600)
            guard raw >= 0 else { return .access }
            defer { unlinkat(stage, temp, 0) }
            let handle = FileHandle(fileDescriptor: raw, closeOnDealloc: true)
            try handle.write(contentsOf: data)
            if keeps, expected != nil {
                let old = openat(fd, name, O_RDONLY | O_NOFOLLOW | O_NONBLOCK | O_CLOEXEC)
                guard old >= 0 else { return errno == ENOENT ? .conflict : .access }
                defer { close(old) }
                guard fcopyfile(old, raw, nil, copyfile_flags_t(COPYFILE_SECURITY | COPYFILE_XATTR)) == 0 else { return .access }
            }
            try handle.synchronize()
            try handle.close()
            guard try matches(expected) else { return .conflict }
            if expected != nil && faccessat(fd, name, W_OK, AT_EACCESS) != 0 { return .access }
            guard renameatx_np(stage, temp, fd, name, expected == nil ? UInt32(RENAME_EXCL) : 0) == 0
            else { return errno == EEXIST ? .conflict : .access }
        } else {
            guard expected != nil, try matches(expected) else { return .conflict }
            guard unlinkat(fd, name, 0) == 0 else { return .access }
        }
        return try matches(value) ? .ok : .failed
    }
}

func sha256(_ text: String) -> String {
    SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
}

final class PrivateFiles: NSObject, WorkingFiles {
    let identity: String
    let visible = false
    private let shelf: Shelf

    init(_ root: URL) throws {
        identity = root.lastPathComponent
        guard UUID(uuidString: identity)?.uuidString.lowercased() == identity else { throw denied }
        let fd = try directory(root.path)
        shelf = Shelf(fd: fd, stage: fd)
    }

    deinit { close(shelf.fd) }

    func mkdir(path: String) throws -> Status { .ok }
    func digest(text: String) -> String { sha256(text) }
    func fetch(name: String) throws -> FileValue { FileValue(text: try shelf.get(name, binary: name.hasSuffix(".bin"))) }

    func put(name: String, expected: String?, value: String?) throws -> Status {
        let draft = name.hasSuffix(".draft")
        guard value != nil || name != "index" else { return .conflict }
        return try shelf.put(name, expected: expected, value: value, binary: name.hasSuffix(".bin"), limit: draft ? 16777216 : 4194304)
    }
}
