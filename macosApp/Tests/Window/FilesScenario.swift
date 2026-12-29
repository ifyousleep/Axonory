import SwiftUI
import VaultCore

/// A card and its file are two views of one row, also in a conflict.
@MainActor func filesScenario() throws {
    // Properties of the open file are read by the core. The whole file keeps them as text.
    editor.navigator.go(folder("Дом"), note("Дом/Полить.md"))
    rest(editor)
    precondition(
        editor.writer.header?.properties.count == 6 && editor.writer.header?.priority == .low && editor.writer.doc?.source == false)
    editor.notes.toggleSource()
    rest(editor)
    precondition(
        editor.writer.doc?.source == true && editor.writer.draft.hasPrefix("---\n# комментарий") && editor.session.wanted == .detail)
    editor.notes.toggleSource()
    rest(editor)
    precondition(editor.writer.doc?.source == false)

    // A card and its file are two views of one row. The place survives a restart.
    _ = try core.create(path: "Дом/Вид.md", text: "---\ntype: task\nproject: Двор\nstatus: open\n---\nтекст задачи").checked()
    editor.navigator.reload()
    rest(editor)
    editor.navigator.go(.project(yard))
    rest(editor)
    let viewed = find("Дом/Вид.md").version.noteId
    precondition(!editor.navigator.flips)
    editor.navigator.go(.project(yard), .card(viewed))
    rest(editor)
    editor.navigator.flip()
    rest(editor)
    precondition(
        editor.session.place == Place(route: .project(yard), pick: .card(viewed), source: true) && editor.writer.draft == "текст задачи")
    editor.navigator.go(.project(yard), .card(viewed))
    rest(editor)
    precondition(editor.session.place?.source == true)  // the same row again changes nothing
    type("текст задачи и правка", editor)
    // The text is saved before a property changes, so it locks nothing.
    precondition(!editor.projects.locks(editor.projects.task!) && !editor.session.settledNote)
    editor = start()
    precondition(
        editor.session.place == Place(route: .project(yard), pick: .card(viewed), source: true) && editor.writer.keeping == .restored)
    precondition(editor.writer.draft == "текст задачи и правка" && editor.writer.message.isEmpty)
    editor.navigator.flip()
    rest(editor)
    // A restored text is saved on the way to the card, too, and its properties are free.
    precondition(editor.writer.doc == nil && editor.session.details?.obstacle == nil && !editor.projects.locks(editor.projects.task!))
    editor.navigator.flip()
    rest(editor)
    precondition(editor.session.place?.source == true && editor.session.place?.pick == .card(viewed) && editor.writer.clean)
    precondition(try! text("Дом/Вид.md") == "---\ntype: task\nproject: Двор\nstatus: open\n---\nтекст задачи и правка")
    editor.notes.toggleSource()
    rest(editor)
    editor.projects.set(editor.projects.task!, status: .active)
    rest(editor)
    precondition(editor.writer.doc?.source == true && editor.writer.draft.contains("status: in-progress"))
    editor.notes.toggleSource()
    rest(editor)
    precondition(
        editor.session.place?.source == true && editor.projects.task?.status == .active && editor.writer.draft == "текст задачи и правка")
    editor.navigator.flip()
    rest(editor)
    precondition(editor.session.details?.text == "текст задачи и правка" && !editor.projects.locks(editor.projects.task!))
    editor.navigator.flip()
    rest(editor)

    // Another project in the text takes the task away from the list, not from the editor.
    editor.notes.toggleSource()
    rest(editor)
    type(editor.writer.draft.replacingOccurrences(of: "project: Двор", with: "project: Огород"), editor)
    editor.notes.save()
    rest(editor)
    precondition(editor.writer.doc?.id.path == "Дом/Вид.md" && editor.session.moved?.project == garden && !editor.navigator.flips)
    let gone = editor.writer.draft
    type(gone + "\nещё строка", editor)
    editor.inbox.thought = "мысль поверх исходника"
    editor.inbox.capture()
    rest(editor)
    precondition(editor.session.place == Place(route: .project(yard), pick: .card(viewed), source: true))  // the open text keeps its row
    editor = start()
    precondition(editor.writer.draft.hasSuffix("ещё строка") && editor.writer.keeping == .restored)
    type(gone, editor)
    editor.navigator.reload()
    rest(editor)
    precondition(editor.writer.doc == nil && editor.session.place == Place(route: .project(yard)))
    editor.navigator.go(.project(garden), .card(viewed))
    rest(editor)
    editor.navigator.flip()
    rest(editor)

    // The file was changed outside: the user's text becomes a note of its own, the disk version stays.
    type("мой текст", editor)
    try Data("---\ntype: task\nproject: Огород\nstatus: open\n---\nчужой текст".utf8).write(
        to: index.appendingPathComponent(viewed + ".md"))
    editor.notes.save()
    rest(editor)
    precondition(
        editor.writer.doc?.conflict == true && editor.writer.unsaved == nil && editor.writer.draft == "мой текст" && editor.writer.stored
            && !editor.writer.canSave)
    editor.notes.settle(keepMine: true, session: editor.notes.opened)
    rest(editor)
    precondition(
        editor.writer.doc?.conflict == false && editor.writer.draft == "мой текст" && editor.session.failure == nil
            && editor.session.place?.source == true)
    let copied = editor.writer.doc!.version!.noteId
    precondition(copied != viewed && editor.session.place?.pick == .card(copied) && editor.projects.task?.version.noteId == copied)
    precondition(
        try! text("Дом/Вид.md").hasSuffix("чужой текст")
            && (try! text(editor.writer.doc!.id.path)).hasSuffix("status: in-progress\n---\nмой текст"))

    // The other answer drops the draft and takes the version from the disk.
    editor.navigator.go(folder("Дом"), note("Дом/Вид.md"))
    rest(editor)
    type("лишний текст", editor)
    try Data("---\ntype: task\nproject: Огород\nstatus: open\n---\nс диска".utf8).write(to: index.appendingPathComponent(viewed + ".md"))
    let kept2 = editor.notes.opened
    editor.navigator.reload()
    rest(editor)
    precondition(
        editor.writer.draft == "лишний текст" && editor.writer.doc?.conflict == true && editor.notes.opened == kept2 && editor.writer.stored
    )
    editor.notes.settle(keepMine: false, session: editor.notes.opened)
    rest(editor)
    precondition(editor.writer.draft == "с диска" && editor.writer.clean && !editor.writer.stored && editor.session.failure == nil)
    precondition(!disk.fileExists(atPath: index.appendingPathComponent(viewed + ".draft").path))

    // A deleted file without edits: the separate copy still has every byte, the header included.
    for (name, whole) in [
        ("Цел.md", "---\ntype: task\nproject: Двор\nstatus: open # пока\n---\nтекст"), ("Пуст.md", "---\ntype: note\ntag: x\n---\n"),
    ] {
        _ = try core.create(path: "Дом/" + name, text: whole).checked()
        editor.navigator.reload()
        rest(editor)
        editor.navigator.go(folder("Дом"), note("Дом/" + name))
        rest(editor)
        let shown = editor.writer.draft
        try disk.removeItem(at: index.appendingPathComponent(editor.writer.doc!.version!.noteId + ".md"))
        editor.navigator.reload()
        rest(editor)
        precondition(editor.writer.doc?.missing == true && editor.writer.stored && editor.writer.draft == shown)
        editor.notes.settle(keepMine: true, session: editor.notes.opened)
        rest(editor)
        precondition(
            try! text(editor.writer.doc!.id.path) == whole && editor.session.failure == nil
                && !editor.session.files.contains { $0.name == name })
    }

    // A deleted file without a draft leaves nothing behind.
    editor.navigator.go(folder("Дом"), note("Дом/Вид.md"))
    rest(editor)
    try disk.removeItem(at: index.appendingPathComponent(viewed + ".md"))
    editor.navigator.reload()
    rest(editor)
    type("последний текст", editor)
    precondition(editor.writer.doc?.missing == true)
    editor.notes.settle(keepMine: false, session: editor.notes.opened)
    rest(editor)
    precondition(editor.writer.doc == nil && editor.session.failure == nil && !editor.session.files.contains { $0.name == "Вид.md" })

    // The file refuses to be replaced: the draft is safe, the reason stays until a save succeeds.
    editor.navigator.go(folder(""), note("b.md"))
    rest(editor)
    let beta2 = index.appendingPathComponent(editor.writer.doc!.version!.noteId + ".md")
    let was = editor.writer.draft
    type(was + " и ещё", editor)
    try disk.setAttributes([.immutable: true], ofItemAtPath: beta2.path)
    editor.notes.save()
    rest(editor)
    precondition(
        editor.writer.unsaved != nil && editor.writer.keeping == .written && editor.writer.stored && editor.writer.doc?.conflict == false,
        "\(editor.writer.unsaved ?? "-") \(editor.writer.keeping)")
    type(was + " и ещё раз", editor)
    precondition(editor.writer.unsaved != nil)
    try disk.setAttributes([.immutable: false], ofItemAtPath: beta2.path)
    editor.notes.save()
    rest(editor)
    precondition(editor.writer.unsaved == nil && editor.writer.clean, "\(editor.writer.unsaved ?? "-")")
    precondition(String(decoding: try! Data(contentsOf: beta2), as: UTF8.self) == was + " и ещё раз")
    type(was, editor)
    try disk.setAttributes([.immutable: true], ofItemAtPath: beta2.path)
    editor.notes.save()
    rest(editor)
    precondition(editor.writer.unsaved != nil)
    type(was + " и ещё раз", editor)  // the text of the file again, so nothing is left to save
    precondition(editor.writer.clean && editor.writer.unsaved == nil && editor.writer.keeping == .settled)
    try disk.setAttributes([.immutable: false], ofItemAtPath: beta2.path)
}
