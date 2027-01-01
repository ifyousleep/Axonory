import Foundation
import VaultCore

/// A new vault may start with a copy of the private one that is open.
enum Selection {
    case restore, demo, sample
    case folder(URL)
    case working(String)
    case create(URL, copy: Bool)
    case open(URL)
}

/// An opened vault. The key is its UUID, or "demo" for the bundled notes.
struct Connection {
    let key: String
    let browser: Browser
    let report: String
}

private let erased = ".deleted"

/// The vaults on this Mac: private ones, folders of the user and the demo.
/// The only place that makes, opens and removes them. Everything but the last choice runs on the vault queue.
enum VaultFiles {
    static func session() -> VaultSession { VaultSession(locks: DeviceLocks(home: support)) }

    static func support() throws -> URL {
        try FileManager.default.url(
            for: .applicationSupportDirectory, in: .userDomainMask,
            appropriateFor: nil, create: true
        )
        .appendingPathComponent(Bundle.main.bundleIdentifier ?? "com.ifyou.axonory", isDirectory: true)
    }

    static func privateRoots() throws -> URL {
        let roots = try support().appendingPathComponent("Working")
        try FileManager.default.createDirectory(
            at: roots, withIntermediateDirectories: true,
            attributes: [.posixPermissions: 0o700])
        close(try directory(roots.path))
        return roots
    }

    static func folderDrafts() throws -> URL { try support().appendingPathComponent("Folders") }
    private static func plainDrafts() throws -> URL { try support().appendingPathComponent("Drafts") }

    /// The vault to open on the next launch. Nil means that none has been chosen on this Mac yet.
    static var last: String? {
        get { UserDefaults.standard.string(forKey: "working") }
        set { UserDefaults.standard.set(newValue, forKey: "working") }
    }

    /// Where a new vault is offered to be made.
    static var documents: URL? { FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first }

    /// Private vaults by UUID.
    static func ids() throws -> [String] {
        let fs = FileManager.default
        let roots = try privateRoots()
        // What an interrupted removal has left.
        for name in try fs.contentsOfDirectory(atPath: roots.path) where name.hasSuffix(erased) {
            try? fs.removeItem(at: roots.appendingPathComponent(name))
        }
        return try fs.contentsOfDirectory(atPath: roots.path).filter {
            UUID(uuidString: $0) != nil && fs.fileExists(atPath: roots.appendingPathComponent($0 + "/" + VaultFolder.shared.INDEX).path)
        }.sorted()
    }

    /// Nil means that no vault has been chosen on this Mac yet.
    static func connect(_ selection: Selection, from old: Browser?, owner: VaultSession) throws -> Connection? {
        let roots = try privateRoots()
        let drafts = try plainDrafts()
        let locals = try folderDrafts()
        let fs = FileManager.default
        var links = FolderLink.all()
        func attach(_ vault: WorkingVault, _ url: URL, _ report: String) -> Connection {
            let link = FolderLink(url)
            if links[vault.identity]?.scoped != true || link.scoped == true { links[vault.identity] = link }
            FolderLink.store(links)
            if link.bookmark != nil, FolderLink.all()[vault.identity] == link {
                UserDefaults.standard.removeObject(forKey: pending + vault.identity)
            }
            return Connection(key: vault.identity, browser: WorkingBrowser(vault, folder: url), report: report)
        }
        let key: String
        switch selection {
        case .create(let url, let copy):
            let source = copy ? (old as? WorkingBrowser)?.vault : nil
            guard !copy || source != nil else { throw CocoaError(.fileReadUnknown) }
            let (vault, folder, report) = try FolderFiles.create(at: url, drafts: locals, from: source, owner: owner)
            return attach(vault, folder, report)
        case .open(let url):
            let (vault, folder) = try FolderFiles.open(url, drafts: locals)
            guard !fs.fileExists(atPath: roots.appendingPathComponent(vault.identity).path) else {
                throw Refusal(text: localized("Could not lock this vault. Close it in other windows and try again."))
            }
            // Two folders with one identity would share drafts and revisions.
            if let known = links[vault.identity]?.url, !FolderFiles.same(known, folder),
                let (twin, _) = try? FolderFiles.open(known, drafts: locals), twin.identity == vault.identity
            {
                throw Refusal(
                    text: localized(
                        "This is a copy of an already connected vault: %@. The copy was not opened or modified.",
                        (known.path as NSString).abbreviatingWithTildeInPath))
            }
            try owner.reserve(vault.identity, folder)
            sweepDrafts(vault.identity)
            owner.bind(vault: vault)
            return attach(vault, folder, "")
        case .restore:
            recoverRestores(owner)
            try? reclaimRestoreStages()
            guard let last else { return nil }
            key = last
        case .folder, .sample: key = UUID().uuidString.lowercased()
        case .working(let id): key = id
        case .demo: key = Place.demo
        }
        if key == Place.demo {
            return Connection(key: key, browser: try LocalVault(root: demoRoot(), drafts: drafts, demo: true), report: "")
        }
        if let link = links[key] {
            let (vault, folder) = try FolderFiles.open(link.url, drafts: locals)
            guard vault.identity == key else {
                throw Refusal(text: localized("A different vault is now at %@. Reopen the intended folder.", link.shown))
            }
            try owner.reserve(vault.identity, folder)
            sweepDrafts(vault.identity)
            owner.bind(vault: vault)
            return attach(vault, folder, "")
        }
        guard UUID(uuidString: key)?.uuidString.lowercased() == key else { throw CocoaError(.fileReadUnknown) }
        let root = roots.appendingPathComponent(key)
        let source: ImportSource
        let sourceName: String?
        switch selection {
        case .folder(let folder):
            source = try LocalVault(root: folder, drafts: drafts)
            sourceName = folder.lastPathComponent
        case .sample:
            source = Example.shared
            sourceName = nil
        default:
            try owner.reserve(key, root)
            let files = try PrivateFiles(root)
            files.sweep()
            let vault = WorkingVault(files: files)
            owner.bind(vault: vault)
            return Connection(key: key, browser: WorkingBrowser(vault, privateRoot: root), report: "")
        }
        try fs.createDirectory(at: root, withIntermediateDirectories: false, attributes: [.posixPermissions: 0o700])
        do {
            try owner.reserve(key, root)
            let vault = try WorkingVault(files: PrivateFiles(root))
            owner.bind(vault: vault)
            let report = try vault.initialize(source: source).checked().report
            rememberOrigin(key, folder: sourceName)
            return Connection(key: key, browser: WorkingBrowser(vault, privateRoot: root), report: report)
        } catch {
            // A vault that was not filled completely is unusable and must not keep a copy of the data.
            try? fs.removeItem(at: root)
            throw error
        }
    }

    /// Only after the vault is reserved: until then another window may be writing there.
    /// The service folder in the folder of the user is left alone. Other programs and other Macs write there too,
    /// and the lock of this Mac says nothing about them.
    private static func sweepDrafts(_ id: String) {
        try? PrivateFiles(folderDrafts().appendingPathComponent(id)).sweep()
    }

    static func rememberOrigin(_ id: String, folder: String?, in defaults: UserDefaults = .standard) {
        let origins = defaults.dictionaryRepresentation().compactMap { key, value in
            key.hasPrefix("origin.") ? value as? String : nil
        }
        defaults.set(VaultNames.shared.origin(folder: folder, existing: origins), forKey: "origin." + id)
    }

    /// Tells what was left out or renamed. Empty when everything went as it is.
    static func export(_ browser: WorkingBrowser, to url: URL) throws -> String {
        let target = try LocalVault(root: url, drafts: plainDrafts())
        guard try target.childrenAt(folder: "").isEmpty else { throw CocoaError(.fileWriteFileExists) }
        return try browser.vault.exportTo(target: target).checked().report
    }

    /// Inspection may settle a pending intent. Acquire again at confirmation, since the prompt holds no lock.
    static func exclusive<T>(_ owner: VaultSession, _ id: String, _ link: FolderLink?, _ work: () throws -> T) throws -> T {
        if owner.owns(id: id) { return try work() }
        if link == nil {
            try owner.reserve(id, privateRoots().appendingPathComponent(id))
        } else if !owner.prepare(id: id, root: "disconnect/" + id) {
            throw Refusal(text: localized("Could not lock this vault. Close it in other windows and try again."))
        }
        defer { owner.cancel() }
        return try work()
    }

    /// What the user loses with a vault, for the question before it.
    static func loss(_ owner: VaultSession, _ id: String, name: String, link: FolderLink?, open: Bool) throws -> VaultLoss {
        let local = try folderDrafts().appendingPathComponent(id)
        let drafts = ((try? FileManager.default.contentsOfDirectory(atPath: local.path)) ?? []).filter { $0.hasSuffix(".draft") }
        let root = try privateRoots().appendingPathComponent(id)
        let contents: Contents?
        if link != nil {
            contents = nil
        } else if owner.owns(id: id) {
            contents = owner.contents()
        } else {
            contents = (try? PrivateFiles(root)).flatMap { WorkingVault(files: $0).contents() }
        }
        return VaultLoss(id: id, name: name, link: link, contents: contents, drafts: drafts.count, open: open)
    }

    /// A vault in a folder is only forgotten. Its files are never touched, its drafts wait on this Mac.
    /// Runs inside exclusive.
    static func remove(_ loss: VaultLoss) throws -> [String] {
        if loss.link == nil {
            try erase(loss.id)
        } else {
            sweepDrafts(loss.id)
            var links = FolderLink.all()
            links[loss.id] = nil
            FolderLink.store(links)
            // It has the words of the notes and can be made again. Drafts exist nowhere else.
            try? FileManager.default.removeItem(
                at: folderDrafts().appendingPathComponent(loss.id).appendingPathComponent(VaultFolder.shared.COPY))
            try? FileManager.default.removeItem(
                at: folderDrafts().appendingPathComponent(loss.id).appendingPathComponent(VaultFolder.shared.SEARCH))
        }
        return try ids()
    }

    /// A private vault disappears at once or not at all, never by halves.
    private static func erase(_ id: String) throws {
        guard UUID(uuidString: id)?.uuidString.lowercased() == id else { throw CocoaError(.fileNoSuchFile) }
        let roots = try privateRoots()
        let gone = roots.appendingPathComponent(id + erased)
        try FileManager.default.moveItem(at: roots.appendingPathComponent(id), to: gone)
        try? FileManager.default.removeItem(at: gone)
    }

    /// The settings of a removed vault.
    static func forget(_ loss: VaultLoss) {
        if last == loss.id { last = nil }
        if loss.link == nil {
            UserDefaults.standard.removeObject(forKey: "place." + loss.id)
            UserDefaults.standard.removeObject(forKey: "origin." + loss.id)
        }
    }
}
