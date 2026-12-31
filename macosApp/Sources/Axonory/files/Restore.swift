import CryptoKit
import Foundation
import VaultCore

/// The two directories keep their fingerprints across the two exclusive renames.
/// An absent destination alone cannot distinguish a crash from an unplugged drive.
private struct PendingRestore: Codable {
    let target: URL
    let stage: URL
    let root: String
    let drafts: String

    /// A replacement directory, new file or edited draft must not be swept on restart.
    static func draftStamp(_ url: URL) throws -> String {
        let fd = try directory(url.path)
        defer { close(fd) }
        var hash = SHA256()
        for name in try everything(fd).sorted() {
            var info = stat()
            guard fstatat(fd, name, &info, AT_SYMLINK_NOFOLLOW) == 0, info.st_mode & S_IFMT == S_IFREG else {
                throw CocoaError(.fileReadUnknown)
            }
            let change = info.st_ctimespec
            hash.update(data: Data("\(name)\0\(info.st_ino):\(info.st_size):\(change.tv_sec):\(change.tv_nsec)\0".utf8))
        }
        return try fingerprint(fd) + ":" + Data(hash.finalize()).base64EncodedString()
    }
}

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

    /// Also run on retry: the picker can grant access that was unavailable at launch.
    private static func recoverUnpublished(_ id: String, owner: VaultSession) {
        let defaults = UserDefaults.standard
        let key = pending + id
        guard let data = defaults.data(forKey: key), let record = try? JSONDecoder().decode(PendingRestore.self, from: data),
            !owner.owns(id: id), owner.prepare(id: id, root: record.root)
        else { return }
        defer { owner.cancel() }
        guard defaults.data(forKey: key) == data, FolderLink.all()[id] == nil,
            let stage = try? directory(record.stage.path)
        else { return }
        defer { close(stage) }
        var info = stat()
        guard let privateVault = try? privateRoots().appendingPathComponent(id),
            lstat(privateVault.path, &info) == -1, errno == ENOENT,
            (try? fingerprint(stage)) == record.root,
            lstat(record.target.path, &info) == -1, errno == ENOENT,
            let local = try? folderDrafts().appendingPathComponent(id)
        else { return }
        if lstat(local.path, &info) == 0 {
            // Moving first makes rollback restartable even if recursive cleanup is interrupted.
            guard (try? PendingRestore.draftStamp(local)) == record.drafts,
                let scratch = try? support().appendingPathComponent(".restore-\(UUID().uuidString)"),
                renamex_np(local.path, scratch.path, UInt32(RENAME_EXCL)) == 0
            else { return }
            try? FileManager.default.removeItem(at: scratch)
        } else if errno != ENOENT {
            return
        }
        defaults.removeObject(forKey: key)
    }

    static func recoverRestores(_ owner: VaultSession) {
        for key in UserDefaults.standard.dictionaryRepresentation().keys where key.hasPrefix(pending) {
            recoverUnpublished(String(key.dropFirst(pending.count)), owner: owner)
        }
    }

    static func recoveryNotice() -> String? {
        let defaults = UserDefaults.standard
        for key in defaults.dictionaryRepresentation().keys where key.hasPrefix(pending) {
            let id = String(key.dropFirst(pending.count))
            let record = defaults.data(forKey: key).flatMap { try? JSONDecoder().decode(PendingRestore.self, from: $0) }
            if FolderLink.all()[id] == nil, let path = record?.target.path ?? defaults.string(forKey: key) {
                if !FileManager.default.fileExists(atPath: path) {
                    return localized(
                        "Restore interrupted. Check the drive and retry with the same parent folder. Expected location: %@.", path)
                }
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
        beforePublish: () -> Void = {}, remember: (String, URL) throws -> Void = rememberRestore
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
                || UserDefaults.standard.object(forKey: pending + id) != nil
            try requireBackup(backup.preflight(id: id, connected: connected, occupied: occupied, available: free))
            return free
        }
        guard !stop.up else { throw CancellationError() }
        if backup.visible { recoverUnpublished(id, owner: owner) }
        _ = try preflight()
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
            let stagedDrafts = scratch.appendingPathComponent(id)
            let record = try PendingRestore(target: target, stage: stage, root: token, drafts: PendingRestore.draftStamp(stagedDrafts))
            defaults.set(try JSONEncoder().encode(record), forKey: pending + id)
            marked = true
            guard defaults.synchronize(), renamex_np(stagedDrafts.path, local.path, UInt32(RENAME_EXCL)) == 0 else {
                throw CocoaError(.fileWriteUnknown)
            }
            installedDrafts = true
            beforePublish()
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
