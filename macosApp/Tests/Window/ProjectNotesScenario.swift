import SwiftUI
import VaultCore

/// Notes of a project, tags and files of other programs.
@MainActor func projectNotesScenario() throws {
    // Projects hold notes next to tasks. The folder is in sight, so every write can be compared.
    let shelf = home.appendingPathComponent("Полка")
    editor.vaults.select(.create(shelf, copy: false))
    rest(editor)
    func lines(_ path: String) -> String {
        undated(try! String(contentsOf: shelf.appendingPathComponent(path), encoding: .utf8))
    }
    @MainActor func key(_ path: String) -> String {
        let board = editor.session.board!
        let notes = board.loose + board.filed(tag: nil)
        return notes.first { $0.path == path }!.version.noteId
    }
    let lake = Exact("Озеро")
    let river = Exact("Река")
    for name in [lake, river] { fill(.project) { $0.title = name.text } }
    precondition(!editor.session.browsing && editor.session.place?.route == .project(river))

    // A note written in a project opens for writing and stays out of its tasks and of the other project.
    fill(.note) {
        precondition($0.project == river)
        $0.title = "Мост"
    }
    precondition(editor.session.place == Place(route: .notes(river), pick: .card(key("Мост.md")), source: true))
    precondition(editor.writer.draft == "# Мост\n" && editor.session.wanted == .detail && !editor.navigator.flips)
    type("# Мост\nдеревянный\n", editor)
    editor.notes.save()
    rest(editor)
    precondition(lines("Мост.md").hasSuffix("status: filed\n---\n# Мост\nдеревянный\n") && editor.session.board!.openTasks.isEmpty)
    let bridge = key("Мост.md")
    editor.navigator.go(.project(lake))
    rest(editor)
    precondition(
        editor.session.board!.filedCount == 0 && editor.session.home(river) == .notes(river) && editor.session.home(lake) == .project(lake))

    // A plain note has no project until the user gives it one. Its header has only the dates of the vault so far.
    var imported = (editor.session.store as! WorkingBrowser).vault
    _ = try imported.create(path: "Тропа.md", text: "Тропа вдоль берега\n").checked()
    _ = try imported.create(path: "Хлеб.md", text: "Мука и вода\n").checked()
    editor.navigator.go(.loose)
    rest(editor)
    precondition(editor.session.board!.loose.count == 2)
    let trail = key("Тропа.md")
    let bread = key("Хлеб.md")
    editor.navigator.go(.loose, .card(trail))
    rest(editor)
    precondition(editor.writer.draft == "Тропа вдоль берега\n" && editor.projects.assignable(trail)?.bare == false)
    type("Тропа вдоль леса\n", editor)
    precondition(!editor.session.settledNote && editor.projects.locks(editor.projects.assignable(trail)!))
    editor.projects.assign(trail, to: river)
    rest(editor)
    precondition(words(shelf.appendingPathComponent("Тропа.md")) == "Тропа вдоль берега\n" && editor.writer.draft == "Тропа вдоль леса\n")
    editor.notes.save()
    rest(editor)
    editor.projects.assign(trail, to: river)
    rest(editor)
    precondition(lines("Тропа.md") == "---\nproject: 'Река'\n---\nТропа вдоль леса\n")
    precondition(editor.session.moved?.id == trail && editor.session.moved?.task == false && editor.session.place?.pick == .card(bread))

    // The last loose note takes the window along to its new project, which is made on the way.
    editor.forms.propose(.project, assign: bread)
    rest(editor)
    editor.forms.form!.title = "Личное"
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    let personal = Exact("Личное")
    precondition(editor.forms.form == nil && lines("Хлеб.md") == "---\nproject: 'Личное'\n---\nМука и вода\n")
    precondition(
        editor.session.place == Place(route: .notes(personal), pick: .card(bread), source: true) && editor.session.board!.loose.isEmpty)

    // Between projects: the neighbour is selected, the file stays in its place.
    editor.navigator.go(.notes(river), .card(bridge))
    rest(editor)
    precondition(editor.session.board!.filedCount == 2)
    editor.projects.assign(bridge, to: lake)
    rest(editor)
    precondition(
        editor.session.place?.route == .notes(river) && editor.session.place?.pick == .card(trail) && editor.session.moved?.project == lake)
    precondition(lines("Мост.md").contains("project: 'Озеро'"))

    // Files: from any row to its file and back. The project of a file changes without leaving the folder.
    editor.navigator.reveal(trail)
    rest(editor)
    precondition(editor.session.place == Place(route: folder(""), pick: note("Тропа.md")) && editor.session.browsing)
    editor.projects.assign(trail, to: lake)
    rest(editor)
    precondition(
        editor.session.place == Place(route: folder(""), pick: note("Тропа.md")) && editor.writer.message == "Moved to project \"Озеро\"")
    precondition(editor.writer.draft == "Тропа вдоль леса\n" && editor.session.settledNote)
    editor.navigator.closeFiles()
    rest(editor)
    precondition(!editor.session.browsing && editor.session.place?.project == "Река")

    // Tags narrow the list and nothing else.
    _ = try imported.create(path: "Ягоды.md", text: "---\nproject: Озеро\ntags: [лес]\n---\nбрусника\n").checked()
    editor.navigator.go(.notes(lake), .card(bridge))
    rest(editor)
    precondition(editor.session.board!.tags == ["лес"] && editor.session.board!.filed(tag: "лес").count == 1)
    editor.navigator.filter("лес")
    editor.navigator.go(.notes(lake), .card(key("Ягоды.md")))
    rest(editor)
    precondition(editor.session.tag == "лес" && editor.writer.draft == "брусника\n")
    // The next row comes from those in sight, and the filter hides all the others.
    editor.projects.assign(key("Ягоды.md"), to: river)
    rest(editor)
    precondition(editor.session.place == Place(route: .notes(lake)) && editor.session.moved?.project == river)
    editor.navigator.go(.project(lake))
    rest(editor)
    precondition(editor.session.tag == nil && editor.session.home(lake) == .project(lake))

    // A new note is in sight even when the filter would hide it.
    _ = try imported.create(path: "Мох.md", text: "---\nproject: Озеро\ntags: [лес]\n---\nмох\n").checked()
    editor.navigator.go(.notes(lake))
    rest(editor)
    editor.navigator.filter("лес")
    fill(.note) { $0.title = "Щука" }
    precondition(editor.session.tag == nil && editor.session.place?.pick == .card(key("Щука.md")))

    // Folders are made from the notes of the project. The form tells what comes with the first one.
    let shelfRoute = Route.shelf(lake, folder: Exact("Озеро/Дизайн"), top: Exact("Озеро/Дизайн"))
    editor.forms.propose(.folder)
    rest(editor)
    precondition(editor.forms.form!.folder == lake && !editor.forms.ready(editor.forms.form!))
    editor.forms.form!.title = "Дизайн"
    precondition(editor.forms.form!.path == "Озеро/Дизайн" && editor.forms.hints(editor.forms.form!).count == 1)
    let before = editor.session.place
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    precondition(editor.forms.form == nil && editor.session.place == before && editor.writer.succeeded)
    fill(.folder) { $0.title = "Архитектура" }
    var inside: ObjCBool = false
    precondition(
        FileManager.default.fileExists(atPath: shelf.appendingPathComponent("Озеро/Дизайн").path, isDirectory: &inside) && inside.boolValue)
    precondition(editor.session.lists.shelf(nil).folders.map(\.title) == ["Архитектура", "Дизайн"])
    precondition(editor.session.lists.shelf(nil).folders.allSatisfy { $0.notes == 0 })
    // A row is only chosen at first. Then the folder opens, and a new note lands in it.
    editor.navigator.go(.notes(lake), .folder(Exact("Озеро/Дизайн")))
    rest(editor)
    precondition(editor.session.place == Place(route: .notes(lake), pick: .folder(Exact("Озеро/Дизайн"))) && editor.writer.doc == nil)
    editor.navigator.open(folder: Exact("Озеро/Дизайн"))
    rest(editor)
    precondition(editor.session.place == Place(route: shelfRoute))
    fill(.note) { $0.title = "Цвета" }
    precondition(editor.session.place?.route == shelfRoute && editor.writer.doc?.id.path == "Озеро/Дизайн/Цвета.md")
    precondition(lines("Озеро/Дизайн/Цвета.md").contains("project: 'Озеро'"))
    editor = start()
    imported = (editor.session.store as! WorkingBrowser).vault
    precondition(editor.session.place?.route == shelfRoute && editor.writer.doc?.id.path == "Озеро/Дизайн/Цвета.md")
    precondition(editor.session.lists.shelf(Exact("Озеро/Дизайн")).notes.map(\.title) == ["Цвета"])
    editor.navigator.leaveFolder()
    rest(editor)
    precondition(editor.session.place == Place(route: .notes(lake), pick: .folder(Exact("Озеро/Дизайн"))))
    precondition(editor.session.lists.notes(nil).contains { $0.title == "Цвета" && $0.detail == "Дизайн" })
    // The other project knows nothing of them.
    editor.navigator.go(.notes(river))
    rest(editor)
    precondition(editor.session.lists.shelf(nil).folders.isEmpty)
    editor.navigator.go(.notes(lake))
    rest(editor)

    // Only a note or a task goes to another project by a drop. Nothing is blamed for the rest.
    let about = editor.projects.description(lake)!.noteId
    precondition(!editor.projects.assign(about, to: river) && !editor.busy && editor.writer.message.isEmpty)

    // The last note of a project without a description takes the window along when its text names another one.
    _ = try imported.create(path: "Гвозди.md", text: "---\nproject: Ящик\n---\nгвозди\n").checked()
    editor.navigator.reload()
    rest(editor)
    editor.navigator.go(.notes(Exact("Ящик")))
    rest(editor)
    let nails = key("Гвозди.md")
    editor.navigator.go(.notes(Exact("Ящик")), .card(nails))
    rest(editor)
    editor.notes.toggleSource()
    rest(editor)
    type("---\nproject: Река\n---\nгвозди\n", editor)
    editor.notes.save()
    rest(editor)
    precondition(editor.session.place == Place(route: .notes(river), pick: .card(nails), source: true))
    precondition(editor.session.listed?.project == "Река" && editor.writer.doc?.id.path == "Гвозди.md" && editor.writer.clean)
    // Without a name it waits among the notes without a project.
    type("---\ntags: [склад]\n---\nгвозди\n", editor)
    editor.notes.save()
    rest(editor)
    precondition(editor.session.place?.route == .notes(river) && editor.session.listed != nil)

    // A project that was made after all still takes the note that asked for it.
    editor.navigator.reload()
    rest(editor)
    editor.navigator.go(.loose, .card(nails))
    rest(editor)
    editor.forms.propose(.project, assign: nails)
    rest(editor)
    editor.forms.open(editor.session.board!.destinations.first { $0.project == "Озеро" }!)
    rest(editor)
    precondition(editor.forms.form == nil && lines("Гвозди.md").contains("project: 'Озеро'"))

    // Deletion keeps the list, and the place in it survives a restart.
    editor.navigator.go(.notes(lake), .card(bridge))
    rest(editor)
    editor.trash.ask(editor.deletable)
    rest(editor)
    editor.trash.send(TrashIntentDelete.shared)
    rest(editor)
    precondition(editor.session.place?.route == .notes(lake) && editor.session.place?.pick != nil && editor.writer.doc != nil)
    type("недописанное", editor)
    let resting = editor.session.place
    editor = start()
    precondition(editor.session.place == resting && editor.writer.draft == "недописанное" && editor.session.home(lake) == .notes(lake))
}
