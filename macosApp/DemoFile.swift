import Foundation
import VaultCore

private let manager = FileManager.default

func demoFiles() throws -> [URL] {
    let root = try manager.url(for: .applicationSupportDirectory, in: .userDomainMask,
                               appropriateFor: nil, create: true)
        .appendingPathComponent("dev.secondbrain.prototype", isDirectory: true)
    try manager.createDirectory(at: root, withIntermediateDirectories: true)
    let demo = root.appendingPathComponent("Demo", isDirectory: true)
    if !manager.fileExists(atPath: demo.path) {
        let temp = root.appendingPathComponent(UUID().uuidString)
        defer { try? manager.removeItem(at: temp) }
        try manager.copyItem(at: Bundle.main.resourceURL!.appendingPathComponent("Demo"), to: temp)
        try manager.moveItem(at: temp, to: demo)
    }
    guard try demo.resourceValues(forKeys: [.isSymbolicLinkKey]).isSymbolicLink == false else {
        throw CocoaError(.fileReadNoPermission)
    }
    let entries = try manager.contentsOfDirectory(at: demo, includingPropertiesForKeys: [.isRegularFileKey])
        .filter { ($0.pathExtension == "md" || $0.lastPathComponent.hasSuffix(".md.draft")) && (try? $0.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile) == true }
        .map { $0.pathExtension == "draft" ? $0.deletingPathExtension() : $0 }
    return Set(entries).sorted { $0.lastPathComponent < $1.lastPathComponent }
}

final class DemoFile: NSObject, NoteFile {
    let url: URL

    init(_ url: URL) { self.url = url }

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

    var checkpoint: URL { url.appendingPathExtension("draft") }
    var hasDraft: Bool { manager.fileExists(atPath: checkpoint.path) }

    private func diskText() throws -> String? {
        do { return manager.fileExists(atPath: url.path) ? try read() : nil }
        catch CocoaError.fileReadCorruptFile { return nil }
    }

    func open() throws -> EditingSession {
        let data: String?
        do { data = hasDraft ? try DemoFile(checkpoint).read() : nil }
        catch CocoaError.fileReadCorruptFile { data = "" }
        guard let session = Recovery.shared.open(disk: try diskText(), checkpoint: data) else {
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
        let copy = folder.appendingPathComponent("\(name) (конфликт \(UUID().uuidString.prefix(8))).md")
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
