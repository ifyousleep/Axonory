import Foundation
import Testing
import VaultCore

@testable import Axonory

private func makeTempDirectory() throws -> URL {
    let dir = FileManager.default.temporaryDirectory
        .appendingPathComponent("axonory-swift-tests-\(UUID().uuidString)", isDirectory: true)
    try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    return dir
}

@Test func demoFileSavesAndDetectsExternalConflict() throws {
    let dir = try makeTempDirectory()
    defer { try? FileManager.default.removeItem(at: dir) }

    let noteURL = dir.appendingPathComponent("Garden.md")
    try Data("Initial".utf8).write(to: noteURL)
    let file = DemoFile(noteURL)

    let note = Note(original: try file.read())
    #expect(note.save(draft: "Updated", file: file) == .saved)
    // Plain files have no dates of the vault.
    #expect(try file.read() == "Updated")

    try Data("External change".utf8).write(to: noteURL)
    #expect(note.save(draft: "Stale edit", file: file) == .conflict)
    #expect(try file.read() == "External change")
}

@Test func demoFileRejectsInvalidUtf8AndBacksUpDamagedDraft() throws {
    let dir = try makeTempDirectory()
    defer { try? FileManager.default.removeItem(at: dir) }

    let noteURL = dir.appendingPathComponent("Note.md")
    try Data([0xFF, 0xFE, 0x00]).write(to: noteURL)
    let file = DemoFile(noteURL)
    #expect(throws: CocoaError.self) {
        _ = try file.read()
    }

    try Data("Clean note".utf8).write(to: noteURL)
    try Data("not-a-valid-draft-header".utf8).write(to: file.checkpoint)
    let recovered = try file.open()
    #expect(recovered.damagedDraft)
    #expect(!FileManager.default.fileExists(atPath: file.checkpoint.path))
    let files = try FileManager.default.contentsOfDirectory(atPath: dir.path)
    #expect(files.contains { $0.hasSuffix(".invalid") })
}
