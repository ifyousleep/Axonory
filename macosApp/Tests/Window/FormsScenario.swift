import SwiftUI
import VaultCore

/// A refused form keeps its input, and a retry never makes a second file.
@MainActor func formsScenario() throws {
    // Forms: a suggested name, a refused write that keeps the input, and one file after the retry.
    editor.forms.propose(.task)
    rest(editor)
    precondition(editor.forms.form?.project == yard && !editor.forms.ready(editor.forms.form!))
    editor.forms.form!.title = "  Проверить / фонарь "
    precondition(editor.forms.form!.path == "Двор — Проверить - фонарь.md" && !editor.forms.ready(editor.forms.form!))
    editor.forms.form!.priority = .medium
    editor.forms.form!.folder = Exact("Дом/Глубже")
    precondition(editor.forms.ready(editor.forms.form!))
    let key = editor.forms.form!.id
    try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
    precondition(editor.forms.form?.title == "  Проверить / фонарь " && editor.forms.form?.id == key && editor.forms.refused != nil)
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    precondition(editor.forms.form == nil && editor.session.place == Place(route: .project(yard), pick: .card(key)))
    precondition(
        editor.projects.task?.path == "Дом/Глубже/Двор — Проверить - фонарь.md" && editor.projects.task?.title == "Проверить / фонарь")
    precondition(editor.projects.task?.priority == .medium && editor.projects.task?.status == .open)
    editor.forms.propose(.task, title: "Проверить / фонарь")
    rest(editor)
    editor.forms.form!.priority = .low
    editor.forms.form!.folder = Exact("Дом/Глубже")
    precondition(editor.forms.problems(in: editor.forms.form!).file == "This path is already taken. Change the filename.")
    editor.forms.form!.title = String(repeating: "длинное ", count: 40)
    precondition(editor.forms.form!.path.components(separatedBy: "/").last!.utf8.count <= 120 && editor.forms.ready(editor.forms.form!))
    editor.forms.form!.title = "две\u{2028}строки"
    precondition(editor.forms.problems(in: editor.forms.form!).title == "Use a single line" && !editor.forms.ready(editor.forms.form!))
    editor.forms.form!.custom = String(repeating: "д", count: 60)
    precondition(editor.forms.problems(in: editor.forms.form!).file == "Filename is too long")

    editor.forms.form!.custom = "а/б"
    precondition(editor.forms.problems(in: editor.forms.form!).file == "Filename cannot contain / or \\")
    editor.forms.form!.custom = ".md"
    precondition(editor.forms.problems(in: editor.forms.form!).file == "Enter a filename")
    editor.forms.form!.custom = "имя .md"
    precondition(editor.forms.problems(in: editor.forms.form!).file == "Remove space before .md")

    // The file was made although the window never heard of it: no second one, only a way to open it.
    editor.forms.form!.custom = nil
    editor.forms.form!.title = "Потерянная"
    let lost = editor.forms.form!
    let other2 = Stranger(store: core.store)
    precondition(
        other2.run(
            command: CreateTask(
                destination: Paths.shared.document(vault: first, path: lost.path)!,
                project: editor.session.board!.destinations.first { $0.project == "Двор" }!.version, title: "Потерянная", priority: .low,
                noteId: lost.id)
        ).board != nil)
    editor.forms.submit(lost)
    rest(editor)
    precondition(
        editor.forms.made(lost)?.path == lost.path && editor.forms.refused!.hasPrefix("File already created") && !editor.forms.ready(lost))
    precondition(editor.forms.problems(in: lost).file == nil)
    editor.forms.open(editor.forms.made(lost)!)
    rest(editor)
    precondition(editor.forms.form == nil && editor.session.place == Place(route: .project(yard), pick: .card(lost.id)))

    // Two descriptions: the chosen project stays in the form and the reason stands next to it.
    editor.forms.propose(.task, title: "Спор")
    rest(editor)
    editor.forms.form!.priority = .low
    _ = try core.create(path: "Двор второй.md", text: "---\ntype: project\nproject: Двор\n---\n").checked()
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    precondition(editor.forms.form?.title == "Спор" && editor.forms.form?.project == yard && editor.forms.refused != nil)
    precondition(
        editor.forms.problems(in: editor.forms.form!).project != nil && !editor.forms.ready(editor.forms.form!)
            && !editor.projects.assign(alone, to: yard))
    editor.forms.form = nil
    editor.navigator.go(.folder(Exact("")), .note(Exact("Двор второй.md")))
    rest(editor)

    // A form over a changed note: a refusal keeps the editor as it is, a new note takes its place and leaves it saved.
    type("правка под листом", editor)
    let under = editor.notes.opened
    editor.forms.propose(.note)
    rest(editor)
    editor.forms.form!.custom = "под листом"
    try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
    precondition(
        editor.forms.form != nil && editor.forms.refused != nil && editor.notes.opened == under
            && editor.writer.draft == "правка под листом")
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    precondition(editor.forms.form == nil && editor.writer.doc?.id.path == "под листом.md")
    editor.forms.move()
    rest(editor)
    editor.forms.form!.custom = "Под листом.md"
    precondition(editor.forms.ready(editor.forms.form!))  // only the case changes
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    precondition(editor.forms.form == nil && editor.writer.doc?.id.path == "Под листом.md")
    editor.navigator.go(.folder(Exact("")), .note(Exact("Двор второй.md")))
    rest(editor)
    precondition(editor.writer.draft == "правка под листом" && editor.writer.clean && !editor.writer.stored)
    editor.notes.toggleSource()
    rest(editor)
    type(editor.writer.draft.replacingOccurrences(of: "type: project", with: "type: note"), editor)
    editor.notes.save()
    rest(editor)
    editor.navigator.go(.project(yard), .card(water))
    rest(editor)
    precondition(editor.projects.receivers.contains(yard))
    editor.forms.propose(.task)
    rest(editor)

    // The project of an open form lost its description: the core refuses, the input stays.
    editor.forms.form!.priority = .low
    editor.forms.form!.title = "Опоздавшая"
    let late = editor.forms.form!
    let yardNote = editor.session.board!.destinations.first { $0.project == "Двор" }!
    _ = try core.rename(version: yardNote.version, path: "Двор 2.md").checked()
    editor.forms.submit(late)
    rest(editor)
    precondition(editor.forms.form?.title == "Опоздавшая" && editor.forms.refused != nil && editor.forms.ready(editor.forms.form!))
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    precondition(editor.forms.form == nil && editor.projects.task?.title == "Опоздавшая")

    // A new project opens empty. The same name again is refused, whatever its case.
    editor.forms.propose(.project, title: "Берег: новый")
    rest(editor)
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    precondition(editor.session.place == Place(route: .project(Exact("Берег: новый"))) && editor.session.board?.destination != nil)
    editor.forms.propose(.project, title: "берег: НОВЫЙ")
    precondition(editor.forms.problems(in: editor.forms.form!).title == "A project with this name already exists")
    editor.forms.form = nil
}
