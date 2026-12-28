import CryptoKit
import Foundation
import VaultCore

private var fs: FileManager { .default }
private var paths: Paths { .shared }
private let denied = CocoaError(.fileReadNoPermission)

func directory(_ path: String) throws -> Int32 {
    let fd = Darwin.open(path, O_RDONLY | O_DIRECTORY | O_NOFOLLOW_ANY | O_CLOEXEC)
    guard fd >= 0 else { throw denied }
    return fd
}

func fingerprint(_ fd: Int32) throws -> String {
    var info = stat()
    guard fstat(fd, &info) == 0 else { throw denied }
    return "\(info.st_dev):\(info.st_ino):\(info.st_birthtimespec.tv_sec):\(info.st_birthtimespec.tv_nsec)"
}

/// Case-insensitive volumes can silently resolve an old name after a case-only rename.
/// HFS+ returns letters such as й and ё decomposed. Swift takes both forms for the same text, as every Mac volume does.
func verifyName(_ fd: Int32, _ expected: String) throws {
    guard try location(fd).components(separatedBy: "/").last == expected else { throw denied }
}

/// Where an open file or folder is now, even after somebody has moved it.
func location(_ fd: Int32) throws -> String {
    var buffer = [CChar](repeating: 0, count: Int(MAXPATHLEN))
    guard fcntl(fd, F_GETPATH, &buffer) == 0 else { throw denied }
    return String(decoding: buffer.prefix { $0 != 0 }.map { UInt8(bitPattern: $0) }, as: UTF8.self)
}

/// Canonical lowercased path components, resolving symlinks on the deepest existing ancestor via POSIX realpath
/// so /var vs /private/var and not-yet-created subdirectories compare consistently.
func canonicalPathComponents(_ url: URL) -> [String] {
    var probe = url.standardizedFileURL
    var tail = [String]()
    while true {
        if let resolved = realpath(probe.path, nil) {
            defer { free(resolved) }
            let base = URL(fileURLWithPath: String(cString: resolved)).standardizedFileURL.pathComponents
            return (base + tail.reversed()).map { $0.lowercased() }
        }
        let parent = probe.deletingLastPathComponent()
        if parent.path == probe.path {
            return (probe.pathComponents + tail.reversed()).map { $0.lowercased() }
        }
        tail.append(probe.lastPathComponent)
        probe = parent
    }
}

/// There is no such folder, which is certain. Every other failure may be temporary.
struct Gone: Error {}

/// A new descriptor of a folder below the given one. Links are never followed.
func descend(_ root: Int32, _ folder: String) throws -> Int32 {
    guard paths.validFolder(path: folder) else { throw denied }
    var fd = openat(root, ".", O_RDONLY | O_DIRECTORY | O_CLOEXEC)
    guard fd >= 0 else { throw denied }
    do {
        for part in folder.isEmpty ? [] : folder.components(separatedBy: "/") {
            let next = openat(fd, part, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC)
            guard next >= 0 else { throw errno == ENOENT ? Gone() : denied }
            close(fd)
            fd = next
            try verifyName(fd, part)
        }
        return fd
    } catch {
        close(fd)
        throw error
    }
}

protocol Browser {
    var label: String { get }
    func list(_ folder: String) throws -> [Item]
    /// Paths of all folders but the root, ordered by their own names. A working vault reads no notes for them.
    func folders() throws -> [String]
    func open(_ path: String) throws -> VaultCore.Document
}

extension Browser {
    func folders() throws -> [String] {
        func below(_ folder: String) throws -> [String] {
            try list(folder).filter(\.directory).map { Paths.shared.child(folder: folder, name: $0.name) }
        }
        var result = try below("")
        var next = 0
        while next < result.count {
            result += (try? below(result[next])) ?? []  // it reports the trouble when opened
            next += 1
        }
        return result
    }
}

final class LocalVault: NSObject, Vault, Browser, ImportSource, ExportTarget {
    var label: String { root.lastPathComponent }
    let identity: String
    let root: URL
    private let drafts: URL
    private let token: String
    private let demo: Bool
    /// exFAT and FAT know no exclusive rename. There a new file is made under its own name, which never overwrites either.
    private var renames = true

    init(root: URL, drafts: URL, demo: Bool = false) throws {
        if !demo {
            let service = canonicalPathComponents(drafts.deletingLastPathComponent())
            let chosen = canonicalPathComponents(root)
            guard !service.starts(with: chosen), !chosen.starts(with: service) else { throw denied }
        }
        self.root = root
        self.drafts = drafts
        self.demo = demo
        let fd = try directory(root.path)
        defer { close(fd) }
        token = try fingerprint(fd)
        identity = demo ? "demo" : "local:\(token)"
    }

    private func parent(_ folder: String) throws -> Int32 {
        let fd = try directory(root.path)
        defer { close(fd) }
        guard try fingerprint(fd) == token else { throw denied }
        return try descend(fd, folder)
    }

    private func draftDirectory(_ key: String) throws -> URL {
        let hash = SHA256.hash(data: Data(key.utf8)).map { String(format: "%02x", $0) }.joined()
        let folder = drafts.appendingPathComponent(hash)
        try fs.createDirectory(at: drafts, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
        let fd = try directory(drafts.path)
        defer { close(fd) }
        guard mkdirat(fd, hash, 0o700) == 0 || errno == EEXIST else { throw denied }
        close(try directory(folder.path))
        return folder
    }

    func checkpoint(_ id: DocumentId) throws -> URL {
        guard id.vault == identity else { throw denied }
        return try draftDirectory(id.directoryKey).appendingPathComponent(id.draftName)
    }

    private func withDraftShelf<T>(_ id: DocumentId, _ work: (Shelf, String) throws -> T) throws -> T {
        guard id.vault == identity else { throw denied }
        let folder = try draftDirectory(id.directoryKey)
        let fd = try directory(folder.path)
        defer { close(fd) }
        return try work(Shelf(fd: fd, stage: fd), id.draftName)
    }

    func legacy(path: String) throws -> FileValue {
        guard let id = paths.document(vault: identity, path: path) else { throw denied }
        return FileValue(text: try withDraftShelf(id) { try $0.get($1) })
    }

    func childrenAt(folder: String) throws -> [Item] {
        let fd = try parent(folder)
        guard let dir = fdopendir(fd) else {
            close(fd)
            throw denied
        }
        defer { closedir(dir) }
        var items = [Item]()
        var names = Set<String>()
        while true {
            errno = 0
            guard let entry = readdir(dir) else {
                if errno != 0 { throw denied }
                break
            }
            let name = withUnsafePointer(to: &entry.pointee.d_name) {
                String(validatingCString: UnsafeRawPointer($0).assumingMemoryBound(to: CChar.self))
            }
            guard let name else { throw denied }
            if name == "." || name == ".." { continue }
            guard names.insert(name.lowercased()).inserted else { throw denied }
            var info = stat()
            guard fstatat(fd, name, &info, AT_SYMLINK_NOFOLLOW) == 0 else { throw denied }
            let kind = info.st_mode & S_IFMT
            if demo && folder.isEmpty && name.hasSuffix(".md.draft") && kind == S_IFREG {
                guard let id = paths.document(vault: identity, path: String(name.dropLast(6))) else { throw denied }
                let destination = try checkpoint(id)
                if !fs.fileExists(atPath: destination.path) {
                    try fs.moveItem(at: root.appendingPathComponent(name), to: destination)
                }
                continue
            }
            items.append(
                Item(
                    name: name, directory: kind == S_IFDIR, hasDraft: false,
                    unsupported: kind != S_IFDIR && kind != S_IFREG, note: nil))
        }
        return items
    }

    func list(_ folder: String) throws -> [Item] {
        let items = try childrenAt(folder: folder)
        guard !items.contains(where: { $0.unsupported }) else { throw denied }
        let key = paths.directoryKey(vault: identity, folder: folder)
        let files = try fs.contentsOfDirectory(atPath: draftDirectory(key).path)
        guard let result = paths.listing(entries: items, drafts: files.compactMap { paths.fromDraft(filename: $0) }),
            Set(result.map { $0.name.lowercased() }).count == result.count
        else { throw denied }
        return result
    }

    private func bytes(_ fd: Int32, _ name: String) throws -> Data? {
        let raw = openat(fd, name, O_RDONLY | O_NOFOLLOW | O_NONBLOCK | O_CLOEXEC)
        if raw < 0 && errno == ENOENT { return nil }
        guard raw >= 0 else { throw denied }
        let handle = FileHandle(fileDescriptor: raw, closeOnDealloc: true)
        defer { try? handle.close() }
        var info = stat()
        guard fstat(raw, &info) == 0, info.st_mode & S_IFMT == S_IFREG,
            info.st_nlink == 1, info.st_size <= 4_194_304
        else { throw denied }
        try verifyName(raw, name)
        let bytes = try handle.read(upToCount: 4_194_305) ?? Data()
        guard bytes.count == info.st_size else { throw denied }
        return bytes
    }

    func load(path: String, binary: Bool) throws -> String {
        let fd = try parent(paths.parent(path: path))
        defer { close(fd) }
        let name = (path as NSString).lastPathComponent
        guard paths.validName(name: name), let data = try bytes(fd, name) else { throw denied }
        if binary { return data.base64EncodedString() }
        let text = String(decoding: data, as: UTF8.self)
        guard text.utf8.elementsEqual(data) else { throw denied }
        return text
    }

    func add(path: String, binary: Bool, data: String?) throws -> Status {
        guard !path.isEmpty, paths.validFolder(path: path) else { throw denied }
        let fd = try parent(paths.parent(path: path))
        defer { close(fd) }
        let name = (path as NSString).lastPathComponent
        guard paths.validName(name: name) else { throw denied }
        guard let data else {
            if mkdirat(fd, name, 0o700) == 0 { return .ok }
            return errno == EEXIST ? .conflict : .access
        }
        guard let payload = binary ? Data(base64Encoded: data) : Data(data.utf8) else { throw denied }
        if renames {
            let temp = ".\(UUID().uuidString)"
            defer { unlinkat(fd, temp, 0) }
            guard try make(payload, fd, temp) else { return .access }
            if renameatx_np(fd, temp, fd, name, UInt32(RENAME_EXCL)) == 0 { return try bytes(fd, name) == payload ? .ok : .failed }
            guard errno == ENOTSUP || errno == EOPNOTSUPP else { return errno == EEXIST ? .conflict : .access }
            renames = false
        }
        // The staged copy is gone by now, so a nearly full disk needs room for one file only.
        guard try make(payload, fd, name) else { return errno == EEXIST ? .conflict : .access }
        return try bytes(fd, name) == payload ? .ok : .failed
    }

    /// Writes a new file through to the disk. False when there is no way to make it, and errno has the reason.
    private func make(_ payload: Data, _ fd: Int32, _ name: String) throws -> Bool {
        let raw = openat(fd, name, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0o644)
        guard raw >= 0 else { return false }
        let handle = FileHandle(fileDescriptor: raw, closeOnDealloc: true)
        try handle.write(contentsOf: payload)
        try handle.synchronize()
        try handle.close()
        return true
    }

    private func read(_ fd: Int32, _ name: String) throws -> String? {
        guard let bytes = try bytes(fd, name) else { return nil }
        let text = String(decoding: bytes, as: UTF8.self)
        return text.utf8.elementsEqual(bytes) ? text : nil
    }

    func open(_ path: String) throws -> Document {
        guard let id = paths.document(vault: identity, path: path) else { throw denied }
        let fd = try parent(id.folder)
        defer { close(fd) }
        let data = try withDraftShelf(id) { try $0.get($1) }
        guard let doc = StoredDocument.companion.open(store: self, id: id, disk: try read(fd, id.name), data: data)
        else { throw CocoaError(.fileReadCorruptFile) }
        return doc
    }

    func persist(id: DocumentId, data: String?) -> Bool {
        do {
            return try withDraftShelf(id) { shelf, name in
                if let data {
                    let current = try shelf.get(name)
                    return try shelf.put(name, expected: current, value: data, limit: 16_777_216) == .ok
                }
                guard let current = try shelf.get(name) else { return true }
                return try shelf.put(name, expected: current, value: nil, limit: 16_777_216) == .ok
            }
        } catch { return false }
    }

    // Stage and publish relative to the same pinned directory, even if an ancestor is swapped.
    private func publish(_ id: DocumentId, _ text: String, _ name: String, _ base: Note?) throws -> SaveResult {
        guard id.vault == identity, text.utf8.count <= 4_194_304 else { throw denied }
        let fd = try parent(id.folder)
        defer { close(fd) }
        let temp = ".\(UUID().uuidString)"
        let raw = openat(fd, temp, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0o600)
        guard raw >= 0 else { throw denied }
        defer { unlinkat(fd, temp, 0) }
        let handle = FileHandle(fileDescriptor: raw, closeOnDealloc: true)
        try handle.write(contentsOf: Data(text.utf8))
        try handle.synchronize()
        try handle.close()
        if let base {
            guard let disk = try read(fd, name), base.matches(disk: disk) else { return .conflict }
            guard faccessat(fd, name, W_OK, AT_EACCESS) == 0 else { throw denied }
        }
        guard renameatx_np(fd, temp, fd, name, base == nil ? UInt32(RENAME_EXCL) : 0) == 0,
            try read(fd, name)?.utf8.elementsEqual(text.utf8) == true
        else { throw denied }
        return .saved
    }

    func replace(id: DocumentId, base: Note, text: String) -> SaveResult {
        (try? publish(id, text, id.name, base)) ?? .failed
    }

    func createCopy(id: DocumentId, text: String, conflict: Bool) -> String? {
        let name = "conflict-\(UUID().uuidString).md"
        return (try? publish(id, text, name, nil)) == .saved ? name : nil
    }
}
