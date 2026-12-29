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

@Test func upgradeKeepsPrivateNumbersAcrossRestartsAndRemoval() throws {
    let fixture = try makeVaultFixture()
    defer { try? FileManager.default.removeItem(at: fixture.cleanup) }
    let suite = UUID().uuidString
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let first = "10000000-0000-4000-8000-000000000001"
    let second = "20000000-0000-4000-8000-000000000002"
    func seed(_ id: String) throws -> URL {
        let root = fixture.root.appendingPathComponent(id)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: false)
        let vault = try WorkingVault(files: PrivateFiles(root))
        _ = try vault.initialize(source: nil).checked()
        let created = try vault.create(path: "Note.md", text: "Сад • " + id).checked()
        let note = try #require(created.document?.version?.noteId)
        return root.appendingPathComponent(note + ".md")
    }
    let note = try seed(second)
    let original = try Data(contentsOf: note)
    _ = try seed(first)
    #expect(try VaultFiles.ids(in: fixture.root, defaults: defaults) == [first, second])
    let label = WorkingBrowser.name(second, in: defaults)
    #expect(label.hasSuffix(" 2"))
    #expect(WorkingBrowser.name(first, in: defaults).hasSuffix(" 1"))
    let reopened = try #require(UserDefaults(suiteName: suite))
    let earlier = "00000000-0000-4000-8000-000000000003"
    _ = try seed(earlier)
    _ = try VaultFiles.ids(in: fixture.root, defaults: reopened)
    #expect(WorkingBrowser.name(earlier, in: reopened).hasSuffix(" 3"))
    try FileManager.default.removeItem(at: fixture.root.appendingPathComponent(first))
    reopened.removeObject(forKey: "origin." + first)
    #expect(try VaultFiles.ids(in: fixture.root, defaults: reopened) == [earlier, second])
    #expect(WorkingBrowser.name(second, in: reopened) == label)
    #expect(try Data(contentsOf: note) == original)
}

@Test func privateNamesSurviveReopeningPreferences() throws {
    let suite = UUID().uuidString
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let sample = UUID().uuidString
    let copy = UUID().uuidString
    let legacy = WorkingBrowser.name(copy, in: defaults)
    VaultFiles.rememberOrigin(sample, folder: nil, in: defaults)
    VaultFiles.rememberOrigin(copy, folder: "Garden", in: defaults)
    let reopened = try #require(UserDefaults(suiteName: suite))
    let label = WorkingBrowser.name(copy, in: reopened)
    #expect(label.contains("Garden"))
    #expect(!label.contains(String(copy.prefix(8))))
    #expect(WorkingBrowser.name(sample, in: reopened) != label)
    #expect(WorkingBrowser.name(sample, in: reopened) != legacy)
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

private func hdiutil(_ arguments: String...) throws {
    let process = Process()
    process.executableURL = URL(fileURLWithPath: "/usr/bin/hdiutil")
    process.arguments = arguments
    process.standardOutput = FileHandle.nullDevice
    try process.run()
    process.waitUntilExit()
    guard process.terminationStatus == 0 else { throw CocoaError(.fileWriteUnknown) }
}

/// Memory sticks know no exclusive rename, so only a real volume of each kind tells whether an export gets there.
@Test(arguments: ["APFS", "ExFAT", "MS-DOS FAT32"])
func exportReachesEveryVolumeAndNeverOverwrites(system: String) throws {
    let fixture = try makeVaultFixture()
    defer { try? FileManager.default.removeItem(at: fixture.cleanup) }
    let image = fixture.cleanup.appendingPathComponent("disk.dmg").path
    try hdiutil("create", "-quiet", "-size", "64m", "-fs", system, "-volname", "EXPORT", image)
    try hdiutil("attach", "-quiet", "-nobrowse", "-mountpoint", fixture.root.path, image)
    defer { try? hdiutil("detach", "-quiet", "-force", fixture.root.path) }

    let vault = try LocalVault(root: fixture.root, drafts: fixture.drafts)
    let folder = fixture.root.appendingPathComponent("Лес", isDirectory: true)
    #expect(try vault.add(path: "Лес", binary: false, data: nil) == .ok)
    #expect(try vault.add(path: "Лес/Кедр.md", binary: false, data: "кедр") == .ok)
    #expect(try vault.add(path: "Лес/схема.png", binary: true, data: "AP8=") == .ok)
    #expect(try vault.add(path: "Лес/Кедр.md", binary: false, data: "другое") == .conflict)
    if system != "APFS" {
        // There is room for one more copy of the next file, but not for two.
        let room = try #require(try FileManager.default.attributesOfFileSystem(forPath: fixture.root.path)[.systemFreeSize] as? Int)
        try Data(count: room - 5_000_000).write(to: fixture.root.appendingPathComponent("filler"))
    }
    #expect(try vault.add(path: "Лес/Большой.md", binary: false, data: String(repeating: "x", count: 3_000_000)) == .ok)
    #expect(try String(contentsOf: folder.appendingPathComponent("Кедр.md"), encoding: .utf8) == "кедр")
    #expect(try Data(contentsOf: folder.appendingPathComponent("схема.png")) == Data([0x00, 0xff]))
    // Nothing unfinished stays beside the files.
    #expect(try vault.childrenAt(folder: "Лес").filter { !$0.name.hasPrefix("._") }.count == 3)
}
