import CryptoKit
import Foundation
@preconcurrency import VaultCore
import os

private let denied = CocoaError(.fileReadNoPermission)
let registryLimit = Int(VaultFolder.shared.REGISTRY_LIMIT)

extension VaultResult {
    func checked() throws -> VaultResult {
        guard status == .ok else {
            throw NSError(domain: "Vault", code: 1, userInfo: [NSLocalizedDescriptionKey: reason])
        }
        return self
    }
    var reason: String {
        (status == .conflict ? localized("File changed or path is already taken.") : localized("Operation not confirmed."))
            + (problem.map { " " + $0.text } ?? "")
    }
}

final class WorkingBrowser: Browser {
    let vault: WorkingVault
    /// The folder of the user. A private vault has none, its files are reachable only through the app.
    let folder: URL?
    let privateRoot: URL?
    init(_ vault: WorkingVault, folder: URL? = nil, privateRoot: URL? = nil) {
        (self.vault, self.folder, self.privateRoot) = (vault, folder, privateRoot)
    }
    var identity: String { vault.identity }
    var notes: VaultCore.Notes { vault }
    /// The same notes for the shared stores.
    var store: NoteStore { vault.store }
    var label: String { folder?.lastPathComponent ?? WorkingBrowser.name(identity) }
    static func name(_ id: String, in defaults: UserDefaults = .standard) -> String {
        VaultNames.shared.label(origin: defaults.string(forKey: "origin." + id))
    }
    func list(_ folder: String) throws -> [Item] { try notes.list(folder: folder).checked().items }
    func folders() throws -> [String] {
        guard let found = notes.folders() else { throw denied }
        return found
    }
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

    private static func stageName() -> String { "." + UUID().uuidString }
    /// Exactly a name from above. Swift writes a UUID in capitals, the identities in the vault are in small letters.
    static func staged(_ name: String) -> Bool {
        name.hasPrefix(".") && UUID(uuidString: String(name.dropFirst())).map { "." + $0.uuidString == name } == true
    }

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
            info.st_size <= 16_777_216
        else { throw denied }
        let bytes = try handle.read(upToCount: 16_777_217) ?? Data()
        guard bytes.count == info.st_size else { throw denied }
        if binary { return bytes.base64EncodedString() }
        let text = String(decoding: bytes, as: UTF8.self)
        guard text.utf8.elementsEqual(bytes) else {
            if name == VaultFolder.shared.THOUGHT_DRAFT && !keeps { return "" }
            throw denied
        }
        return text
    }

    func put(_ name: String, expected: String?, value: String?, binary: Bool = false, limit: Int = 4_194_304) throws -> Status {
        guard Paths.shared.validName(name: name) else { throw denied }
        func matches(_ text: String?) throws -> Bool {
            try get(name, binary: binary).map { Data($0.utf8) } == text.map { Data($0.utf8) }
        }
        if let value {
            guard let data = binary ? Data(base64Encoded: value) : Data(value.utf8), data.count <= limit else { throw denied }
            let temp = Shelf.stageName()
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

/// A file that can be made again at any time. It has the words of the notes, so nobody else may read it.
extension Shelf {
    func copy(_ name: String) throws -> String {
        let raw = openat(fd, name, O_RDONLY | O_NOFOLLOW | O_NONBLOCK | O_CLOEXEC)
        guard raw >= 0 else { throw denied }
        let handle = FileHandle(fileDescriptor: raw, closeOnDealloc: true)
        var info = stat()
        guard fstat(raw, &info) == 0, info.st_mode & S_IFMT == S_IFREG, info.st_size <= 1 << 30,
            let text = String(data: try handle.readToEnd() ?? Data(), encoding: .utf8)
        else { throw denied }
        return text
    }

    func keep(_ name: String, _ text: String) throws {
        let temp = Shelf.stageName()
        let raw = openat(stage, temp, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0o600)
        guard raw >= 0 else { throw denied }
        defer { unlinkat(stage, temp, 0) }
        let handle = FileHandle(fileDescriptor: raw, closeOnDealloc: true)
        try handle.write(contentsOf: Data(text.utf8))
        try handle.close()
        guard renameat(stage, temp, fd, name) == 0 else { throw denied }
    }
}

func sha256(_ text: String) -> String {
    let digits = Array("0123456789abcdef".utf8)
    var hex = [UInt8]()
    hex.reserveCapacity(64)
    for byte in SHA256.hash(data: Data(text.utf8)) { hex += [digits[Int(byte >> 4)], digits[Int(byte & 15)]] }
    return String(decoding: hex, as: UTF8.self)
}

/// Files inside an open directory that need not be read again. The time of the last change of an inode cannot be set back
/// by a program that restores the date of a file.
func fileStamps(_ root: Int32, _ names: [String], path: (String) -> String) -> [String: String] {
    var now = timespec()
    clock_gettime(CLOCK_REALTIME, &now)
    var result = [String: String](minimumCapacity: names.count)
    for name in names {
        var info = stat()
        guard fstatat(root, path(name), &info, AT_SYMLINK_NOFOLLOW_ANY) == 0, info.st_mode & S_IFMT == S_IFREG,
            info.st_ctimespec.tv_sec < now.tv_sec - 2, info.st_mtimespec.tv_sec < now.tv_sec - 2
        else { continue }
        result[name] =
            "\(info.st_ino):\(info.st_size):\(info.st_mtimespec.tv_sec).\(info.st_mtimespec.tv_nsec)"
            + ":\(info.st_ctimespec.tv_sec).\(info.st_ctimespec.tv_nsec)"
    }
    return result
}

/// Names without a file inside an open directory. A file that cannot be looked at is not among them.
func missingFiles(_ root: Int32, _ names: [String], path: (String) -> String) -> Set<String> {
    var result = Set<String>()
    for name in names {
        var info = stat()
        if fstatat(root, path(name), &info, AT_SYMLINK_NOFOLLOW_ANY) != 0, errno == ENOENT || errno == ENOTDIR { result.insert(name) }
    }
    return result
}

/// Names of all that lies in an open directory: hidden files, links and folders too.
func everything(_ fd: Int32) throws -> [String] {
    // A descriptor of its own starts at the beginning and is closed together with the listing.
    let own = openat(fd, ".", O_RDONLY | O_DIRECTORY | O_CLOEXEC)
    guard own >= 0 else { throw denied }
    guard let dir = fdopendir(own) else {
        close(own)
        throw denied
    }
    defer { closedir(dir) }
    var result = [String]()
    while true {
        errno = 0
        guard let entry = readdir(dir) else {
            if errno != 0 { throw denied }
            return result
        }
        let name = withUnsafePointer(to: &entry.pointee.d_name) {
            String(cString: UnsafeRawPointer($0).assumingMemoryBound(to: CChar.self))
        }
        if name != ".", name != ".." { result.append(name) }
    }
}

/// Reads files side by side. The pool keeps a long reading from holding every text until its end.
func fetchTogether(_ names: [String], _ fetch: @escaping (String) throws -> FileValue) -> [String: FileValue] {
    nonisolated(unsafe) let read = fetch  // only reads its own file, and this call ends after the last of them
    let result = OSAllocatedUnfairLock(initialState: [String: FileValue](minimumCapacity: names.count))
    DispatchQueue.concurrentPerform(iterations: names.count) { i in
        autoreleasepool {
            guard let value = try? read(names[i]) else { return }
            result.withLock { $0[names[i]] = value }
        }
    }
    return result.withLock { $0 }
}

final class PrivateFiles: NSObject, WorkingFiles, StampedFiles, SearchFiles, ListedFiles, BatchFiles, StagingFiles {
    let identity: String
    let visible = false
    private let shelf: Shelf
    private let root: URL

    init(_ root: URL) throws {
        self.root = root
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
        guard value != nil || !VaultFolder.shared.registry(name: name) else { return .conflict }
        return try shelf.put(
            name, expected: expected, value: value, binary: name.hasSuffix(".bin"),
            limit: draft ? 16_777_216 : VaultFolder.shared.registry(name: name) ? registryLimit : 4_194_304)
    }

    func fetchAll(names: [String]) -> [String: FileValue] { fetchTogether(names, fetch) }
    func stamps(names: [String]) -> [String: String] { fileStamps(shelf.fd, names) { $0 } }
    func missing(names: [String]) -> Set<String> { missingFiles(shelf.fd, names) { $0 } }
    func drafts() throws -> [String] {
        try FileManager.default.contentsOfDirectory(atPath: root.path).filter { $0.hasSuffix(".draft") }
    }
    func leftovers() throws -> [String] { try everything(shelf.fd) }

    /// A process that is killed during a write leaves its stage here with the words of a note. Nothing reads it again.
    /// Only for the owner of the vault and on its queue, because the stage of a running write looks the same.
    func sweep() {
        for name in (try? everything(shelf.stage)) ?? [] where Shelf.staged(name) {
            var info = stat()
            guard fstatat(shelf.stage, name, &info, AT_SYMLINK_NOFOLLOW) == 0, info.st_mode & S_IFMT == S_IFREG else { continue }
            unlinkat(shelf.stage, name, 0)
        }
    }

    func recall() -> String? { try? shelf.copy(VaultFolder.shared.COPY) }
    func remember(data: String) { try? shelf.keep(VaultFolder.shared.COPY, data) }
    /// Empty for a file that is there but cannot be read: it may hold words of removed notes and has to be written again.
    func recallSearch(part: Int32) -> String? {
        let name = VaultFolder.shared.search(part: part)
        return (try? shelf.copy(name)) ?? (missingFiles(shelf.fd, [name]) { $0 }.isEmpty ? "" : nil)
    }
    /// Without the new text the old one should not stay either. It may refuse to go too, so only a written text is a success.
    func rememberSearch(part: Int32, data: String) -> Bool {
        let name = VaultFolder.shared.search(part: part)
        do {
            try shelf.keep(name, data)
            return true
        } catch {
            unlinkat(shelf.fd, name, 0)
            return false
        }
    }
}

/// Cooperating instances lock persistent files outside the vault. Unlinking would permit a second inode.
final class DeviceLocks: NSObject, VaultLocks {
    private let home: () throws -> URL

    init(home: @escaping () throws -> URL) { self.home = home }

    func acquire(key: String) -> VaultLock? {
        guard let root = try? home().appendingPathComponent("Locks") else { return nil }
        do {
            try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
            let parent = try directory(root.path)
            defer { close(parent) }
            let name = SHA256.hash(data: Data(key.utf8)).map { String(format: "%02x", $0) }.joined()
            let fd = openat(parent, name, O_CREAT | O_RDWR | O_NOFOLLOW | O_CLOEXEC, 0o600)
            guard fd >= 0 else { return nil }
            guard flock(fd, LOCK_EX | LOCK_NB) == 0 else {
                close(fd)
                return nil
            }
            return Held(fd)
        } catch {
            return nil
        }
    }

    private final class Held: NSObject, VaultLock {
        private let fd: Int32
        init(_ fd: Int32) { self.fd = fd }
        func unlock() { close(fd) }
    }
}

extension VaultSession {
    func reserve(_ id: String, _ url: URL) throws {
        let fd = try directory(url.path)
        defer { Darwin.close(fd) }
        guard prepare(id: id, root: try fingerprint(fd)) else {
            throw Refusal(text: localized("Could not lock this vault. Close it in other windows and try again."))
        }
    }
}
