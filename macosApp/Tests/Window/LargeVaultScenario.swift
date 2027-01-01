import SwiftUI
import VaultCore

/// Reading many notes for the first time can be stopped and goes on later.
@MainActor func largeVaultScenario() throws {
    // Many notes that this Mac has never read. The reading can be stopped, and nothing incomplete is shown.
    let many = home.appendingPathComponent("many")
    try disk.createDirectory(at: many.appendingPathComponent("Склад"), withIntermediateDirectories: true)
    for i in 0..<600 {
        try Data("---\ntype: task\nproject: Склад\nstatus: open\n---\n# Задача \(i)\n".utf8).write(
            to: many.appendingPathComponent("Склад/\(i).md"))
    }
    editor.session.desk.idles = false  // the queue would be faster than this test
    editor.vaults.select(.folder(many))
    rest(editor)
    precondition(editor.session.reading?.stopped == false)
    editor.navigator.stop()
    precondition(editor.session.reading?.stopped == true && editor.session.board == nil && editor.session.failure == nil)
    editor.session.desk.idles = true
    editor.navigator.go(.folder(Exact("")))
    rest(editor)
    precondition(editor.session.files.map(\.name) == ["Склад"] && editor.session.reading?.stopped == true)
    editor.inbox.thought = "не ждёт"
    editor.inbox.capture()
    rest(editor)
    precondition(editor.inbox.thought.isEmpty && editor.session.board == nil && editor.session.failure == nil)
    editor.navigator.go(.inbox)
    rest(editor)
    precondition(editor.session.reading?.stopped == true && editor.session.board == nil)
    // A step in the middle of the reading is carried out first.
    editor.navigator.resume()
    editor.navigator.go(.folder(Exact("")))
    rest(editor)
    precondition(editor.session.reading == nil && editor.session.place?.route == .folder(Exact("")))
    precondition(editor.session.board?.taskCount == 600 && editor.session.lists.inbox.map(\.text) == ["не ждёт"])
    // The next start shows the lists before it looks at the files. The window before it is gone and hears nothing more.
    let closed = editor!
    let parting = closed.session.state
    closed.close()
    closed.writer.drain()
    closed.navigator.go(.inbox)
    rest(closed)
    precondition(closed.session.state === parting && closed.session.place?.route == .folder(Exact("")))
    editor = Editor()
    spin { editor.session.store != nil }
    precondition(editor.session.board?.taskCount == 600 && editor.session.reading == nil)
    rest(editor)
    // A missing file is reported while the rest of the board stays available.
    editor.navigator.go(.inbox)
    rest(editor)
    precondition(editor.writer.doc == nil)
    let hole = try stored("# Задача 7\n", editor.session.own!.identity)
    let spare = home.appendingPathComponent("aside.md")
    try disk.moveItem(at: hole, to: spare)
    editor.navigator.look()
    rest(editor)
    precondition(
        editor.session.board?.taskCount == 599 && editor.session.board?.unread.first?.path == "Склад/7.md" && editor.session.reading == nil)
    try disk.moveItem(at: spare, to: hole)
    editor.navigator.look()
    rest(editor)
    precondition(editor.session.board?.taskCount == 600 && editor.session.failure == nil)
}
