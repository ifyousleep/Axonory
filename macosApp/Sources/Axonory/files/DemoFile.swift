import Foundation
import VaultCore

private var manager: FileManager { .default }

func demoRoot() throws -> URL {
    let root = try manager.url(
        for: .applicationSupportDirectory, in: .userDomainMask,
        appropriateFor: nil, create: true
    )
    .appendingPathComponent(Bundle.main.bundleIdentifier ?? "com.ifyou.axonory", isDirectory: true)
    try manager.createDirectory(at: root, withIntermediateDirectories: true)
    let demo = root.appendingPathComponent("Demo", isDirectory: true)
    if !manager.fileExists(atPath: demo.path) {
        guard let bundled = Bundle.main.resourceURL?.appendingPathComponent("Demo"), manager.fileExists(atPath: bundled.path) else {
            throw CocoaError(.fileReadNoSuchFile)
        }
        let temp = root.appendingPathComponent(UUID().uuidString)
        defer { try? manager.removeItem(at: temp) }
        try manager.copyItem(at: bundled, to: temp)
        try manager.moveItem(at: temp, to: demo)
    }
    guard try demo.resourceValues(forKeys: [.isSymbolicLinkKey]).isSymbolicLink == false else {
        throw CocoaError(.fileReadNoPermission)
    }
    return demo
}

final class DemoFile: NSObject, NoteFile {
    let url: URL

    init(_ url: URL, checkpoint: URL? = nil) {
        self.url = url
        self.checkpoint = checkpoint ?? url.appendingPathExtension("draft")
    }

    /// Names the file in its checkpoint.
    var id: DocumentId { Paths.shared.document(vault: "demo", path: url.lastPathComponent)! }

    func read() throws -> String {
        guard try manager.attributesOfItem(atPath: url.path)[.type] as? FileAttributeType == .typeRegular else {
            throw CocoaError(.fileReadNoPermission)
        }
        let bytes = try Data(contentsOf: url)
        let text = String(decoding: bytes, as: UTF8.self)
        guard text.utf8.elementsEqual(bytes) else {
            throw CocoaError(.fileReadCorruptFile)
        }
        return text
    }

    let checkpoint: URL
    var hasDraft: Bool { manager.fileExists(atPath: checkpoint.path) }

    private func diskText() throws -> String? {
        do { return manager.fileExists(atPath: url.path) ? try read() : nil } catch CocoaError.fileReadCorruptFile { return nil }
    }

    func open() throws -> EditingSession {
        let data: String?
        do { data = hasDraft ? try DemoFile(checkpoint).read() : nil } catch CocoaError.fileReadCorruptFile { data = "" }
        guard let session = Recovery.shared.open(id: id, disk: try diskText(), checkpoint: data) else {
            throw CocoaError(.fileReadCorruptFile)
        }
        if session.damagedDraft {
            let backup = checkpoint.appendingPathExtension(UUID().uuidString + ".invalid")
            try manager.moveItem(at: checkpoint, to: backup)
        } else if data != nil && !session.conflict && !session.recovered {
            try persist(nil)
        }
        return session
    }

    func persist(_ data: String?) throws {
        if hasDraft {
            guard try manager.attributesOfItem(atPath: checkpoint.path)[.type] as? FileAttributeType == .typeRegular else {
                throw CocoaError(.fileWriteNoPermission)
            }
        }
        if let data {
            try Data(data.utf8).write(to: checkpoint, options: .atomic)
        } else if unlink(checkpoint.path) != 0 && errno != ENOENT {
            throw CocoaError(.fileWriteUnknown)
        }
    }

    func conflictCopy(_ text: String) throws -> URL {
        let folder = url.deletingLastPathComponent()
        let temp = folder.appendingPathComponent(UUID().uuidString)
        let name = url.deletingPathExtension().lastPathComponent
        let copy = folder.appendingPathComponent("\(name) (conflict \(UUID().uuidString.prefix(8))).md")
        try Data(text.utf8).write(to: temp, options: .withoutOverwriting)
        defer { try? manager.removeItem(at: temp) }
        try manager.moveItem(at: temp, to: copy)
        return copy
    }

    func replace(base: Note, text: String) -> SaveResult {
        let temp = url.deletingLastPathComponent().appendingPathComponent(UUID().uuidString)
        do {
            try Data(text.utf8).write(to: temp, options: .withoutOverwriting)
            defer { try? manager.removeItem(at: temp) }
            guard let disk = try diskText(), base.matches(disk: disk) else {
                return .conflict
            }
            guard rename(temp.path, url.path) == 0 else { return .failed }
            return .saved
        } catch {
            return .failed
        }
    }
}
