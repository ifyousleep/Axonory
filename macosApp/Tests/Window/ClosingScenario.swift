import SwiftUI
import VaultCore

/// Quitting and crashes never lose what was typed.
@MainActor func closingScenario() throws {
    let contender = Process()
    contender.executableURL = Bundle.main.executableURL
    contender.arguments = ["occupied"]
    try contender.run()
    contender.waitUntilExit()
    precondition(contender.terminationStatus == 0)

    let beta = index.appendingPathComponent(editor.writer.doc!.version!.noteId + ".md")
    // A crash keeps the written draft, also in the middle of a save.
    try crash("draft", after: 0)
    editor = start()
    precondition(editor.writer.draft == "написано до сбоя" && editor.writer.keeping == .restored)
    for delay in [0, 0.002, 0.005, 0.01, 0.03] {
        type("до сохранения \(delay)", editor)
        editor.notes.save()
        rest(editor)
        try crash("save", after: delay)
        editor = start()
        precondition(editor.writer.draft == "написано до сбоя", editor.writer.draft)
        precondition(
            ["написано до сбоя", "до сохранения \(delay)"].contains(String(decoding: try! Data(contentsOf: beta), as: UTF8.self)))
    }

    // A crash during a save without running the UI callback keeps the latest draft typed before or after disk write.
    try crash("save-draft-before", after: 0)
    editor = start()
    precondition(
        editor.writer.doc?.body == "сохранено до сбоя" && editor.writer.draft == "черновик до callback C"
            && editor.writer.keeping == .restored && editor.writer.doc?.conflict == false, editor.writer.draft)
    let savedBefore = String(decoding: try Data(contentsOf: beta), as: UTF8.self)
    precondition(savedBefore == "сохранено до сбоя", savedBefore)

    try crash("save-draft-after", after: 0)
    editor = start()
    precondition(
        editor.writer.doc?.body == "сохранено до сбоя 2" && editor.writer.draft == "после записи C"
            && editor.writer.keeping == .restored && editor.writer.doc?.conflict == false, editor.writer.draft)
    let savedAfter = String(decoding: try Data(contentsOf: beta), as: UTF8.self)
    precondition(savedAfter == "сохранено до сбоя 2", savedAfter)

    // The main thread can still accept an edit while the vault queue is blocked.
    type("перед выходом", editor)
    editor.notes.save()
    editor.notes.edit("перед самым выходом", session: editor.notes.opened)
    precondition(editor.writer.saving)
    let quit = Termination()
    var replies = [Bool]()
    let gate = DispatchSemaphore(value: 0)
    editor.writer.keepAside {
        precondition(gate.wait(timeout: .now() + 5) == .success, "Quit blocked the main thread")
        return nil
    }
    precondition(quit.request(editor) { replies.append($0) } == .terminateLater)
    precondition(quit.request(editor) { _ in preconditionFailure("duplicate reply") } == .terminateLater)
    precondition(replies.isEmpty)
    editor.notes.edit("последний ввод", session: editor.notes.opened)
    gate.signal()
    spin { !replies.isEmpty }
    precondition(replies == [true])
    rest(editor)
    editor = start()
    precondition(
        editor.writer.draft == "последний ввод" && editor.writer.doc?.body == "перед выходом" && editor.writer.keeping == .restored)

    lateEditsDuringFinalWrite()

    // Quitting without a written draft is refused, whatever was tried before it.
    try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
    editor.notes.edit("только в окне", session: editor.notes.opened)
    let retry = Termination()
    precondition(retry.request(editor) { replies.append($0) } == .terminateLater)
    spin { replies.count == 2 }
    precondition(replies == [true, false] && editor.writer.stuck && editor.writer.draft == "только в окне")
    editor.notes.retryDraft()
    rest(editor)
    editor.notes.settle(keepMine: true, session: editor.notes.opened)
    rest(editor)
    precondition(editor.writer.stuck && editor.writer.draft == "только в окне" && editor.writer.unsaved != nil)
    try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
    editor.notes.retryDraft()
    rest(editor)
    precondition(editor.writer.keeping == .written)
    precondition(retry.request(editor) { replies.append($0) } == .terminateLater)
    spin { replies.count == 3 }
    precondition(replies == [true, false, true])
    // The text is back, but its old draft cannot be removed: it would return after a restart.
    try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
    editor.notes.edit(editor.writer.doc!.body, session: editor.notes.opened)
    spin { editor.writer.stuck }
    precondition(editor.writer.clean && !editor.writer.leave())
    try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
    editor.notes.retryDraft()
    rest(editor)
    precondition(!editor.writer.stuck && !editor.writer.stored && editor.writer.leave())
    // Quitting at once, before the disk has answered, must not miss it either.
    type("черновик, который не нужен", editor)
    precondition(editor.writer.stored)
    try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
    editor.notes.edit(editor.writer.doc!.body, session: editor.notes.opened)
    precondition(editor.writer.clean && !editor.writer.leave())
    try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
    editor.notes.retryDraft()
    rest(editor)
    precondition(!editor.writer.stuck && !editor.writer.stored && editor.writer.leave())
    // A note without edits has nothing to lose, whatever happens to the disk.
    try disk.setAttributes([.posixPermissions: 0], ofItemAtPath: index.path)
    editor.navigator.go(folder("Дом"))
    rest(editor)
    precondition(!editor.writer.stuck && editor.writer.doc?.id.path == "b.md" && !editor.writer.message.isEmpty)
    try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)

    // A conflict found by a save hides the properties, which are no longer those of the file.
    editor.navigator.go(folder(""), note("b.md"))
    rest(editor)
    type("до чужой правки", editor)
    precondition(editor.writer.header != nil)
    try Data("чужая правка".utf8).write(to: index.appendingPathComponent(editor.writer.doc!.version!.noteId + ".md"))
    editor.notes.save()
    rest(editor)
    precondition(editor.writer.doc?.conflict == true && editor.writer.header == nil)
    editor.notes.settle(keepMine: false, session: editor.notes.opened)
    rest(editor)
    precondition(editor.writer.draft == "чужая правка" && editor.writer.header != nil)

    // Quitting while a conflict is being settled does not bring the draft back.
    for mine in [true, false] {
        editor.navigator.go(folder(""), note("b.md"))
        rest(editor)
        type("спорный текст \(mine)", editor)
        try Data("чужое \(mine)".utf8).write(to: index.appendingPathComponent(editor.writer.doc!.version!.noteId + ".md"))
        editor.navigator.reload()
        rest(editor)
        precondition(editor.writer.doc?.conflict == true)
        editor.notes.settle(keepMine: mine, session: editor.notes.opened)
        precondition(editor.busy && editor.writer.leave())
        rest(editor)
        precondition(!editor.writer.stuck && !editor.writer.stored && editor.writer.draft == (mine ? "спорный текст true" : "чужое false"))
    }
    type("дальше", editor)
    editor.notes.save()
    rest(editor)

    // A file dropped on a folder is asked about first. A draft keeps it where it is.
    precondition(!editor.forms.move(Exact("c.md"), to: Exact("")) && editor.forms.move(Exact("b.md"), to: Exact("Дом")))
    rest(editor)
    precondition(editor.forms.form?.path == "Дом/b.md" && editor.forms.form?.isMove == true && editor.forms.ready(editor.forms.form!))
    editor.forms.form = nil
    editor.navigator.go(folder(""), note("b.md"))
    rest(editor)
    try leaveDraft("a.md") { $0 + " не сохранено" }
    rest(editor)
    precondition(editor.forms.move(Exact("a.md"), to: Exact("Дом")))
    rest(editor)
    precondition(editor.forms.form == nil && editor.writer.doc?.id.path == "a.md" && !editor.writer.message.isEmpty)

    // A place written by an older version has no source.
    let old = try JSONSerialization.jsonObject(with: JSONEncoder().encode(Place(route: .inbox, pick: .card("x")))) as! [String: Any]
    let older = try JSONSerialization.data(withJSONObject: old.filter { $0.key != "source" })
    precondition(try! JSONDecoder().decode(Place.self, from: older) == Place(route: .inbox, pick: .card("x")))

    // A missing vault leaves the others to choose from.
    UserDefaults.standard.set(UUID().uuidString.lowercased(), forKey: "working")
    editor = start()
    precondition(editor.session.store == nil && editor.vaults.ids.count == 2 && !editor.writer.message.isEmpty)

    // An unsent capture thought survives SIGKILL and clears after capture.
    editor.vaults.select(.working(first))
    rest(editor)
    try crash("thought", after: 0)
    editor = start()
    precondition(editor.inbox.composing && editor.inbox.thought == "мысль до сбоя")
    let thoughtDraft = index.appendingPathComponent("thought.draft")
    precondition(disk.fileExists(atPath: thoughtDraft.path))
    let beforeCount = editor.session.board!.inbox.count
    editor.inbox.capture()
    rest(editor)
    precondition(editor.session.board!.inbox.count == beforeCount + 1)
    precondition(!disk.fileExists(atPath: thoughtDraft.path) && !editor.inbox.composing && editor.inbox.thought.isEmpty)
    editor = start()
    precondition(!editor.inbox.composing && editor.inbox.thought.isEmpty)

    // A crash after publishing the thought but before removing thought.draft does not reopen or duplicate it.
    let capturedId = editor.session.board!.inbox.first { $0.text == "мысль до сбоя" }!.expected.noteId
    let text = "мысль до сбоя"
    try Data("SBT1 \(capturedId) \(text.utf16.count)\n\(text)".utf8).write(to: thoughtDraft)
    editor = start()
    precondition(!editor.inbox.composing && editor.inbox.thought.isEmpty && !disk.fileExists(atPath: thoughtDraft.path))
    precondition(editor.session.board!.inbox.count == beforeCount + 1)

    // Pressing Capture and immediately quitting (flush before main-thread callback) does not resurrect the thought.
    editor.inbox.composing = true
    editor.inbox.thought = "перед выходом"
    editor.inbox.capture()
    precondition(editor.inbox.flush())
    editor = start()
    precondition(editor.session.board!.inbox.filter { $0.text == "перед выходом" }.count == 1)
    precondition(!editor.inbox.composing && editor.inbox.thought.isEmpty && !disk.fileExists(atPath: thoughtDraft.path))

    // Invalid UTF-8 in thought.draft does not brick launch or prevent saving a new thought draft.
    try Data([0xFF, 0xFE]).write(to: thoughtDraft)
    editor = start()
    precondition(!editor.inbox.composing && editor.inbox.thought.isEmpty)
    editor.inbox.composing = true
    editor.inbox.thought = "после битого utf8"
    precondition(editor.inbox.flush())
    editor = start()
    precondition(editor.inbox.composing && editor.inbox.thought == "после битого utf8")
    editor.inbox.forget()
    rest(editor)
    precondition(!disk.fileExists(atPath: thoughtDraft.path))
}

/// Pause inside Writer.leave, after the first thought is on disk and before the matching note checkpoint.
@MainActor private func lateEditsDuringFinalWrite() {
    editor.inbox.composing = true
    editor.inbox.thought = "первая мысль"
    type("первая заметка", editor)
    let writing = Flag()
    let resume = DispatchSemaphore(value: 0)
    var snapshots = [String]()
    var replies = [Bool]()
    let quit = Termination()
    quit.thoughtWrite = { inbox in
        let write = inbox.thoughtWrite()
        snapshots.append(inbox.thought)
        let first = snapshots.count == 1
        return {
            let saved = write()
            if first {
                writing.up = true
                precondition(resume.wait(timeout: .now() + 5) == .success)
            }
            return saved
        }
    }
    precondition(quit.request(editor) { replies.append($0) } == .terminateLater)
    spin { writing.up }
    precondition(!editor.busy && replies.isEmpty)
    editor.notes.edit("поздняя заметка", session: editor.notes.opened)
    editor.inbox.thought = "поздняя мысль"
    resume.signal()
    spin { !replies.isEmpty }
    precondition(replies == [true] && snapshots == ["первая мысль", "поздняя мысль"])
    editor = start()
    precondition(editor.writer.draft == "поздняя заметка" && editor.writer.keeping == .restored)
    precondition(editor.inbox.composing && editor.inbox.thought == "поздняя мысль")
    editor.inbox.forget()
    rest(editor)
}

// Older window contract scenarios wait for a result by pumping the test run loop.
extension Writer {
    func leave() -> Bool {
        var result: Bool?
        leave(completion: { saved, _ in result = saved })
        spin { result != nil }
        return result == true
    }
}
