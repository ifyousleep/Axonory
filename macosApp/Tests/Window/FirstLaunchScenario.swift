import SwiftUI
import VaultCore

/// A folder of the user becomes a vault, moves, is copied and comes back.
@MainActor func firstLaunchScenario() throws {
    // The queue keeps the same promises as on Android, whatever comes between it and the main thread.
    try WriterContract.shared.verify { Bench() }

    // Nothing is chosen on the first launch.
    editor = start()
    precondition(editor.session.store == nil && editor.session.place == nil && editor.vaults.ids.isEmpty)

    // The first launch: a vault in a folder of the user, a project, a task, a thought and a note.
    let documents = home.appendingPathComponent("Документы")
    try disk.createDirectory(at: documents, withIntermediateDirectories: true)
    let mine = documents.appendingPathComponent("Мои заметки")
    editor.vaults.select(.create(documents.appendingPathComponent(".плохое"), copy: false))
    rest(editor)
    precondition(
        editor.session.store == nil && !editor.writer.message.isEmpty && (try! disk.contentsOfDirectory(atPath: documents.path)).isEmpty)
    editor.vaults.select(.create(mine, copy: false))
    rest(editor)
    let own = editor.session.vault!
    precondition(editor.session.board?.blank == true && editor.session.store?.label == "Мои заметки" && editor.vaults.ids == [own])
    precondition(editor.session.location.map { FolderFiles.same($0, mine) } == true)
    fill(.project) { $0.title = "Сад?" }
    fill(.task) { ($0.title, $0.project, $0.priority) = ("Когда полив?", Exact("Сад?"), .high) }
    fill(.note) { ($0.custom, $0.project) = ("Заметка", nil) }
    type("[[Сад-]] и текст", editor)
    editor.notes.save()
    rest(editor)
    editor.inbox.thought = "мысль"
    editor.inbox.capture()
    rest(editor)
    let names = try disk.contentsOfDirectory(atPath: mine.path)
    precondition(Set(["Сад-.md", "Сад- — Когда полив-.md", "Заметка.md"]).isSubset(of: names) && names.count == 5)
    precondition(try! String(contentsOf: mine.appendingPathComponent("Заметка.md"), encoding: .utf8) == "[[Сад-]] и текст")
    let ids = editor.session.files.count
    precondition(ids == 4)

    // An edit in another program is simply there. With unsaved text it is a conflict.
    try Data("из другого редактора".utf8).write(to: mine.appendingPathComponent("Заметка.md"))
    editor.inbox.thought = "вторая"
    editor.inbox.capture()
    rest(editor)
    editor.navigator.look()
    rest(editor)  // reads the changed note again behind the open one
    type("моя правка", editor)
    precondition(editor.writer.doc?.conflict == true && editor.writer.draft == "моя правка" && editor.writer.keeping == .written)
    editor.notes.settle(keepMine: false, session: editor.notes.opened)
    rest(editor)
    precondition(editor.writer.draft == "из другого редактора" && editor.writer.clean)

    // The app and everything it kept privately are gone. The folder opens as the same vault.
    @MainActor func reset() throws {
        try disk.removeItem(at: app)
        UserDefaults.standard.removePersistentDomain(forName: Bundle.main.bundleIdentifier!)
    }
    let listed = try disk.contentsOfDirectory(atPath: mine.path).sorted()
    try reset()
    editor = start()
    precondition(editor.session.store == nil && editor.vaults.ids.isEmpty && editor.writer.message.isEmpty)
    editor.vaults.select(.open(documents))
    rest(editor)
    precondition(editor.session.store == nil && editor.writer.message.contains("Мои заметки"))
    editor.vaults.select(.open(mine))
    rest(editor)
    precondition(
        editor.session.vault == own && editor.vaults.ids == [own] && editor.session.board?.projects == ["Сад?"]
            && editor.session.board?.inbox.count == 2)
    precondition(editor.writer.message.contains("Projects: 1 · tasks: 1 · inbox & notes: 3"), editor.writer.message)
    precondition(try! disk.contentsOfDirectory(atPath: mine.path).sorted() == listed)
    editor.vaults.select(.open(mine))
    rest(editor)
    precondition(editor.session.vault == own && editor.vaults.ids == [own])

    // A copy made in the Finder has the same identity and must not share its drafts.
    let twin = documents.appendingPathComponent("Копия")
    try disk.copyItem(at: mine, to: twin)
    editor.vaults.select(.open(twin))
    rest(editor)
    precondition(editor.writer.message.contains("copy") && editor.session.location.map { FolderFiles.same($0, mine) } == true)
    try disk.removeItem(at: twin)

    // The folder follows a new name and is asked for again when it is gone.
    let renamed = documents.appendingPathComponent("Новое имя")
    try disk.moveItem(at: mine, to: renamed)
    editor = start()
    precondition(editor.session.vault == own && editor.session.store?.label == "Новое имя")
    let away = home.appendingPathComponent("away.zip")
    try disk.moveItem(at: renamed.appendingPathComponent(".axonory"), to: away)
    editor = start()
    precondition(
        editor.session.store == nil && editor.vaults.ids == [own] && editor.writer.message.contains("No Axonory vault"),
        editor.writer.message)
    try disk.moveItem(at: away, to: renamed.appendingPathComponent(".axonory"))
    editor.vaults.select(.working(own))
    rest(editor)
    precondition(editor.session.vault == own)

    // A private vault gets a copy in a folder and stays as it was.
    editor.vaults.select(.sample)
    rest(editor)
    let hidden = editor.session.vault!
    let tasks = editor.session.board!.projects
    precondition(editor.session.location == nil)
    editor.vaults.select(.create(documents.appendingPathComponent("Из приложения"), copy: true))
    rest(editor)
    precondition(
        editor.session.location != nil && editor.session.board?.projects == tasks && editor.vaults.ids.contains(hidden)
            && editor.vaults.ids.count == 3)
    try reset()
    editor = start()
}
