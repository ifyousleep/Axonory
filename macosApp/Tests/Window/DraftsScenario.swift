import SwiftUI
import VaultCore

/// Unsaved text survives navigation, a restart and a disk that refuses to write.
@MainActor func draftsScenario() throws {
    // A thought typed while an import runs belongs to the user.
    editor.vaults.select(.folder(source))
    editor.inbox.thought = "важная мысль"
    rest(editor)
    precondition(editor.inbox.thought == "важная мысль" && editor.session.place == Place(route: .inbox))
    editor.inbox.thought = ""
    first = editor.session.vault!

    // Only the newest of several quick choices is carried out, the current row included.
    editor.navigator.go(folder(""), note("a.md"))
    rest(editor)
    editor.navigator.go(folder(""), note("b.md"))
    editor.navigator.go(folder(""), note("c.md"))
    editor.navigator.go(folder(""), note("a.md"))
    rest(editor)
    precondition(editor.session.place?.pick == note("a.md") && editor.writer.doc?.id.path == "a.md")

    // The text is saved on the way to another note, and nothing is left to do for it.
    type("альфа и", editor)
    precondition(editor.writer.keeping == .written && editor.writer.stored)
    editor.navigator.go(folder("Дом/Глубже"), note("Дом/Глубже/d.md"))
    rest(editor)
    precondition(editor.session.expanded.contains(Exact("Дом")) && editor.writer.doc?.id.path == "Дом/Глубже/d.md")
    editor.navigator.go(folder(""), note("a.md"))
    rest(editor)
    precondition(editor.writer.draft == "альфа и" && editor.writer.clean && !editor.writer.stored && editor.drafted.isEmpty)

    // A draft survives a restart, together with the place.
    type("альфа и черновик", editor)
    precondition(editor.writer.keeping == .written && editor.writer.stored)
    editor = start()
    precondition(editor.session.vault == first && editor.session.place == Place(route: folder(""), pick: note("a.md")))
    precondition(editor.writer.draft == "альфа и черновик")

    // A folder that cannot be read changes neither the vault, the row nor the text.
    let locked = home.appendingPathComponent("locked")
    try disk.createDirectory(at: locked, withIntermediateDirectories: true, attributes: [.posixPermissions: 0])
    editor.vaults.select(.folder(locked))
    rest(editor)
    precondition(editor.session.vault == first && editor.writer.draft == "альфа и черновик" && !editor.writer.message.isEmpty)
    precondition(editor.vaults.ids == [first])

    // A draft that cannot be written keeps the window where it is.
    index = app.appendingPathComponent("Working/" + first)
    try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
    editor.notes.edit("не пишется", session: editor.notes.opened)
    spin { editor.writer.stuck }
    editor.navigator.go(folder(""), note("b.md"))
    rest(editor)
    precondition(editor.writer.stuck && editor.writer.doc?.id.path == "a.md" && editor.writer.draft == "не пишется")
    editor.vaults.select(.sample)
    rest(editor)
    precondition(editor.session.vault == first && editor.writer.draft == "не пишется")
    try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
    editor.navigator.reload()
    rest(editor)
    precondition(!editor.writer.stuck && editor.writer.draft == "не пишется")

    // Closing without writing keeps the folder.
    editor.navigator.discard()
    rest(editor)
    precondition(
        editor.session.place == Place(route: folder("")) && editor.writer.doc == nil && editor.writer.clean && !editor.session.files.isEmpty
    )

    // Saving confirms the text and keeps what was typed meanwhile.
    editor.navigator.go(folder(""), note("b.md"))
    rest(editor)
    type("бета 2", editor)
    editor.notes.save()
    editor.notes.edit("бета 3", session: editor.notes.opened)
    rest(editor)
    precondition(editor.writer.draft == "бета 3" && editor.writer.doc?.body == "бета 2" && editor.writer.keeping == .written)
    editor.notes.save()
    rest(editor)
    precondition(editor.writer.clean && editor.writer.keeping == .settled && !editor.writer.stored)

    // An edit is given up in the editor, too, together with its draft.
    type("бета 4", editor)
    editor.notes.discarding = true
    precondition(editor.asking && editor.discarding != nil)
    editor.discardDraft()
    rest(editor)
    precondition(!editor.asking && editor.writer.draft == "бета 3" && editor.writer.clean && !editor.writer.stored)
    precondition(editor.writer.doc?.hasDraft == false)

    // Reading again finds a change made outside and never hides the conflict.
    editor.navigator.go(folder(""), note("c.md"))
    rest(editor)
    try Data("чужая гамма".utf8).write(to: stored("гамма", first))
    editor.navigator.reload()
    rest(editor)
    precondition(editor.writer.doc?.conflict == true && editor.session.failure?.path == "c.md")
    let stale = editor.notes.opened - 1
    editor.notes.settle(keepMine: false, session: stale)
    rest(editor)
    precondition(editor.writer.doc?.conflict == true)
    editor.notes.settle(keepMine: false, session: editor.notes.opened)
    rest(editor)
    precondition(editor.writer.doc?.conflict == false && editor.writer.draft == "чужая гамма" && editor.session.failure == nil)

    // A rejected command leaves the selected card alone.
    editor.navigator.go(.project(Exact("Сад")))
    rest(editor)
    let card = editor.session.board!.openTasks[0].change.expected.noteId
    editor.navigator.go(.project(Exact("Сад")), .card(card))
    rest(editor)
    // "Озеро.md" is an ordinary note, so the suggested path is taken. The form says so before the core does.
    editor.forms.propose(.project, title: "Озеро")
    rest(editor)
    precondition(
        editor.forms.form?.path == "Озеро.md" && editor.forms.problems(in: editor.forms.form!).file != nil
            && !editor.forms.ready(editor.forms.form!))
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    precondition(editor.forms.form != nil && editor.session.place == Place(route: .project(Exact("Сад")), pick: .card(card)))
    editor.forms.form = nil

    // A form opened for one vault does nothing in another.
    editor.navigator.go(folder(""), note("c.md"))
    rest(editor)
    editor.forms.move()
    var move = editor.forms.form!
    move.custom = "унесённая.md"
    editor.forms.propose(.note)
    var new = editor.forms.form!
    (new.custom, new.project) = ("чужая", nil)
    precondition(editor.forms.ready(move) && editor.forms.ready(new) && new.path == "чужая.md")
    editor.vaults.select(.sample)
    rest(editor)
    second = editor.session.vault!
    precondition(
        editor.forms.form == nil && second != first && editor.vaults.ids.count == 2 && editor.session.place == Place(route: .inbox))
    let before = editor.session.place
    editor.forms.submit(move)
    rest(editor)
    editor.forms.submit(new)
    rest(editor)
    precondition(editor.session.place == before)
    editor.navigator.go(folder(""))
    rest(editor)
    precondition(!editor.session.files.isEmpty && !editor.session.files.contains { $0.name == "чужая.md" })
    editor.navigator.go(.inbox)
    rest(editor)

    // A capture goes to the Inbox and clears only the text that was sent.
    editor.inbox.thought = "мысль 🌱\nвторая строка"
    editor.inbox.capture()
    rest(editor)
    precondition(editor.inbox.thought.isEmpty && editor.session.board?.inbox.contains { $0.text == "мысль 🌱\nвторая строка" } == true)

    // The first vault returns to its own place, and the moved note is followed.
    editor.vaults.select(.working(first))
    rest(editor)
    precondition(editor.session.place == Place(route: folder(""), pick: note("c.md")))
    editor.forms.move()
    rest(editor)
    precondition(editor.forms.folders.map(\.text) == ["", "Дом", "Дом/Глубже", "Сад"] && !editor.forms.ready(editor.forms.form!))
    editor.forms.form!.folder = Exact("Дом")
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    precondition(editor.forms.form == nil)
    precondition(editor.session.place == Place(route: folder("Дом"), pick: note("Дом/c.md")) && editor.writer.draft == "чужая гамма")

    // The last copy of a deleted file stays in the window.
    try disk.removeItem(at: stored("чужая гамма", first))
    editor.navigator.reload()
    rest(editor)
    precondition(editor.writer.doc?.missing == true && editor.writer.draft == "чужая гамма")
    editor.notes.settle(keepMine: true, session: editor.notes.opened)
    rest(editor)
    precondition(editor.writer.doc?.missing == false && editor.writer.draft == "чужая гамма" && editor.session.failure == nil)

    // The Inbox command opens the Inbox even after the list of problems.
    precondition(editor.session.board?.problems.isEmpty == false)
    editor.navigator.go(.problems)
    rest(editor)
    precondition(editor.session.place?.route == .problems)
    // Its rows open their files.
    let odd = editor.session.lists.problems.first { $0.path == "Сад/Спорная.md" }!
    precondition(odd.opens && odd.title == "спорная" && odd.text.contains("status"))
    editor.navigator.open(odd)
    rest(editor)
    precondition(editor.writer.doc?.id.path == "Сад/Спорная.md" && editor.session.place?.route == folder("Сад"))
    editor.navigator.open(section: 1)
    rest(editor)
    precondition(editor.session.place?.route == .inbox)
}
