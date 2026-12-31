import Foundation
import VaultCore

extension VaultFiles {
    static let pending = "restore.pending."

    /// Only private scratch belongs to us after a crash. Never sweep a user-selected parent.
    static func reclaimRestoreStages() throws {
        let home = try support()
        let fs = FileManager.default
        let prefix = ".restore-"
        for name in try fs.contentsOfDirectory(atPath: home.path) where name.hasPrefix(prefix) {
            guard UUID(uuidString: String(name.dropFirst(prefix.count))) != nil else { continue }
            let stage = home.appendingPathComponent(name)
            guard let fd = try? directory(stage.path) else { continue }
            defer { close(fd) }
            if flock(fd, LOCK_EX | LOCK_NB) == 0 { try? fs.removeItem(at: stage) }
        }
    }

    static func recoveryNotice() -> String? {
        let defaults = UserDefaults.standard
        for key in defaults.dictionaryRepresentation().keys where key.hasPrefix(pending) {
            let id = String(key.dropFirst(pending.count))
            if FolderLink.all()[id] == nil, let path = defaults.string(forKey: key) {
                return localized("Restore interrupted. If the folder exists, choose Open Vault… and select %@.", path)
            }
        }
        return nil
    }

    static func rememberRestore(_ id: String, _ url: URL) throws {
        let link = FolderLink(url)
        guard let resolved = link.resolved else { throw CocoaError(.fileWriteUnknown) }
        let scope = AccessScope(resolved)
        defer { withExtendedLifetime(scope) {} }
        var links = FolderLink.all()
        guard link.scoped == true, scope.active, FolderFiles.same(resolved, url), links[id] == nil else {
            throw CocoaError(.fileWriteUnknown)
        }
        links[id] = link
        FolderLink.store(links)
        guard UserDefaults.standard.synchronize(), FolderLink.all()[id] == link else { throw CocoaError(.fileWriteUnknown) }
    }

    /// The reserved inode survives rename. Never accept this candidate into the window.
    static func restore(
        _ backup: Backup, as how: RestoreAs, under parent: URL?, owner: VaultSession, stop: Flag,
        remember: (String, URL) throws -> Void = rememberRestore
    ) throws -> URL {
        let fs = FileManager.default
        let id = backup.targetIdentity(how: how)
        let roots = try privateRoots()
        let drafts = try folderDrafts()
        let local = drafts.appendingPathComponent(id)
        let scope = parent.map(AccessScope.init)
        defer { withExtendedLifetime(scope) {} }
        guard backup.visible == (parent != nil) else { throw CocoaError(.fileWriteUnknown) }
        let base = parent?.resolvingSymlinksInPath() ?? roots
        let target = base.appendingPathComponent(backup.visible ? "Axonory-\(UUID().uuidString)" : id)
        if backup.visible { try FolderFiles.validateDestination(target, drafts) }
        func preflight(available: Int64? = nil) throws -> Int64 {
            let space = try fs.attributesOfFileSystem(forPath: base.path)[.systemFreeSize] as? NSNumber
            let free = available ?? space?.int64Value ?? 0
            let connected = owner.owns(id: id) || FolderLink.all()[id] != nil
            let occupied =
                fs.fileExists(atPath: roots.appendingPathComponent(id).path) || fs.fileExists(atPath: local.path)
                || UserDefaults.standard.string(forKey: pending + id) != nil
            try requireBackup(backup.preflight(id: id, connected: connected, occupied: occupied, available: free))
            return free
        }
        _ = try preflight()
        guard !stop.up else { throw CancellationError() }
        let scratch = try support().appendingPathComponent(".restore-\(UUID().uuidString)")
        guard mkdir(scratch.path, 0o700) == 0 else { throw CocoaError(.fileWriteUnknown) }
        let lease = try directory(scratch.path)
        defer { close(lease) }
        guard flock(lease, LOCK_EX | LOCK_NB) == 0, fs.fileExists(atPath: scratch.path) else { throw CocoaError(.fileWriteUnknown) }
        defer { try? fs.removeItem(at: scratch) }
        let stage = backup.visible ? base.appendingPathComponent(".restore-\(UUID().uuidString)") : scratch.appendingPathComponent(id)
        guard mkdir(stage.path, 0o700) == 0 else { throw CocoaError(.fileWriteUnknown) }
        let fd = try directory(stage.path)
        defer { close(fd) }
        let token = try fingerprint(fd)
        func matches(_ url: URL) -> Bool {
            guard let current = try? directory(url.path) else { return false }
            defer { close(current) }
            return (try? fingerprint(current)) == token
        }
        var reserved = false
        var published = false
        var installedDrafts = false
        var marked = false
        let defaults = UserDefaults.standard
        defer {
            if !published {
                if matches(stage) { try? fs.removeItem(at: stage) }
                if installedDrafts { try? fs.removeItem(at: local) }
                if marked { defaults.removeObject(forKey: pending + id) }
            }
            if reserved { owner.cancel() }
        }
        try owner.reserve(id, stage)
        reserved = true
        let available = try preflight()
        let files: WorkingFiles
        if backup.visible {
            guard mkdir(stage.appendingPathComponent(VaultFolder.shared.SERVICE).path, 0o700) == 0 else {
                throw CocoaError(.fileWriteUnknown)
            }
            files = try FolderFiles.files(stage, id, scratch)
        } else {
            files = try PrivateFiles(stage)
        }
        try requireBackup(backup.restoreChecked(target: files, how: how, available: available) { KotlinBoolean(bool: !stop.up) })
        guard !stop.up else { throw CancellationError() }
        _ = try preflight(available: available)
        if backup.visible {
            try fs.createDirectory(at: drafts, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
            defaults.set(target.path, forKey: pending + id)
            marked = true
            guard defaults.synchronize(), renamex_np(scratch.appendingPathComponent(id).path, local.path, UInt32(RENAME_EXCL)) == 0 else {
                throw CocoaError(.fileWriteUnknown)
            }
            installedDrafts = true
        }
        guard !stop.up, matches(stage), renamex_np(stage.path, target.path, UInt32(RENAME_EXCL)) == 0 else {
            throw CocoaError(.fileWriteUnknown)
        }
        published = true
        guard matches(target) else { throw CocoaError(.fileWriteUnknown) }
        if backup.visible {
            do {
                try remember(id, target)
                defaults.removeObject(forKey: pending + id)
            } catch {
                throw Refusal(text: localized("Folder restored but access was not saved. Choose Open Vault… and select %@.", target.path))
            }
        }
        return target
    }
}
