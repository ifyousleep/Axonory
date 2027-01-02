import SwiftUI
import VaultCore

// The window model on the real core, as one long session of a user: every scenario goes on where the last one has stopped.
// build.sh gives this process its own home and bundle ID.
precondition(support.resolvingSymlinksInPath().path.hasPrefix(home.path + "/"), "Tests must not touch the real home")

// The part of a crash: another process types into the chosen vault until it is killed.
if let mode = CommandLine.arguments.dropFirst().first {
    if mode == "restore-before-publication" { try interruptFolderRestore() }
    if mode == "roundtrip" {
        try archiveAfterRestart(CommandLine.arguments[2])
        exit(0)
    }
    if mode == "stage" { try writeWithoutEnd(CommandLine.arguments[2]) }
    let editor = start()
    if mode == "occupied" {
        precondition(editor.session.store == nil)
        precondition(editor.writer.message == localized("Could not lock this vault. Close it in other windows and try again."))
        exit(0)
    }
    if mode == "thought" {
        editor.inbox.composing = true
        editor.inbox.thought = "мысль до сбоя"
        rest(editor)
    } else if mode == "save-draft-before" {
        editor.notes.edit("сохранено до сбоя", session: editor.notes.opened)
        spin { editor.writer.keeping == .written }
        editor.notes.save()
        editor.notes.edit("черновик до callback B", session: editor.notes.opened)
        editor.notes.edit("черновик до callback C", session: editor.notes.opened)
        editor.writer.drain()
        FileHandle.standardOutput.write(Data("ready\n".utf8))
        while true { Thread.sleep(forTimeInterval: 1) }
    } else if mode == "save-draft-after" {
        editor.notes.edit("сохранено до сбоя 2", session: editor.notes.opened)
        spin { editor.writer.keeping == .written }
        editor.notes.save()
        editor.writer.drain()
        editor.notes.edit("после записи B", session: editor.notes.opened)
        editor.notes.edit("после записи C", session: editor.notes.opened)
        editor.writer.drain()
        FileHandle.standardOutput.write(Data("ready\n".utf8))
        while true { Thread.sleep(forTimeInterval: 1) }
    } else {
        editor.notes.edit("написано до сбоя", session: editor.notes.opened)
        spin { editor.writer.keeping == .written }
        if mode == "save" {
            editor.notes.save()
            editor.notes.edit("написано до сбоя", session: editor.notes.opened)
        }
    }
    FileHandle.standardOutput.write(Data("ready\n".utf8))
    while true { RunLoop.main.run(until: Date().addingTimeInterval(0.005)) }
}

for (path, text) in files {
    let url = source.appendingPathComponent(path)
    try disk.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
    try Data(text.utf8).write(to: url)
}

// The queue keeps the same promises as on Android, whatever comes between it and the main thread.
try WriterContract.shared.verify { Bench() }
try Stage1OwnerContract.shared.verify { Bench() }
// CryptoKit keeps to the format that Tink keeps to, and the encrypted exchange to the same queue.
try SyncCryptoContract.shared.verify(primitives: CryptoKitPrimitives())
try Stage2OwnerContract.shared.verify(primitives: CryptoKitPrimitives()) { Bench() }

let scenarios: [(name: String, run: @MainActor () throws -> Void)] = [
    ("FirstLaunch", firstLaunchScenario),
    ("Drafts", draftsScenario),
    ("Inbox", inboxScenario),
    ("Cards", cardsScenario),
    ("Forms", formsScenario),
    ("Files", filesScenario),
    ("Closing", closingScenario),
    ("TextView", textViewScenario),
    ("Keyboard", keyboardScenario),
    ("Removal", removalScenario),
    ("ProjectNotes", projectNotesScenario),
    ("LargeVault", largeVaultScenario),
    ("Backlog", backlogScenario),
    ("Sidebar", sidebarScenario),
    ("Links", linksScenario),
    ("CardText", cardTextScenario),
    ("Pages", pagesScenario),
    ("Markup", markupScenario),
    ("Search", searchScenario),
    ("Smooth", smoothScenario),
    ("Hurry", hurryScenario),
    ("Stages", stagesScenario),
    ("Backup", backupScenario),
    ("RecoveryKey", recoveryKeyScenario),
]
for scenario in scenarios {
    // stderr is not buffered when the runner traps on a failed precondition.
    FileHandle.standardError.write(Data("Window: \(scenario.name) started\n".utf8))
    try scenario.run()
    FileHandle.standardError.write(Data("Window: \(scenario.name) OK\n".utf8))
}
