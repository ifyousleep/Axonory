import SwiftUI
import VaultCore

/// Commands of a task change one property and leave the rest of the file alone.
@MainActor func cardsScenario() throws {
    // Every property command changes its own value and not one byte more.
    let plain =
        "---\r\n# комментарий\r\ntype: task\r\ntitle: \"Полить\"\r\nproject: Огород   # куда\r\nstatus: open\r\npriority: P3\r\ntags: [а, б]\r\n---\r\n# Полить\r\n\r\n  Текст 🌱  \r\n"
    _ = try core.create(path: "Дом/Полить.md", text: plain).checked()
    _ = try core.create(path: "Дом/Вторая.md", text: "---\ntype: task\nproject: Огород\nstatus: open\n---\nвторая\n").checked()
    editor.navigator.reload()
    rest(editor)
    editor.navigator.go(.project(garden))
    rest(editor)
    water = find("Дом/Полить.md").version.noteId
    func bytes() throws -> String {
        undated(String(decoding: try Data(contentsOf: index.appendingPathComponent(water + ".md")), as: UTF8.self))
    }
    editor.navigator.go(.project(garden), .card(water))
    rest(editor)
    // The title stands above the text. The indent of the first line stays, it may be the depth of a list.
    // The window has its own line ends, and the file keeps those that it had.
    precondition(editor.session.details?.text == "  Текст 🌱  \n" && editor.session.details?.obstacle == nil)
    var expected = plain
    @MainActor func step(_ from: String, _ to: String, _ act: (KnowledgeNote) -> Void) throws {
        act(editor.session.board!.note(id: water)!)
        rest(editor)
        expected = expected.replacingOccurrences(of: from, with: to)
        precondition(try! bytes().utf8.elementsEqual(expected.utf8), "\(try! bytes().debugDescription)")
    }
    try step("status: open", "status: in-progress") { editor.projects.set($0, status: .active) }
    try step("priority: P3", "priority: P1") { editor.projects.set($0, priority: .high) }
    try step("status: in-progress", "status: done") { editor.projects.toggle($0) }
    precondition(editor.session.place?.pick == .card(water) && editor.projects.task?.status == .done && editor.session.trouble == nil)
    try step("status: done", "status: open") { editor.projects.toggle($0) }
    try step("status: open", "status: open") { editor.projects.set($0, status: .open) }  // nothing to change, nothing is written

    // A moved task leaves its neighbour selected and tells where it went.
    let queueOf = (editor.session.board!.openTasks + editor.session.board!.doneTasks).map(\.change.expected.noteId)
    try step("project: Огород", "project: 'Двор'") { editor.projects.assign($0.version.noteId, to: yard) }
    precondition(
        editor.session.place?.route == .project(garden) && editor.session.moved?.id == water && editor.session.moved?.project == yard)
    let place = queueOf.firstIndex(of: water)!
    precondition(
        editor.session.place?.pick == .card(queueOf[place + 1 < queueOf.count ? place + 1 : place - 1]) && editor.session.wanted == .list)
    editor.navigator.go(.project(yard), .card(water))
    rest(editor)
    precondition(editor.session.moved == nil && editor.projects.task?.version.noteId == water)
    editor.projects.assign(water, to: Exact("Сад"))
    rest(editor)  // no description, so nothing happens
    precondition(editor.projects.task?.project == "Двор" && (try! bytes()) == expected)

    // The last task of a project without a description takes the window along.
    _ = try core.create(path: "Дом/Последняя.md", text: "---\ntype: task\nproject: Чердак\nstatus: open\n---\nодна\n").checked()
    editor.navigator.reload()
    rest(editor)
    let attic = Exact("Чердак")
    editor.navigator.go(.project(attic))
    rest(editor)
    alone = find("Дом/Последняя.md").version.noteId
    precondition(editor.session.board?.destination == nil && editor.projects.assign(alone, to: yard))
    precondition(!editor.projects.assign(alone, to: garden))  // one command at a time
    rest(editor)
    precondition(editor.session.place == Place(route: .project(yard), pick: .card(alone)) && editor.session.moved == nil)
    precondition(editor.session.board?.projects.contains("Чердак") == false)

    // A task that is not selected leaves the selection alone.
    editor.navigator.go(.project(yard), .card(water))
    rest(editor)
    editor.projects.assign(alone, to: garden)
    rest(editor)
    precondition(editor.session.place?.pick == .card(water) && editor.session.moved?.id == alone)

    @MainActor func draft(_ addition: String) throws {
        try leaveDraft("Дом/Полить.md") { $0 + addition }
        editor.navigator.reload()
        rest(editor)
    }

    // A draft holds the properties of its task and nothing else.
    try draft("черновик")
    precondition(editor.session.details?.obstacle == .draft)
    editor.projects.toggle(editor.projects.task!)
    rest(editor)
    precondition(editor.session.trouble?.id == water && editor.projects.task?.status == .open && (try! bytes()) == expected)

    // The next start knows about it without opening anything, and the way to the text is short.
    editor = start()
    precondition(editor.writer.doc == nil && editor.session.unsaved.map(\.path).contains("Дом/Полить.md") && editor.drafted.contains(water))

    // The card gives the text up only after a question, and then its properties are free again.
    editor.drafts.ask(editor.projects.task!)
    precondition(editor.discarding == "Полить" && editor.asking)
    editor.keepDraft()
    precondition(editor.discarding == nil && editor.session.details?.obstacle == .draft)
    editor.drafts.ask(editor.projects.task!)
    editor.discardDraft()
    rest(editor)
    precondition(editor.discarding == nil && editor.session.details?.obstacle == nil && !editor.drafted.contains(water))
    precondition((try! bytes()) == expected && !editor.projects.locks(editor.projects.task!))

    // Its text is one step away, and the way back saves it.
    try draft("черновик")
    editor.navigator.open(text: editor.projects.task!)
    rest(editor)
    precondition(editor.writer.draft.hasSuffix("черновик") && editor.session.place?.route == .project(yard))
    type(editor.writer.draft + " и ещё ", editor)
    precondition(editor.drafted.contains(water))
    editor.navigator.flip()
    rest(editor)
    expected += "черновик и ещё "
    precondition(editor.writer.doc == nil && editor.session.details?.obstacle == nil && !editor.drafted.contains(water))
    precondition((try! bytes()) == expected && !editor.projects.locks(editor.projects.task!))

    // The card saves the text as well as the editor does.
    try draft("дописано")
    precondition(editor.session.details?.obstacle == .draft)
    editor.drafts.save(editor.projects.task!)
    rest(editor)
    expected += "дописано"
    precondition(
        (try! bytes()) == expected && editor.session.details?.obstacle == nil && editor.session.details?.text.contains("дописано") == true)
    try step("status: open", "status: done") { editor.projects.toggle($0) }
    try step("status: done", "status: open") { editor.projects.toggle($0) }

    // The text is edited in the card without its title. A property changes next to it, and both reach the file.
    editor.navigator.flip()
    rest(editor)
    precondition(editor.projects.card == water && editor.writer.draft.hasPrefix("  Текст 🌱  \n") && editor.writer.clean)
    type(editor.writer.draft + " рядом", editor)
    let field = editor.notes.opened
    precondition(!editor.writer.clean && !editor.projects.locks(editor.projects.task!))
    editor.projects.set(editor.projects.task!, status: .blocked)
    rest(editor)
    expected = expected.replacingOccurrences(of: "status: open", with: "status: blocked") + " рядом"
    precondition((try! bytes()) == expected && editor.projects.task?.status == .blocked && editor.session.trouble == nil)
    precondition(editor.notes.opened == field, "The text view must keep its cursor and undo history")
    precondition(editor.writer.clean && !editor.writer.stored && editor.writer.keeping == .settled)

    // The whole file is one command away, and the way back hides the title again.
    editor.notes.toggleSource()
    rest(editor)
    precondition(undated(editor.writer.draft) == expected.replacingOccurrences(of: "\r\n", with: "\n") && editor.projects.card == water)
    precondition(expected.contains("\r\n") && (try! bytes()).utf8.elementsEqual(expected.utf8))
    editor.notes.toggleSource()
    rest(editor)
    precondition(editor.writer.doc?.source == false && !editor.writer.draft.contains("# Полить"))
    precondition((try! bytes()).utf8.elementsEqual(expected.utf8), "Looking at the file must not change it")

    // A text that cannot be saved holds the property back. The draft stays.
    type(editor.writer.draft + " ещё", editor)
    let mine = editor.writer.draft
    let outside = expected + " чужое"
    try Data(outside.utf8).write(to: index.appendingPathComponent(water + ".md"))
    editor.projects.set(editor.projects.task!, status: .open)
    rest(editor)
    precondition((try! bytes()) == outside && editor.writer.draft == mine && editor.writer.doc?.conflict == true)
    precondition(editor.projects.card == water && (editor.projects.task.map(editor.projects.locks) ?? true))
    editor.notes.settle(keepMine: false, session: editor.notes.opened)
    rest(editor)
    expected = outside
    precondition(editor.writer.clean && editor.writer.draft.hasSuffix(" рядом чужое") && !editor.writer.draft.contains("# Полить"))
    editor.navigator.flip()
    rest(editor)
    precondition(editor.writer.doc == nil && editor.projects.card == water)
    try step("status: blocked", "status: open") { editor.projects.set($0, status: .open) }

    // A version that is already old is refused, and the card shows the current one.
    editor.navigator.go(.project(yard), .card(water))
    rest(editor)
    let shown = editor.projects.task!
    let other = Stranger(store: core.store)
    _ = other.look()
    precondition(other.run(command: ChangePriority(expected: shown.version, target: .low)).board != nil)
    expected = expected.replacingOccurrences(of: "priority: P1", with: "priority: P3")
    editor.projects.toggle(shown)
    rest(editor)
    precondition(editor.session.trouble?.id == water && editor.projects.task?.priority == .low && editor.projects.task?.status == .open)
    editor.navigator.go(.inbox)
    rest(editor)
    editor.navigator.go(.project(yard), .card(water))
    rest(editor)
    precondition(editor.session.trouble == nil)  // the message does not outlive its card
    try step("status: open", "status: done") { editor.projects.toggle($0) }
}
