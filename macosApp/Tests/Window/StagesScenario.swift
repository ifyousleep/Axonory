import Foundation
import VaultCore

/// The process that is killed in the middle of a write.
func writeWithoutEnd(_ path: String) throws -> Never {
    let files = try PrivateFiles(URL(fileURLWithPath: path, isDirectory: true))
    let text = String(repeating: "words ", count: 3_000_000)
    while true { autoreleasepool { files.remember(data: text) } }
}

/// The stage of a real write whose process was killed. Stopped first, so that it is certain to be there.
@MainActor private func killed(in folder: URL) throws -> URL {
    func stages() throws -> [String] { try disk.contentsOfDirectory(atPath: folder.path).filter(Shelf.staged) }
    precondition(try! stages().isEmpty)
    let child = Process()
    child.executableURL = Bundle.main.executableURL
    child.arguments = ["stage", folder.path]
    try child.run()
    var found: String?
    spin {
        kill(child.processIdentifier, SIGSTOP)
        // The signal does not wait for a call that is still on its way.
        Thread.sleep(forTimeInterval: 0.02)
        found = try! stages().first
        if found == nil { kill(child.processIdentifier, SIGCONT) }
        return found != nil
    }
    kill(child.processIdentifier, SIGKILL)
    child.waitUntilExit()
    precondition(child.terminationReason == .uncaughtSignal)
    try? disk.removeItem(at: folder.appendingPathComponent(VaultFolder.shared.COPY))
    let stage = folder.appendingPathComponent(found!)
    precondition(disk.fileExists(atPath: stage.path))
    return stage
}

@MainActor private func stale(in folder: URL) throws -> URL {
    let stage = folder.appendingPathComponent("." + UUID().uuidString)
    try Data("words".utf8).write(to: stage)
    precondition(Shelf.staged(stage.lastPathComponent))
    return stage
}

/// A write that was cut off leaves no words behind once its vault is opened or disconnected.
@MainActor func stagesScenario() throws {
    func there(_ url: URL) -> Bool { disk.fileExists(atPath: url.path) }
    func text(_ url: URL) -> String? { try? String(contentsOf: url, encoding: .utf8) }
    editor = start()
    editor.vaults.select(.sample)
    rest(editor)
    let hidden = editor.session.vault!
    let root = app.appendingPathComponent("Working/" + hidden)
    let bed = home.appendingPathComponent("Черновая")
    editor.vaults.select(.create(bed, copy: false))
    rest(editor)
    let id = editor.session.vault!
    let drafts = try VaultFiles.folderDrafts().appendingPathComponent(id)
    let draft = drafts.appendingPathComponent(UUID().uuidString.lowercased() + ".draft")
    let other = root.appendingPathComponent(UUID().uuidString.lowercased() + ".draft")
    for url in [draft, other] { try Data("kept".utf8).write(to: url) }
    // The folder belongs to the user, and another Mac may be writing there.
    let foreign = try stale(in: bed.appendingPathComponent(VaultFolder.shared.SERVICE))

    // A private vault.
    var stage = try killed(in: root)
    editor.vaults.select(.working(hidden))
    rest(editor)
    precondition(editor.session.vault == hidden && !there(stage) && text(other) == "kept", editor.writer.message)

    // A known folder, then the same one chosen in the panel.
    stage = try killed(in: drafts)
    editor.vaults.select(.working(id))
    rest(editor)
    precondition(editor.session.vault == id && !there(stage) && text(draft) == "kept", editor.writer.message)
    stage = try stale(in: drafts)
    editor.vaults.select(.open(bed))
    rest(editor)
    precondition(editor.session.vault == id && !there(stage) && text(draft) == "kept", editor.writer.message)

    // Somebody else holds the vault, so this may be the stage of a running write.
    let guest = VaultFiles.session()
    defer { guest.close() }
    func refused(_ stage: URL, _ attempt: () throws -> Void) {
        do {
            try attempt()
            preconditionFailure("An occupied vault was given away")
        } catch { precondition(error is Refusal, "\(error)") }
        precondition(text(stage) == "words")
    }
    let link = FolderLink.all()[id]!
    stage = try stale(in: drafts)
    refused(stage) { _ = try VaultFiles.connect(.working(id), from: nil, owner: guest) }
    refused(stage) { _ = try VaultFiles.connect(.open(bed), from: nil, owner: guest) }
    let loss = VaultLoss(id: id, name: "", link: link, contents: nil, drafts: 1, open: false)
    refused(stage) { _ = try VaultFiles.exclusive(guest, id, link) { try VaultFiles.remove(loss) } }
    precondition(FolderLink.all()[id] == link)
    let contender = Process()
    contender.executableURL = Bundle.main.executableURL
    contender.arguments = ["occupied"]
    try contender.run()
    contender.waitUntilExit()
    precondition(contender.terminationStatus == 0 && text(stage) == "words")
    editor.vaults.select(.working(hidden))
    rest(editor)
    let busy = try stale(in: root)
    refused(busy) { _ = try VaultFiles.connect(.working(hidden), from: nil, owner: guest) }

    // Disconnecting, when the vault is not open and when it is.
    precondition(text(stage) == "words")
    for open in [false, true] {
        if open {
            editor.vaults.select(.open(bed))
            rest(editor)
            stage = try stale(in: drafts)
        }
        precondition((editor.session.vault == id) == open)
        editor.vaults.askRemoval(id)
        rest(editor)
        precondition(there(stage), "A question changes nothing")
        editor.vaults.remove(editor.vaults.loss!)
        rest(editor)
        precondition(FolderLink.all()[id] == nil && !there(stage) && text(draft) == "kept", editor.writer.message)
    }
    precondition(text(foreign) == "words")
    stopEditor()
}
