import Foundation
import VaultCore

private var fs: FileManager { .default }
private let service = VaultFolder.shared.SERVICE
private let denied = CocoaError(.fileReadNoPermission)

/// A choice that cannot be carried out, in words for the user. Nothing in the folder has changed.
struct Refusal: LocalizedError {
    let text: String
    var errorDescription: String? { text }
}

/// Keep the grant alive for as long as the native adapter can read the directory.
final class AccessScope {
    private let resource: URL?
    init(_ url: URL) { resource = url.startAccessingSecurityScopedResource() ? url : nil }
    var active: Bool { resource != nil }
    deinit { resource?.stopAccessingSecurityScopedResource() }
}

/// Where a vault lies. The bookmark follows a folder that was renamed or moved in the Finder.
struct FolderLink: Codable, Equatable {
    var path: String
    var bookmark: Data?

    var scoped: Bool?

    init(_ url: URL) {
        path = url.path
        if let data = try? url.bookmarkData(options: .withSecurityScope) {
            bookmark = data
            scoped = true
        } else if ProcessInfo.processInfo.environment["APP_SANDBOX_CONTAINER_ID"] == nil {
            bookmark = try? url.bookmarkData()
        }
    }

    var name: String { (path as NSString).lastPathComponent }
    var shown: String { (path as NSString).abbreviatingWithTildeInPath }

    var resolved: URL? {
        guard let bookmark else { return nil }
        var stale = false
        var options: URL.BookmarkResolutionOptions = [.withoutUI, .withoutMounting]
        if scoped == true { options.insert(.withSecurityScope) }
        return try? URL(resolvingBookmarkData: bookmark, options: options, relativeTo: nil, bookmarkDataIsStale: &stale)
    }

    var url: URL {
        let known = URL(fileURLWithPath: path, isDirectory: true)
        // A regular bookmark can follow the old folder into the Trash. Scoped links need the grant even at the same path.
        if scoped != true, fs.fileExists(atPath: known.appendingPathComponent(service).path) { return known }
        return resolved ?? known
    }

    static func all(_ defaults: UserDefaults = .standard) -> [String: FolderLink] {
        defaults.data(forKey: "folders").flatMap { try? JSONDecoder().decode([String: FolderLink].self, from: $0) } ?? [:]
    }

    static func store(_ links: [String: FolderLink], in defaults: UserDefaults = .standard) {
        if let data = try? JSONEncoder().encode(links) { defaults.set(data, forKey: "folders") }
    }
}

/// Notes under their own names in a folder of the user, the registry and previous versions in .axonory beside them.
/// Drafts are private to this Mac: they are written with every pause in typing and are not confirmed text.
final class FolderFiles: NSObject, WorkingFiles, FolderSurvey, StampedFiles, SearchFiles, ListedFiles, BatchFiles, StagingFiles,
    StagedFolders
{
    let identity: String
    let visible = true
    private let root: Int32
    private let shelf: Shelf
    /// Drafts and what else stays on this Mac.
    private let device: PrivateFiles
    private var access: AccessScope?

    /// Takes over both descriptors.
    private init(root: Int32, service: Int32, identity: String, drafts: URL) throws {
        (self.root, self.identity, shelf) = (root, identity, Shelf(fd: service, stage: service))
        do {
            let local = drafts.appendingPathComponent(identity)
            try fs.createDirectory(at: local, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
            device = try PrivateFiles(local)
        } catch {
            close(root)
            close(service)
            throw error
        }
    }

    deinit {
        close(root)
        close(shelf.fd)
    }

    /// The vault gets a new or empty folder of its own, so the notes never mix with what is already there.
    static func create(
        at url: URL, drafts: URL, from: WorkingVault? = nil, owner: VaultSession? = nil
    ) throws -> (WorkingVault, URL, String) {
        let name = url.lastPathComponent.precomposedStringWithCanonicalMapping
        guard FolderNames.shared.valid(name: name) else {
            throw Refusal(text: localized("Invalid folder name. Remove leading dot and characters / \\ \" * : < > ? |"))
        }
        let parent = URL(fileURLWithPath: try resolved(url.deletingLastPathComponent()), isDirectory: true)
        let target = parent.appendingPathComponent(name, isDirectory: true)
        try validateDestination(target, drafts)
        let fresh = Darwin.mkdir(target.path, 0o755) == 0
        if !fresh {
            guard errno == EEXIST else {
                throw Refusal(text: localized("Could not create folder “%@”. Check permissions for the selected location.", name))
            }
            if (try? target.resourceValues(forKeys: [.isSymbolicLinkKey]).isSymbolicLink) == true {
                throw Refusal(text: localized("Could not create folder “%@”. Check permissions for the selected location.", name))
            }
            let left = (try? fs.contentsOfDirectory(atPath: target.path))?.filter { $0 != ".DS_Store" }
            guard left == [] else {
                throw Refusal(
                    text: left?.contains(service) == true
                        ? localized("An Axonory vault already exists here. Choose “Open Existing”.")
                        : localized("“%@” already exists here. Change the name or choose another location.", name))
            }
        }
        let id = UUID().uuidString.lowercased()
        try owner?.reserve(id, target)
        guard try fs.contentsOfDirectory(atPath: target.path).allSatisfy({ $0 == ".DS_Store" }) else {
            throw CocoaError(.fileWriteFileExists)
        }
        do {
            guard Darwin.mkdir(target.appendingPathComponent(service).path, 0o755) == 0 else {
                if errno == EACCES || errno == EROFS {
                    throw Refusal(text: localized("Could not create folder “%@”. Check permissions for the selected location.", name))
                }
                throw CocoaError(.fileWriteNoPermission)
            }
            let vault = WorkingVault(files: try files(target, id, drafts))
            owner?.bind(vault: vault)
            let result = from.map { vault.initializeFrom(other: $0) } ?? vault.initialize(source: nil)
            if result.status == .access {
                throw Refusal(text: localized("This volume does not support safe atomic file writes. Choose a folder on your Mac drive."))
            }
            return (vault, target, try result.checked().report)
        } catch {
            // Everything inside is ours: the folder was new or empty a moment ago.
            if fresh {
                try? fs.removeItem(at: target)
            } else {
                for item in (try? fs.contentsOfDirectory(at: target, includingPropertiesForKeys: nil)) ?? [] {
                    try? fs.removeItem(at: item)
                }
            }
            try? fs.removeItem(at: drafts.appendingPathComponent(id))
            throw error
        }
    }

    /// The same files with the same identity. Only a folder made by Axonory is accepted, nothing is written to others.
    static func open(_ url: URL, drafts: URL) throws -> (WorkingVault, URL) {
        let access = AccessScope(url)
        guard let path = try? resolved(url), fs.isReadableFile(atPath: path) else {
            throw Refusal(
                text: localized(
                    "Vault folder unavailable: %@. Reconnect the drive or reopen the folder.",
                    (url.path as NSString).abbreviatingWithTildeInPath))
        }
        let folder = URL(fileURLWithPath: path, isDirectory: true)
        var trashRelationship: FileManager.URLRelationship = .other
        _ = try? fs.getRelationship(&trashRelationship, of: .trashDirectory, in: .allDomainsMask, toItemAt: folder)
        let inTrash =
            trashRelationship == .contains || folder.pathComponents.contains(".Trash") || folder.pathComponents.contains(".Trashes")
        guard !inTrash else {
            throw Refusal(text: localized("Vault folder “%@” is in the Trash. Move it back and reopen it.", folder.lastPathComponent))
        }
        guard fs.fileExists(atPath: folder.appendingPathComponent(service).path) else {
            let inside = (try? fs.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil))?.prefix(1000)
                .first { fs.fileExists(atPath: $0.appendingPathComponent(service).path) }
            throw Refusal(
                text: inside.map { localized("The vault is inside a subfolder. Select “%@” directly.", $0.lastPathComponent) }
                    ?? localized(
                        "No Axonory vault found in this folder. To import notes from here, choose “Import Folder Copy…”. The folder was not modified."
                    ))
        }
        let shelf = try directory(folder.appendingPathComponent(service).path)
        defer { close(shelf) }
        guard let id = VaultFolder.shared.identity(index: (try? Shelf(fd: shelf, stage: shelf).get(VaultFolder.shared.INDEX)) ?? nil) else {
            throw Refusal(
                text: localized(
                    "Service folder %@ is corrupted or created by another version. Files were not modified and can still be read with any editor.",
                    service))
        }
        let adapter = try files(folder, id, drafts)
        adapter.access = access
        return (WorkingVault(files: adapter), folder)
    }

    /// A folder that already has its service folder. The vault in it may still have to be made.
    static func files(_ folder: URL, _ id: String, _ drafts: URL) throws -> FolderFiles {
        let root = try directory(folder.path)
        let shelf: Int32
        do { shelf = try directory(folder.appendingPathComponent(service).path) } catch {
            close(root)
            throw error
        }
        return try FolderFiles(root: root, service: shelf, identity: id, drafts: drafts)
    }

    static func validateDestination(_ target: URL, _ drafts: URL) throws {
        try refuse(target, drafts)
        var above = target.deletingLastPathComponent()
        while above.path != "/" {
            guard !fs.fileExists(atPath: above.appendingPathComponent(service).path) else {
                throw Refusal(
                    text: localized("This location is inside vault “%@”. Open it or choose another folder.", above.lastPathComponent))
            }
            above.deleteLastPathComponent()
        }
    }

    /// The private data of the app must not become a vault, nor lie inside one.
    private static func refuse(_ target: URL, _ drafts: URL) throws {
        let own = canonicalPathComponents(drafts.deletingLastPathComponent())
        let chosen = canonicalPathComponents(target)
        guard !own.starts(with: chosen), !chosen.starts(with: own) else {
            throw Refusal(text: localized("Choose a folder outside Axonory’s internal data."))
        }
    }

    /// Folders are opened without following links, so the links of the system must be gone from the path.
    private static func resolved(_ url: URL) throws -> String {
        guard let path = realpath(url.path, nil) else { throw CocoaError(.fileNoSuchFile) }
        defer { free(path) }
        return String(cString: path)
    }

    /// One and the same folder, whatever the path to it.
    static func same(_ a: URL, _ b: URL) -> Bool {
        func key(_ url: URL) -> String? {
            guard let path = try? resolved(url), let fd = try? directory(path) else { return nil }
            defer { close(fd) }
            return try? fingerprint(fd)
        }
        return key(a).map { $0 == key(b) } ?? false
    }

    func digest(text: String) -> String { sha256(text) }

    private func local(_ name: String) -> Bool { name.hasSuffix(".draft") && !name.hasPrefix("/") }

    /// Runs with the folder that holds a note. Binary files cross the bridge as Base64.
    private func note<T>(_ name: String, _ work: (Shelf, String, Bool) throws -> T) throws -> T {
        let path = String(name.dropFirst())
        let fd = try descend(root, Paths.shared.parent(path: path))
        defer { close(fd) }
        return try work(
            Shelf(fd: fd, stage: shelf.fd, keeps: true), path.components(separatedBy: "/").last!, !path.lowercased().hasSuffix(".md"))
    }

    func inspect(name: String) throws -> FileValue {
        guard
            VaultFolder.shared.registry(name: name)
                || (name.hasPrefix("/") && Paths.shared.document(vault: identity, path: String(name.dropFirst())) != nil)
        else { throw denied }
        return try fetch(name: name)
    }

    func children(folder: String) throws -> [Item] {
        let fd = try descend(root, folder)
        guard let dir = fdopendir(fd) else {
            close(fd)
            throw denied
        }
        defer { closedir(dir) }
        var result = [Item]()
        while true {
            errno = 0
            guard let entry = readdir(dir) else {
                if errno != 0 { throw denied }
                return result
            }
            let name = withUnsafePointer(to: &entry.pointee.d_name) {
                String(validatingCString: UnsafeRawPointer($0).assumingMemoryBound(to: CChar.self))
            }
            guard let name, name != ".", name != ".." else { continue }
            var info = stat()
            let present = fstatat(fd, name, &info, AT_SYMLINK_NOFOLLOW) == 0
            let kind = info.st_mode & S_IFMT
            let regular = kind == S_IFREG && info.st_nlink == 1 && info.st_size <= 4_194_304
            let unsupported = !present || (kind != S_IFDIR && !regular) || info.st_flags & UInt32(UF_HIDDEN) != 0
            result.append(Item(name: name, directory: kind == S_IFDIR, hasDraft: false, unsupported: unsupported, note: nil))
        }
    }

    func fetch(name: String) throws -> FileValue {
        if local(name) { return try device.fetch(name: name) }
        guard name.hasPrefix("/") else { return FileValue(text: try shelf.get(name)) }
        // Somebody has deleted the folder, and the note with it.
        do { return FileValue(text: try note(name) { try $0.get($1, binary: $2) }) } catch is Gone { return FileValue(text: nil) }
    }

    func put(name: String, expected: String?, value: String?) throws -> Status {
        if local(name) { return try device.put(name: name, expected: expected, value: value) }
        guard name.hasPrefix("/") else {
            guard value != nil || !VaultFolder.shared.registry(name: name) else { return .conflict }
            return try shelf.put(
                name, expected: expected, value: value, limit: VaultFolder.shared.registry(name: name) ? registryLimit : 4_194_304)
        }
        return try note(name) { try $0.put($1, expected: expected, value: value, binary: $2) }
    }

    func fetchAll(names: [String]) -> [String: FileValue] { fetchTogether(names, fetch) }
    func stamps(names: [String]) -> [String: String] {
        let notes = fileStamps(root, names.filter { $0.hasPrefix("/") }) { String($0.dropFirst()) }
        return notes.merging(fileStamps(shelf.fd, names.filter { !$0.hasPrefix("/") }) { $0 }) { first, _ in first }
    }
    func missing(names: [String]) -> Set<String> {
        missingFiles(root, names.filter { $0.hasPrefix("/") }) { String($0.dropFirst()) }
            .union(missingFiles(shelf.fd, names.filter { !$0.hasPrefix("/") }) { $0 })
    }
    func leftovers() throws -> [String] {
        try everything(root).filter { $0 != service } + everything(shelf.fd) + device.leftovers()
    }
    func drafts() throws -> [String] { try device.drafts() }
    func recall() -> String? { device.recall() }
    func remember(data: String) { device.remember(data: data) }
    func recallSearch(part: Int32) -> String? { device.recallSearch(part: part) }
    func rememberSearch(part: Int32, data: String) -> Bool { device.rememberSearch(part: part, data: data) }

    func mkdir(path: String) throws -> Status {
        try note("/" + path) { shelf, name, _ in
            guard mkdirat(shelf.fd, name, 0o755) != 0 else { return .ok }
            return errno == EEXIST ? .conflict : .access
        }
    }

    func publish(stage: String, path: String) throws -> Status {
        guard Paths.shared.parent(path: stage) == Paths.shared.parent(path: path) else { throw denied }
        return try note("/" + path) { shelf, name, _ in
            let old = (stage as NSString).lastPathComponent
            guard renameatx_np(shelf.fd, old, shelf.fd, name, UInt32(RENAME_EXCL)) != 0 else { return .ok }
            return errno == EEXIST ? .conflict : .access
        }
    }

    func rmdir(path: String) throws -> Status {
        try note("/" + path) { shelf, name, _ in unlinkat(shelf.fd, name, AT_REMOVEDIR) == 0 ? .ok : .access }
    }
}
