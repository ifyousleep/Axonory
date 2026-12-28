import Foundation
import Testing
import VaultCore

@testable import Axonory

private func realTemporaryDirectory() -> URL {
    let raw = FileManager.default.temporaryDirectory.path
    guard let resolved = realpath(raw, nil) else { return URL(fileURLWithPath: raw, isDirectory: true) }
    defer { free(resolved) }
    return URL(fileURLWithPath: String(cString: resolved), isDirectory: true)
}

private func makeVaultFixture() throws -> (root: URL, drafts: URL, cleanup: URL) {
    let base = realTemporaryDirectory()
        .appendingPathComponent("axonory-vault-tests-\(UUID().uuidString)", isDirectory: true)
    let root = base.appendingPathComponent("Vault", isDirectory: true)
    let drafts = base.appendingPathComponent("App/Drafts", isDirectory: true)
    try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
    try FileManager.default.createDirectory(at: drafts, withIntermediateDirectories: true)
    return (root, drafts, base)
}

@Test func localVaultListsNotesPersistsDraftsAndRejectsTraversal() throws {
    let fixture = try makeVaultFixture()
    defer { try? FileManager.default.removeItem(at: fixture.cleanup) }

    let noteURL = fixture.root.appendingPathComponent("Forest.md")
    try Data("# Forest\n".utf8).write(to: noteURL)

    let vault = try LocalVault(root: fixture.root, drafts: fixture.drafts)
    let items = try vault.list("")
    #expect(items.map(\.name) == ["Forest.md"])

    let doc = try vault.open("Forest.md")
    #expect(doc.body == "# Forest\n")
    #expect(vault.persist(id: doc.id, data: "draft"))
    #expect(try vault.list("").first?.hasDraft == true)

    #expect(throws: Error.self) {
        _ = try vault.list("../")
    }
}

@Test func localVaultRejectsOverlapWithDraftDirectory() throws {
    let base = FileManager.default.temporaryDirectory
        .appendingPathComponent("axonory-overlap-\(UUID().uuidString)", isDirectory: true)
    let drafts = base.appendingPathComponent("App/Drafts", isDirectory: true)
    try FileManager.default.createDirectory(at: drafts, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: base) }

    #expect(throws: CocoaError.self) {
        _ = try LocalVault(root: base, drafts: drafts)
    }
}
