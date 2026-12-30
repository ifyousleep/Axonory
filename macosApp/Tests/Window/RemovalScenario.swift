import SwiftUI
import VaultCore

/// Deletion, the trash and vaults that go away.
@MainActor func removalScenario() throws {
    // Deletion. A vault of its own in a folder: every file is in sight.
    editor.writer.speaks = { _ in }
    let bed = home.appendingPathComponent("Грядка")
    editor.vaults.select(.create(bed, copy: false))
    rest(editor)
    let bedID = editor.session.vault!
    @MainActor func visible() -> Set<String> { Set(try! disk.contentsOfDirectory(atPath: bed.path).filter { !$0.hasPrefix(".") }) }
    fill(.project) { $0.title = "Сад" }
    fill(.project) { $0.title = "Дом" }
    for title in ["Раз", "Два"] { fill(.task) { ($0.title, $0.project, $0.priority) = (title, Exact("Сад"), .medium) } }
    fill(.note) { ($0.custom, $0.project) = ("Заметка", nil) }
    type("нужный текст", editor)
    precondition(editor.deletable == nil, "Unsaved text must stop a deletion")
    editor.trash.ask(editor.writer.doc!.version)
    rest(editor)
    editor.trash.send(TrashIntentDelete.shared)
    rest(editor)
    precondition(visible().contains("Заметка.md") && editor.writer.draft == "нужный текст" && !editor.writer.message.isEmpty)
    editor.trash.send(TrashIntentKeep.shared)
    editor.notes.save()
    rest(editor)

    // The open note goes to the trash and comes back with its text.
    editor.trash.ask(editor.deletable)
    rest(editor)
    precondition(
        editor.trash.state.removing?.note.displayTitle == "нужный текст" && editor.trash.state.removing?.impact == nil && editor.asking)
    editor.trash.send(TrashIntentDelete.shared)
    rest(editor)
    precondition(
        editor.writer.doc == nil && editor.session.place == Place(route: folder("")) && editor.writer.message.contains("trash"),
        editor.writer.message)
    precondition(!visible().contains("Заметка.md") && !editor.session.files.contains { $0.name == "Заметка.md" })
    editor.navigator.go(.trash)
    rest(editor)
    precondition(editor.session.trash?.count == 1 && editor.session.place == Place(route: .trash))
    editor.navigator.go(.trash, .card(editor.session.trash![0].version.noteId))
    rest(editor)
    precondition(editor.deletable == nil && editor.writer.doc == nil && editor.projects.task == nil)
    editor.trash.send(TrashIntentRestore(item: editor.session.trash![0]))
    rest(editor)
    precondition(editor.session.trash?.isEmpty == true && editor.session.place == Place(route: .trash), editor.writer.message)
    precondition(try! String(contentsOf: bed.appendingPathComponent("Заметка.md"), encoding: .utf8) == "нужный текст")

    // A task leaves its neighbour selected.
    editor.navigator.go(.project(Exact("Сад")))
    rest(editor)
    let pair = editor.session.board!.openTasks.map(\.change.expected.noteId)
    precondition(pair.count == 2)
    editor.navigator.go(.project(Exact("Сад")), .card(pair[0]))
    rest(editor)
    editor.trash.ask(editor.deletable)
    rest(editor)
    precondition(editor.trash.state.removing != nil && editor.trash.state.removing?.impact == nil)
    editor.trash.send(TrashIntentDelete.shared)
    rest(editor)
    precondition(editor.session.place?.pick == .card(pair[1]) && editor.session.board!.openTasks.count == 1)

    // A stale question changes nothing.
    let outdated = editor.deletable!
    editor.projects.toggle(editor.projects.task!)
    rest(editor)
    editor.trash.ask(outdated)
    rest(editor)
    precondition(editor.trash.state.removing == nil && !editor.writer.message.isEmpty)
    editor.projects.toggle(editor.projects.task!)
    rest(editor)

    // The project takes no cards along. They stay, or move first.
    let standing = visible()
    editor.trash.ask(editor.projects.description(Exact("Сад")))
    rest(editor)
    precondition(
        editor.trash.state.removing?.impact?.tasks == 1 && editor.trash.state.removing?.impact?.targets.compactMap(\.project) == ["Дом"])
    editor.trash.send(TrashIntentDelete.shared)
    rest(editor)
    precondition(visible() == standing.subtracting(["Сад.md"]) && editor.session.place?.route == .project(Exact("Сад")))
    precondition(editor.projects.description(Exact("Сад")) == nil && editor.session.board!.openTasks.count == 1)
    editor.navigator.go(.trash)
    rest(editor)
    let described = editor.session.trash!.first { $0.project == "Сад" }!
    editor.trash.send(TrashIntentRestore(item: described))
    rest(editor)
    precondition(visible() == standing)
    editor.navigator.go(.project(Exact("Сад")))
    rest(editor)
    editor.trash.ask(editor.projects.description(Exact("Сад")))
    rest(editor)
    editor.trash.send(TrashIntentAim(target: editor.trash.state.removing!.impact!.targets[0].version))
    editor.trash.send(TrashIntentDelete.shared)
    rest(editor)
    precondition(
        editor.session.place?.route == .project(Exact("Дом")) && editor.session.board!.projects == ["Дом"]
            && editor.session.board!.openTasks.count == 1, editor.writer.message)

    // Purging takes one entry and leaves the rest.
    editor.navigator.go(.trash)
    rest(editor)
    precondition(editor.session.trash?.count == 2)
    editor.trash.send(TrashIntentPurge.shared)
    rest(editor)
    precondition(editor.session.trash?.count == 2)  // nobody was asked
    editor.trash.send(TrashIntentAskPurge(item: editor.session.trash![0]))
    rest(editor)
    editor.trash.send(TrashIntentPurge.shared)
    rest(editor)
    precondition(editor.session.trash?.count == 1 && visible().count == 3)

    // A vault in a folder is only disconnected. Its draft waits on this Mac.
    editor.navigator.go(folder(""), note("Заметка.md"))
    rest(editor)
    type("нужный текст и черновик", editor)
    let all = try disk.subpathsOfDirectory(atPath: bed.path).sorted()
    let others = editor.vaults.ids.filter { $0 != bedID }
    precondition(!others.isEmpty)
    editor.vaults.askRemoval(bedID)
    rest(editor)
    let question = editor.vaults.loss!
    precondition(question.link != nil && question.open && question.drafts == 1 && question.contents == nil)
    editor.vaults.remove(question)
    rest(editor)
    precondition(editor.session.store == nil && editor.session.vault == nil && editor.vaults.ids == others && editor.writer.succeeded)
    precondition(try! disk.subpathsOfDirectory(atPath: bed.path).sorted() == all)
    editor = start()
    precondition(editor.session.store == nil && editor.vaults.ids == others)
    editor.vaults.select(.open(bed))
    rest(editor)
    editor.navigator.go(folder(""), note("Заметка.md"))
    rest(editor)
    precondition(editor.session.vault == bedID && editor.writer.draft == "нужный текст и черновик")

    // A private vault is erased, although another one is open. The rest is untouched.
    let victim = others.first { editor.vaults.links[$0] == nil }!
    let place2 = app.appendingPathComponent("Working/" + victim)
    precondition(disk.fileExists(atPath: place2.path))
    editor.vaults.askRemoval(victim)
    rest(editor)
    precondition(editor.vaults.loss?.link == nil && editor.vaults.loss?.open == false && (editor.vaults.loss?.contents?.notes ?? 0) > 0)
    editor.vaults.remove(editor.vaults.loss!)
    rest(editor)
    precondition(!disk.fileExists(atPath: place2.path) && !editor.vaults.ids.contains(victim) && editor.session.vault == bedID)
    precondition(editor.writer.draft == "нужный текст и черновик" && (try! disk.subpathsOfDirectory(atPath: bed.path).sorted()) == all)
    precondition(
        files.keys.allSatisfy { disk.fileExists(atPath: source.appendingPathComponent($0).path) }, "The imported folder is not ours")
    precondition(editor.vaults.ids == editor.vaults.ids.filter { $0 != victim } && editor.writer.message == "Vault deleted")

    // The same for the open one. A thought that was not sent takes the user's word.
    editor.vaults.select(.sample)
    rest(editor)
    let last = editor.session.vault!
    editor.inbox.thought = "не отправлено"
    editor.vaults.askRemoval(last)
    rest(editor)
    editor.inbox.discards = { false }
    editor.vaults.remove(editor.vaults.loss!)
    rest(editor)
    precondition(editor.session.vault == last && editor.inbox.thought == "не отправлено")
    editor.inbox.discards = { true }
    editor.vaults.askRemoval(last)
    rest(editor)
    editor.vaults.remove(editor.vaults.loss!)
    rest(editor)
    precondition(editor.session.vault == nil && editor.inbox.thought.isEmpty && !editor.vaults.ids.contains(last))
    precondition(!disk.fileExists(atPath: app.appendingPathComponent("Working/" + last).path))
}
