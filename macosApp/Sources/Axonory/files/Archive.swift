import Foundation
import VaultCore

func requireBackup(_ problem: BackupProblem?) throws {
    guard let problem else { return }
    let message: String
    switch problem.issue {
    case .cancelled: throw CancellationError()
    case .noSpace: message = localized("Not enough space to restore this vault.")
    case .wrongIdentity: message = localized("This vault ID is in use. Restore an independent copy.")
    case .notEmpty: message = localized("Existing files or drafts would be overwritten. Restore an independent copy.")
    case .inconsistent: message = localized("Resolve the conflicting edit or draft and try again.")
    case .unreadable: message = localized("File could not be read. Check access and try again.")
    case .missing: message = localized("A registered file is missing.")
    case .limit: message = localized("Backup limit exceeded. Each note, attachment and previous version must fit in 4 MiB.")
    case .unknownVersion: message = localized("Unsupported backup version.")
    case .notWritten: message = localized("Write failed. Check free space and permissions.")
    default: message = localized("Invalid or damaged backup.")
    }
    throw Refusal(text: message + (problem.path.map { " " + $0 } ?? ""))
}

/// One serial user at a time. FrozenBackup takes its spool along when it leaves Writer.
final class Archive: NSObject, BackupBuffer {
    let stop: Flag
    private let file: FileHandle
    private(set) var size: Int64 = 0

    init(_ stop: Flag) throws {
        self.stop = stop
        let path = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString).path
        let fd = open(path, O_CREAT | O_EXCL | O_RDWR | O_CLOEXEC, 0o600)
        guard fd >= 0 else { throw CocoaError(.fileWriteUnknown) }
        file = FileHandle(fileDescriptor: fd, closeOnDealloc: true)
        guard unlink(path) == 0 else { throw CocoaError(.fileWriteUnknown) }
    }

    func pack(_ snapshot: FrozenBackup) throws {
        try requireBackup(snapshot.pack(target: self) { [stop] in KotlinBoolean(bool: !stop.up) }.problem)
    }

    func reset() throws {
        try file.truncate(atOffset: 0)
        size = 0
    }

    func read(offset: Int64, count: Int32) throws -> KotlinByteArray {
        let data = try chunk(offset, Int(count))
        let bytes = KotlinByteArray(size: count)
        for (index, byte) in data.enumerated() { bytes.set(index: Int32(index), value: Int8(bitPattern: byte)) }
        return bytes
    }

    private func chunk(_ offset: Int64, _ count: Int) throws -> Data {
        guard !stop.up else { throw CancellationError() }
        try file.seek(toOffset: UInt64(offset))
        let data = try file.read(upToCount: count) ?? Data()
        guard data.count == count else { throw CocoaError(.fileReadCorruptFile) }
        return data
    }

    func append(bytes: KotlinByteArray) throws {
        var data = Data(capacity: Int(bytes.size))
        for index in 0..<bytes.size { data.append(UInt8(bitPattern: bytes.get(index: index))) }
        try append(data)
    }

    private func append(_ data: Data) throws {
        guard !stop.up else { throw CancellationError() }
        try file.seek(toOffset: UInt64(size))
        try file.write(contentsOf: data)
        size += Int64(data.count)
    }

    func load(_ url: URL) throws -> Backup {
        let scope = AccessScope(url)
        defer { withExtendedLifetime(scope) {} }
        let fd = open(url.path, O_RDONLY | O_NONBLOCK | O_NOFOLLOW | O_CLOEXEC)
        guard fd >= 0 else { throw CocoaError(.fileReadNoPermission) }
        let input = FileHandle(fileDescriptor: fd, closeOnDealloc: true)
        defer { try? input.close() }
        var info = stat()
        guard fstat(fd, &info) == 0, info.st_mode & S_IFMT == S_IFREG, info.st_size <= UInt32.max else {
            throw CocoaError(.fileReadTooLarge)
        }
        while size < info.st_size {
            guard let data = try input.read(upToCount: Int(min(262144, info.st_size - size))), !data.isEmpty else {
                throw CocoaError(.fileReadCorruptFile)
            }
            try append(data)
        }
        guard (try input.read(upToCount: 1) ?? Data()).isEmpty else { throw CocoaError(.fileReadCorruptFile) }
        let result = Backup.companion.check(source: self)
        try requireBackup(result.problem)
        guard let backup = result.backup else { throw CocoaError(.fileReadCorruptFile) }
        return backup
    }

    func publish(_ url: URL) throws {
        let parent = url.deletingLastPathComponent()
        let scope = AccessScope(parent)
        defer { withExtendedLifetime(scope) {} }
        let dir = try directory(parent.resolvingSymlinksInPath().path)
        defer { close(dir) }
        let stage = ".\(UUID().uuidString).partial"
        let fd = openat(dir, stage, O_RDWR | O_CREAT | O_EXCL | O_CLOEXEC, 0o600)
        guard fd >= 0 else { throw CocoaError(.fileWriteUnknown) }
        let output = FileHandle(fileDescriptor: fd, closeOnDealloc: true)
        var published = false
        defer {
            try? output.close()
            if !published { unlinkat(dir, stage, 0) }
        }
        func transfer(compare: Bool) throws {
            var offset: Int64 = 0
            while offset < size {
                let data = try chunk(offset, Int(min(262144, size - offset)))
                if compare {
                    guard try output.read(upToCount: data.count) == data else { throw CocoaError(.fileWriteUnknown) }
                } else {
                    try output.write(contentsOf: data)
                }
                offset += Int64(data.count)
            }
        }
        try transfer(compare: false)
        try output.synchronize()
        try output.seek(toOffset: 0)
        try transfer(compare: true)
        guard try output.seekToEnd() == size, !stop.up else { throw CocoaError(.fileWriteUnknown) }
        let name = url.lastPathComponent
        guard renameatx_np(dir, stage, dir, name, UInt32(RENAME_EXCL)) == 0 else { throw CocoaError(.fileWriteUnknown) }
        published = true
        try verifyName(fd, name)
        let final = openat(dir, name, O_RDONLY | O_NONBLOCK | O_NOFOLLOW | O_CLOEXEC)
        guard final >= 0 else { throw CocoaError(.fileWriteUnknown) }
        defer { close(final) }
        guard try fingerprint(final) == fingerprint(fd), lseek(final, 0, SEEK_END) == size else { throw CocoaError(.fileWriteUnknown) }
    }
}
