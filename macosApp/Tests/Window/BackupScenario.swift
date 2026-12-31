import Foundation
import VaultCore

private let golden = URL(fileURLWithPath: "fixtures/backup/roundtrip.zip")
private let destination = home.appendingPathComponent("Archives")

/// Reopen by catalog ID in a fresh process, then take a live snapshot through the window's Writer.
@MainActor func archiveAfterRestart(_ id: String) throws {
    editor = start()
    editor.vaults.select(.working(id))
    rest(editor)
    precondition(editor.session.vault == id, editor.writer.message)
    let controller = editor.vaults.backup
    func save(_ drafts: Bool, cancel: Bool = false) {
        controller.create()
        spin { controller.state.configuring }
        precondition(!controller.state.drafts)
        controller.select(drafts)
        controller.start(destination)
        if cancel { controller.dismiss() }
        spin { controller.state.phase == .finished }
        controller.dismiss()
    }
    func archives() throws -> [URL] {
        try disk.contentsOfDirectory(at: destination, includingPropertiesForKeys: nil).filter { $0.pathExtension == "zip" }
    }
    save(true, cancel: true)
    precondition(try! archives().isEmpty)
    save(true)
    let file = try archives().first!
    precondition(try! Data(contentsOf: file) == Data(contentsOf: golden))
    save(false)
    let other = try archives().first { $0 != file }!
    let checked = try Archive(Flag()).load(other)
    precondition(!checked.draftsIncluded && checked.contents.drafts == 0)
    editor.vaults.select(.sample)
    rest(editor)
    let active = editor.session.vault!
    let before = try VaultFiles.ids()
    let existing = try archives()
    save(false)
    let sample = try archives().first { !existing.contains($0) }!
    controller.restore()
    precondition(controller.state.fork)
    controller.start(sample)
    spin { controller.state.phase == .finished }
    precondition(try! VaultFiles.ids().count == before.count + 1, controller.result)
    precondition(editor.session.vault == active && VaultFiles.last == active)
    controller.dismiss()
    stopEditor()
}

@MainActor func backupScenario() throws {
    stopEditor()
    try disk.createDirectory(at: destination, withIntermediateDirectories: false)
    let abandoned = app.appendingPathComponent(".restore-\(UUID().uuidString)")
    try disk.createDirectory(at: abandoned, withIntermediateDirectories: true)
    let lease = try directory(abandoned.path)
    precondition(flock(lease, LOCK_EX | LOCK_NB) == 0)
    try VaultFiles.reclaimRestoreStages()
    precondition(disk.fileExists(atPath: abandoned.path))
    close(lease)
    try VaultFiles.reclaimRestoreStages()
    precondition(!disk.fileExists(atPath: abandoned.path))
    let previous = VaultFiles.last
    let owner = VaultFiles.session()
    defer { owner.close() }
    let backup = try Archive(Flag()).load(golden)
    func refused(_ action: () throws -> Void) {
        do {
            try action()
            preconditionFailure("Expected refusal")
        } catch {}
    }
    let stop = Flag()
    stop.up = true
    refused { _ = try VaultFiles.restore(backup, as: .original, under: destination, owner: owner, stop: stop) }
    precondition(try! disk.contentsOfDirectory(atPath: destination.path).isEmpty)
    let stale = try VaultFiles.folderDrafts().appendingPathComponent(backup.identity)
    try disk.createDirectory(at: stale, withIntermediateDirectories: true)
    let draft = stale.appendingPathComponent("thought.draft")
    try Data("unrelated".utf8).write(to: draft)
    refused { _ = try VaultFiles.restore(backup, as: .original, under: destination, owner: owner, stop: Flag()) }
    precondition(try! String(contentsOf: draft, encoding: .utf8) == "unrelated")
    try disk.removeItem(at: stale)
    let target = try VaultFiles.restore(backup, as: .original, under: destination, owner: owner, stop: Flag())
    let link = FolderLink.all()[backup.identity]!
    precondition(link.bookmark != nil && FolderFiles.same(link.url, target))
    refused { _ = try VaultFiles.restore(backup, as: .original, under: destination, owner: owner, stop: Flag()) }
    let fork = try VaultFiles.restore(backup, as: .fork, under: destination, owner: owner, stop: Flag())
    let drafts = try VaultFiles.folderDrafts()
    let copy = try FolderFiles.open(fork, drafts: drafts).0
    precondition(copy.identity != backup.identity && copy.contents()?.drafts == 1)
    precondition(VaultFiles.last == previous)
    // A cached path alone can no longer open this vault.
    try disk.moveItem(at: target, to: destination.appendingPathComponent("Moved"))
    precondition(link.scoped == true)
    let child = Process()
    child.executableURL = Bundle.main.executableURL
    child.arguments = ["roundtrip", backup.identity]
    try child.run()
    child.waitUntilExit()
    precondition(child.terminationStatus == 0)

    var preserved: URL?
    refused {
        _ = try VaultFiles.restore(backup, as: .fork, under: destination, owner: owner, stop: Flag()) { _, url in
            preserved = url
            throw CocoaError(.fileWriteOutOfSpace)
        }
    }
    let orphan = try FolderFiles.open(preserved!, drafts: drafts).0
    precondition(orphan.contents()?.notes == 2 && FolderLink.all()[orphan.identity] == nil)
    precondition(VaultFiles.recoveryNotice()?.contains(preserved!.path) == true)
    let bad = destination.appendingPathComponent("bad.zip")
    try Data(contentsOf: golden).dropLast().write(to: bad)
    refused { _ = try Archive(Flag()).load(bad) }
    refused { try Archive(Flag()).publish(bad) }
    precondition(try! Data(contentsOf: bad) == Data(contentsOf: golden).dropLast())
}
