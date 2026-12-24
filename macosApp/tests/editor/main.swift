import SwiftUI
import VaultCore

// The window model on the real core. build.sh gives this process its own home and bundle ID.
let disk = FileManager.default
let home = URL(fileURLWithPath: ProcessInfo.processInfo.environment["CFFIXED_USER_HOME"]!)
let support = try disk.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
precondition(support.path.hasPrefix(home.path), "Tests must not touch the real home")
let app = support.appendingPathComponent(Bundle.main.bundleIdentifier!)

func spin(_ done: () -> Bool) {
    let limit = Date().addingTimeInterval(20)
    while !done() {
        precondition(Date() < limit, "Timed out")
        RunLoop.main.run(until: Date().addingTimeInterval(0.005))
    }
}
/// Waits for the current step, the queued one and the draft.
func rest(_ editor: Editor) {
    spin { !editor.busy && editor.message != "Запись черновика…" }
    RunLoop.main.run(until: Date().addingTimeInterval(0.02))
    spin { !editor.busy }
}
func start() -> Editor { let editor = Editor(); rest(editor); return editor }
func note(_ path: String) -> Pick { .note(Exact(path)) }
func folder(_ path: String) -> Route { .folder(Exact(path)) }
func type(_ text: String, _ editor: Editor) { editor.edit(text, session: editor.opened); rest(editor) }
/// The stored copy of a note, found by its text.
func stored(_ text: String, _ vault: String) throws -> URL {
    let root = app.appendingPathComponent("Working/" + vault)
    return try disk.contentsOfDirectory(at: root, includingPropertiesForKeys: nil).first {
        $0.lastPathComponent != "index" && (try? String(contentsOf: $0, encoding: .utf8))?.contains(text) == true
    }!
}

let source = home.appendingPathComponent("source")
let files = [
    "a.md": "альфа", "b.md": "бета", "c.md": "гамма", "Озеро.md": "занято", "Дом/Глубже/d.md": "дельта",
    "Сад/Спорная.md": "---\ntype: task\nproject: Сад\nstatus: неизвестно\n---\nспорная",
    "Огород.md": "---\ntype: project\nproject: Огород\n---\n", "Двор.md": "---\ntype: project\nproject: Двор\n---\n",
    "Сад/Полив.md": "---\ntype: task\nproject: Сад\nstatus: open\n---\nполив",
]
for (path, text) in files {
    let url = source.appendingPathComponent(path)
    try disk.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
    try Data(text.utf8).write(to: url)
}

// Nothing is chosen on the first launch.
var editor = start()
precondition(editor.store == nil && editor.place == nil && editor.ids.isEmpty)

// A thought typed while an import runs belongs to the user.
editor.select(.folder(source))
editor.thought = "важная мысль"
rest(editor)
precondition(editor.thought == "важная мысль" && editor.place == Place(route: .inbox))
editor.thought = ""
let first = editor.vault!

// Only the newest of several quick choices is carried out, the current row included.
editor.go(folder(""), note("a.md")); rest(editor)
editor.go(folder(""), note("b.md"))
editor.go(folder(""), note("c.md"))
editor.go(folder(""), note("a.md"))
rest(editor)
precondition(editor.place?.pick == note("a.md") && editor.doc?.id.path == "a.md")

// A draft survives navigation and a restart, together with the place.
type("альфа и черновик", editor)
precondition(editor.message == "Черновик записан")
editor.go(folder("Дом/Глубже"), note("Дом/Глубже/d.md")); rest(editor)
precondition(editor.expanded.contains(Exact("Дом")) && editor.doc?.id.path == "Дом/Глубже/d.md")
editor.go(folder(""), note("a.md")); rest(editor)
precondition(editor.draft == "альфа и черновик")
editor = start()
precondition(editor.vault == first && editor.place == Place(route: folder(""), pick: note("a.md")))
precondition(editor.draft == "альфа и черновик")

// A folder that cannot be read changes neither the vault, the row nor the text.
let locked = home.appendingPathComponent("locked")
try disk.createDirectory(at: locked, withIntermediateDirectories: true, attributes: [.posixPermissions: 0])
editor.select(.folder(locked)); rest(editor)
precondition(editor.vault == first && editor.draft == "альфа и черновик" && !editor.message.isEmpty)
precondition(editor.ids == [first])

// A draft that cannot be written keeps the window where it is.
let index = app.appendingPathComponent("Working/" + first)
try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
editor.edit("не пишется", session: editor.opened)
spin { editor.message.hasPrefix("Ошибка черновика") }
editor.go(folder(""), note("b.md")); rest(editor)
precondition(editor.stuck && editor.doc?.id.path == "a.md" && editor.draft == "не пишется")
editor.select(.sample); rest(editor)
precondition(editor.vault == first && editor.draft == "не пишется")
try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
editor.reload(); rest(editor)
precondition(!editor.stuck && editor.draft == "не пишется")

// Closing without writing keeps the folder.
editor.discard(); rest(editor)
precondition(editor.place == Place(route: folder("")) && editor.doc == nil && editor.clean && !editor.files.isEmpty)

// Saving confirms the text and keeps what was typed meanwhile.
editor.go(folder(""), note("b.md")); rest(editor)
type("бета 2", editor)
editor.save()
editor.edit("бета 3", session: editor.opened)
rest(editor)
precondition(editor.draft == "бета 3" && editor.doc?.body == "бета 2" && editor.message == "Черновик записан")
editor.save(); rest(editor)
precondition(editor.clean && editor.message == "Сохранено")

// Reading again finds a change made outside and never hides the conflict.
editor.go(folder(""), note("c.md")); rest(editor)
try Data("чужая гамма".utf8).write(to: stored("гамма", first))
editor.reload(); rest(editor)
precondition(editor.doc?.conflict == true && editor.failure?.path == "c.md")
let stale = editor.opened - 1
editor.settle(keepMine: false, session: stale); rest(editor)
precondition(editor.doc?.conflict == true)
editor.settle(keepMine: false, session: editor.opened); rest(editor)
precondition(editor.doc?.conflict == false && editor.draft == "чужая гамма" && editor.failure == nil)

// A rejected command leaves the selected card alone.
editor.go(.project(Exact("Сад"))); rest(editor)
let card = editor.board!.openTasks[0].change.expected.noteId
editor.go(.project(Exact("Сад")), .card(card)); rest(editor)
// "Озеро.md" is an ordinary note, so the suggested path is taken. The form says so before the core does.
editor.propose(.project, title: "Озеро"); rest(editor)
precondition(editor.form?.path == "Озеро.md" && editor.problems(in: editor.form!).file != nil && !editor.ready(editor.form!))
editor.submit(editor.form!); rest(editor)
precondition(editor.form != nil && editor.place == Place(route: .project(Exact("Сад")), pick: .card(card)))
let taken = Paths.shared.document(vault: first, path: "Озеро.md")!
editor.run(CreateProject(destination: taken, name: "Озеро", noteId: UUID().uuidString.lowercased())); rest(editor)
precondition(editor.place == Place(route: .project(Exact("Сад")), pick: .card(card)) && !editor.message.isEmpty)
editor.form = nil

// A form opened for one vault does nothing in another.
editor.go(folder(""), note("c.md")); rest(editor)
editor.move()
var move = editor.form!
move.custom = "унесённая.md"
editor.propose(.note)
var new = editor.form!
new.custom = "чужая"
precondition(editor.ready(move) && editor.ready(new) && new.path == "чужая.md")
editor.select(.sample); rest(editor)
let second = editor.vault!
precondition(editor.form == nil && second != first && editor.ids.count == 2 && editor.place == Place(route: .inbox))
let before = editor.place
editor.submit(move); rest(editor)
editor.submit(new); rest(editor)
precondition(editor.place == before)
editor.go(folder("")); rest(editor)
precondition(!editor.files.isEmpty && !editor.files.contains { $0.name == "чужая.md" })
editor.go(.inbox); rest(editor)

// A capture goes to the Inbox and clears only the text that was sent.
editor.thought = "мысль 🌱\nвторая строка"
editor.capture(); rest(editor)
precondition(editor.thought.isEmpty && editor.board?.inbox.first?.text == "мысль 🌱\nвторая строка")

// The first vault returns to its own place, and the moved note is followed.
editor.select(.working(first)); rest(editor)
precondition(editor.place == Place(route: folder(""), pick: note("c.md")))
editor.move(); rest(editor)
precondition(editor.folders.map(\.text) == ["", "Дом", "Дом/Глубже", "Сад"] && !editor.ready(editor.form!))
editor.form!.folder = Exact("Дом")
editor.submit(editor.form!); rest(editor)
precondition(editor.form == nil)
precondition(editor.place == Place(route: folder("Дом"), pick: note("Дом/c.md")) && editor.draft == "чужая гамма")

// The last copy of a deleted file stays in the window.
try disk.removeItem(at: stored("чужая гамма", first))
editor.reload(); rest(editor)
precondition(editor.doc?.missing == true && editor.draft == "чужая гамма")
editor.settle(keepMine: true, session: editor.opened); rest(editor)
precondition(editor.doc?.missing == false && editor.draft == "чужая гамма" && editor.failure == nil)

// The Inbox command opens the Inbox even after the list of problems.
precondition(editor.board?.problems.isEmpty == false)
editor.go(.problems); rest(editor)
precondition(editor.place?.route == .problems)
editor.open(section: 1); rest(editor)
precondition(editor.place?.route == .inbox)

// A thought is stored byte by byte. The open note keeps its text view and its unsaved text.
editor.go(folder(""), note("b.md")); rest(editor)
type("бета и правка", editor)
let session = editor.opened
let thought = "  Йод и и\u{306}од 🌱👩‍👩‍👧\r\n---\n\"кавычки\" -- и [[Тропа]]\n\n"
let header = "---\ntype: note\nstatus: inbox\n---\n"
editor.composing = true
editor.thought = thought
editor.capture()
editor.edit("бета и новая правка", session: session)
rest(editor)
precondition(editor.thought.isEmpty && !editor.composing && editor.refusal == nil)
let written = try Data(contentsOf: stored("[[Тропа]]", first))
precondition(written == Data((header + thought).utf8))
precondition(editor.opened == session && editor.draft == "бета и новая правка" && editor.message == "Черновик записан")
precondition(editor.files.contains { $0.name.hasPrefix("Inbox-") } && editor.board?.inbox.count == 1)
editor.save(); rest(editor)

// A refused capture keeps the text, and the repeated one leaves a single record.
try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
editor.thought = "вторая"
editor.capture()
editor.composing = false // Esc while it is being sent
rest(editor)
precondition(editor.thought == "вторая" && editor.composing && editor.repeating)
precondition(editor.refusal?.path == nil && editor.refusal?.present == false)
try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
editor.capture(); rest(editor)
precondition(editor.thought.isEmpty && !editor.composing && editor.refusal == nil)
precondition(editor.board?.inbox.filter { $0.text == "вторая" }.count == 1)

// A note changed outside stops the capture and is named.
let beta = try stored("бета и новая правка", first), kept = try Data(contentsOf: beta)
try Data("чужая".utf8).write(to: beta)
editor.thought = "третья"
editor.capture(); rest(editor)
precondition(editor.thought == "третья" && editor.refusal?.path == "b.md" && editor.failure?.path == "b.md")
try kept.write(to: beta)
editor.capture(); rest(editor)
precondition(editor.thought.isEmpty && editor.board?.inbox.count == 3 && editor.failure == nil)

// Hiding the panel keeps the text. Losing it takes the user's word.
editor.composing = true
editor.thought = "не отправлено"
editor.composing = false
var asked = 0
editor.discards = { asked += 1; return false }
editor.select(.working(second)); rest(editor)
precondition(asked == 1 && editor.vault == first && editor.thought == "не отправлено" && editor.composing)
precondition(!editor.leavesThought())
editor.discards = { true }
precondition(editor.leavesThought())
editor.select(.working(second)); rest(editor)
precondition(editor.vault == second && editor.thought.isEmpty && !editor.composing)
editor.select(.working(first)); rest(editor)

// Three thoughts in a row. The form moves on by itself and remembers the project.
func rows() -> [String] { editor.board!.inbox.map(\.expected.noteId) }
let queue = rows()
editor.go(.inbox, .card(queue[0])); rest(editor)
precondition(editor.receivers == [Exact("Двор"), Exact("Огород")] || editor.receivers == [Exact("Огород"), Exact("Двор")])
precondition(editor.review(queue[0]).project == nil && editor.command(for: queue[0]) == nil)
let texts = Dictionary(uniqueKeysWithValues: editor.board!.inbox.map { ($0.expected.noteId, $0.text) })
editor.triage(queue[0]); rest(editor)
precondition(rows() == queue)
editor.reviews[queue[0]] = Review(project: Exact("Огород"), title: "Первая задача ", priority: .high)
editor.reviews[queue[1]] = Review(kind: .note, project: Exact("Огород"), title: "Заметка", priority: .low)
editor.triage(queue[0]); rest(editor)
precondition(rows() == Array(queue[1...]) && editor.place?.pick == .card(queue[1]) && editor.wanted == .detail)
precondition(editor.message == "Задача добавлена в «Огород»" && editor.reviews[queue[0]] == nil)
let task = editor.board!.note(id: queue[0])!
precondition(task.type == "task" && task.title == "Первая задача" && task.priority == .high && task.project == "Огород")

// The record changed after it was shown: nothing is written, the fields stay, the next attempt works.
let core = (editor.store as! WorkingBrowser).vault
let row = editor.board!.inbox[0].expected
_ = try core.rename(version: row, path: "Дом/мысль.md").checked()
editor.triage(queue[1]); rest(editor)
precondition(editor.trouble?.id == queue[1] && editor.place?.pick == .card(queue[1]))
precondition(editor.review(queue[1]).title == "Заметка" && rows().contains(queue[1]))
editor.triage(queue[1]); rest(editor)
let filed = editor.board!.note(id: queue[1])!
precondition(editor.trouble == nil && filed.type == "note" && filed.priority == nil && filed.path == "Дом/мысль.md")

// An unsaved draft of the record stops the command. The keyboard stays with the kept fields.
editor.reviews[queue[2]] = Review(project: Exact("Двор"), title: "С черновиком")
editor.reveal(queue[2]); rest(editor)
let original = editor.draft
type(original + "правка", editor)
editor.go(.inbox, .card(queue[2])); rest(editor)
editor.wanted = nil
editor.triage(queue[2]); rest(editor)
precondition(editor.trouble?.id == queue[2] && editor.wanted == .detail && editor.review(queue[2]).title == "С черновиком")
editor.reveal(queue[2]); rest(editor)
precondition(editor.draft == original + "правка")
// Text put back while a thought is being sent does not leave the old draft behind.
editor.thought = "четвёртая"
editor.capture()
editor.edit(original, session: editor.opened)
rest(editor)
precondition(editor.clean && editor.doc?.hasDraft == false && editor.thought.isEmpty)
editor.go(.inbox); rest(editor)

// A record filed behind the window's back is reported as gone, not as a wrong title.
let fourth = editor.board!.inbox.first { $0.text == "четвёртая" }!.expected
editor.go(.inbox, .card(fourth.noteId)); rest(editor)
editor.reviews[fourth.noteId] = Review(project: Exact("Двор"), title: "Дважды")
let aside = editor.command(for: fourth.noteId)!
precondition(BoardController(vault: core).show(project: nil, change: aside).message.isEmpty)
editor.triage(fourth.noteId); rest(editor)
precondition(editor.place == Place(route: .inbox) && editor.trouble == nil && editor.reviews[fourth.noteId] == nil)
precondition(editor.message.hasPrefix("Записи больше нет"))
editor.go(.inbox, .card(queue[2])); rest(editor)
editor.reviews[queue[2]] = nil

// A refused write keeps the fields as well.
precondition(editor.place?.pick == .card(queue[2]) && editor.review(queue[2]).project == Exact("Огород"))
editor.reviews[queue[2]] = Review(project: Exact("Двор"), title: "Последняя")
try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
editor.triage(queue[2]); rest(editor)
try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
precondition(rows() == [queue[2]] && editor.review(queue[2]).title == "Последняя")
editor.wanted = nil
editor.triage(queue[2]); rest(editor)
precondition(rows().isEmpty && editor.place == Place(route: .inbox) && editor.wanted == .list)
for id in queue {
    let file = try String(contentsOf: index.appendingPathComponent(id + ".md"), encoding: .utf8)
    precondition(file.utf8.count > texts[id]!.utf8.count && Array(file.utf8.suffix(texts[id]!.utf8.count)) == Array(texts[id]!.utf8))
}

// Every property command changes its own value and not one byte more.
let garden = Exact("Огород"), yard = Exact("Двор")
let plain = "---\r\n# комментарий\r\ntype: task\r\ntitle: \"Полить\"\r\nproject: Огород   # куда\r\nstatus: open\r\npriority: P3\r\ntags: [а, б]\r\n---\r\n# Полить\r\n\r\n  Текст 🌱  \r\n"
_ = try core.create(path: "Дом/Полить.md", text: plain).checked()
_ = try core.create(path: "Дом/Вторая.md", text: "---\ntype: task\nproject: Огород\nstatus: open\n---\nвторая\n").checked()
editor.reload(); rest(editor)
editor.go(.project(garden)); rest(editor)
func find(_ path: String) -> KnowledgeNote {
    (editor.board!.openTasks + editor.board!.doneTasks).compactMap { editor.board!.note(id: $0.change.expected.noteId) }.first { $0.path == path }!
}
let water = find("Дом/Полить.md").version.noteId
func bytes() throws -> String { String(decoding: try Data(contentsOf: index.appendingPathComponent(water + ".md")), as: UTF8.self) }
editor.go(.project(garden), .card(water)); rest(editor)
precondition(editor.details?.text == "Текст 🌱" && editor.details?.obstacle == nil)
var expected = plain
func step(_ from: String, _ to: String, _ act: (KnowledgeNote) -> Void) throws {
    act(editor.board!.note(id: water)!)
    rest(editor)
    expected = expected.replacingOccurrences(of: from, with: to)
    precondition(try! bytes().utf8.elementsEqual(expected.utf8), "\(try! bytes().debugDescription)")
}
try step("status: open", "status: in-progress") { editor.set($0, status: .active) }
try step("priority: P3", "priority: P1") { editor.set($0, priority: .high) }
try step("status: in-progress", "status: done") { editor.toggle($0) }
precondition(editor.place?.pick == .card(water) && editor.task?.status == .done && editor.trouble == nil)
try step("status: done", "status: open") { editor.toggle($0) }
try step("status: open", "status: open") { editor.set($0, status: .open) } // nothing to change, nothing is written

// A moved task leaves its neighbour selected and tells where it went.
let queueOf = (editor.board!.openTasks + editor.board!.doneTasks).map(\.change.expected.noteId)
try step("project: Огород", "project: 'Двор'") { editor.assign($0.version.noteId, to: yard) }
precondition(editor.place?.route == .project(garden) && editor.moved?.id == water && editor.moved?.project == yard)
let place = queueOf.firstIndex(of: water)!
precondition(editor.place?.pick == .card(queueOf[place + 1 < queueOf.count ? place + 1 : place - 1]) && editor.wanted == .list)
editor.go(.project(yard), .card(water)); rest(editor)
precondition(editor.moved == nil && editor.task?.version.noteId == water)
editor.assign(water, to: Exact("Сад")); rest(editor) // no description, so nothing happens
precondition(editor.task?.project == "Двор" && (try! bytes()) == expected)

// The last task of a project without a description takes the window along.
_ = try core.create(path: "Дом/Последняя.md", text: "---\ntype: task\nproject: Чердак\nstatus: open\n---\nодна\n").checked()
editor.reload(); rest(editor)
let attic = Exact("Чердак")
editor.go(.project(attic)); rest(editor)
let alone = find("Дом/Последняя.md").version.noteId
precondition(editor.board?.destination == nil && editor.assign(alone, to: yard))
precondition(!editor.assign(alone, to: garden)) // one command at a time
rest(editor)
precondition(editor.place == Place(route: .project(yard), pick: .card(alone)) && editor.moved == nil)
precondition(editor.board?.projects.contains("Чердак") == false)

// A task that is not selected leaves the selection alone.
editor.go(.project(yard), .card(water)); rest(editor)
editor.assign(alone, to: garden); rest(editor)
precondition(editor.place?.pick == .card(water) && editor.moved?.id == alone)

// A draft holds the properties of its task and nothing else.
editor.reveal(water); rest(editor)
type(editor.draft + "черновик", editor)
editor.go(.project(yard), .card(water)); rest(editor)
precondition(editor.details?.obstacle == .draft)
editor.toggle(editor.task!); rest(editor)
precondition(editor.trouble?.id == water && editor.task?.status == .open && (try! bytes()) == expected)
editor.reveal(water); rest(editor)
precondition(editor.draft.hasSuffix("черновик"))
type(editor.doc!.body, editor)

// A version that is already old is refused, and the card shows the current one.
editor.go(.project(yard), .card(water)); rest(editor)
let shown = editor.task!
let other = BoardController(vault: core)
_ = other.show(project: nil, change: nil)
precondition(other.show(project: nil, change: ChangePriority(expected: shown.version, target: .low)).board != nil)
expected = expected.replacingOccurrences(of: "priority: P1", with: "priority: P3")
editor.toggle(shown); rest(editor)
precondition(editor.trouble?.id == water && editor.task?.priority == .low && editor.task?.status == .open)
editor.go(.inbox); rest(editor)
editor.go(.project(yard), .card(water)); rest(editor)
precondition(editor.trouble == nil) // the message does not outlive its card
try step("status: open", "status: done") { editor.toggle($0) }

// Forms: a suggested name, a refused write that keeps the input, and one file after the retry.
editor.propose(.task); rest(editor)
precondition(editor.form?.project == yard && !editor.ready(editor.form!))
editor.form!.title = "  Проверить / фонарь "
precondition(editor.form!.path == "Двор — Проверить - фонарь.md" && !editor.ready(editor.form!))
editor.form!.priority = .medium
editor.form!.folder = Exact("Дом/Глубже")
precondition(editor.ready(editor.form!))
let key = editor.form!.id
try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
editor.submit(editor.form!); rest(editor)
try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
precondition(editor.form?.title == "  Проверить / фонарь " && editor.form?.id == key && editor.refusedForm != nil)
editor.submit(editor.form!); rest(editor)
precondition(editor.form == nil && editor.place == Place(route: .project(yard), pick: .card(key)))
precondition(editor.task?.path == "Дом/Глубже/Двор — Проверить - фонарь.md" && editor.task?.title == "Проверить / фонарь")
precondition(editor.task?.priority == .medium && editor.task?.status == .open)
editor.propose(.task, title: "Проверить / фонарь"); rest(editor)
editor.form!.priority = .low
editor.form!.folder = Exact("Дом/Глубже")
precondition(editor.problems(in: editor.form!).file == "Этот путь занят. Измените имя файла.")
editor.form!.title = String(repeating: "длинное ", count: 40)
precondition(editor.form!.path.components(separatedBy: "/").last!.utf8.count <= 120 && editor.ready(editor.form!))
editor.form!.custom = String(repeating: "д", count: 60)
precondition(editor.problems(in: editor.form!).file == "Имя файла слишком длинное")

editor.form!.custom = "а/б"
precondition(editor.problems(in: editor.form!).file == "В имени файла нельзя / и \\")
editor.form!.custom = ".md"
precondition(editor.problems(in: editor.form!).file == "Введите имя файла")
editor.form!.custom = "имя .md"
precondition(editor.problems(in: editor.form!).file == "Уберите пробел перед .md")

// The file was made although the window never heard of it: no second one, only a way to open it.
editor.form!.custom = nil
editor.form!.title = "Потерянная"
let lost = editor.form!
let other2 = BoardController(vault: core)
precondition(other2.show(project: nil, change: CreateTask(destination: Paths.shared.document(vault: first, path: lost.path)!,
    project: editor.board!.destinations.first { $0.project == "Двор" }!.version, title: "Потерянная", priority: .low, noteId: lost.id)).board != nil)
editor.submit(lost); rest(editor)
precondition(editor.made(lost)?.path == lost.path && editor.refusedForm!.hasPrefix("Файл уже создан") && !editor.ready(lost))
precondition(editor.problems(in: lost).file == nil)
editor.open(editor.made(lost)!); rest(editor)
precondition(editor.form == nil && editor.place == Place(route: .project(yard), pick: .card(lost.id)))

// Two descriptions: the chosen project stays in the form and the reason stands next to it.
editor.propose(.task, title: "Спор"); rest(editor)
editor.form!.priority = .low
_ = try core.create(path: "Двор второй.md", text: "---\ntype: project\nproject: Двор\n---\n").checked()
editor.submit(editor.form!); rest(editor)
precondition(editor.form?.title == "Спор" && editor.form?.project == yard && editor.refusedForm != nil)
precondition(editor.problems(in: editor.form!).project != nil && !editor.ready(editor.form!) && !editor.assign(alone, to: yard))
editor.form = nil
editor.go(.folder(Exact("")), .note(Exact("Двор второй.md"))); rest(editor)

// A form over a changed note: a refusal keeps the editor as it is, a new note keeps the draft.
type("правка под листом", editor)
let under = editor.opened
editor.propose(.note); rest(editor)
editor.form!.custom = "под листом"
try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
editor.submit(editor.form!); rest(editor)
try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
precondition(editor.form != nil && editor.refusedForm != nil && editor.opened == under && editor.draft == "правка под листом")
editor.submit(editor.form!); rest(editor)
precondition(editor.form == nil && editor.doc?.id.path == "под листом.md")
editor.move(); rest(editor)
editor.form!.custom = "Под листом.md"
precondition(editor.ready(editor.form!)) // only the case changes
editor.submit(editor.form!); rest(editor)
precondition(editor.form == nil && editor.doc?.id.path == "Под листом.md")
editor.go(.folder(Exact("")), .note(Exact("Двор второй.md"))); rest(editor)
precondition(editor.draft == "правка под листом")
type(editor.doc!.body, editor)
editor.toggleSource(); rest(editor)
type(editor.draft.replacingOccurrences(of: "type: project", with: "type: note"), editor)
editor.save(); rest(editor)
editor.go(.project(yard), .card(water)); rest(editor)
precondition(editor.receivers.contains(yard))
editor.propose(.task); rest(editor)

// The project of an open form lost its description: the core refuses, the input stays.
editor.form!.priority = .low
editor.form!.title = "Опоздавшая"
let late = editor.form!, yardNote = editor.board!.destinations.first { $0.project == "Двор" }!
_ = try core.rename(version: yardNote.version, path: "Двор 2.md").checked()
editor.submit(late); rest(editor)
precondition(editor.form?.title == "Опоздавшая" && editor.refusedForm != nil && editor.ready(editor.form!))
editor.submit(editor.form!); rest(editor)
precondition(editor.form == nil && editor.task?.title == "Опоздавшая")

// A new project opens empty. The same name again is refused, whatever its case.
editor.propose(.project, title: "Берег: новый"); rest(editor)
editor.submit(editor.form!); rest(editor)
precondition(editor.place == Place(route: .project(Exact("Берег: новый"))) && editor.board?.destination != nil)
editor.propose(.project, title: "берег: НОВЫЙ")
precondition(editor.problems(in: editor.form!).title == "Проект с таким именем уже существует")
editor.form = nil

// A missing vault leaves the others to choose from.
UserDefaults.standard.set(UUID().uuidString.lowercased(), forKey: "working")
editor = start()
precondition(editor.store == nil && editor.ids.count == 2 && !editor.message.isEmpty)

// The text view gives back exactly what was typed or pasted, unfinished input included.
_ = NSApplication.shared
var typed = ""
let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 300, height: 200), styleMask: [], backing: .buffered, defer: true)
window.contentView = NSHostingView(rootView: PlainText(text: Binding(get: { typed }, set: { typed = $0 }), label: "Мысль") {})
window.contentView!.layoutSubtreeIfNeeded()
func field(_ view: NSView) -> NSTextView? { view as? NSTextView ?? view.subviews.lazy.compactMap(field).first }
let view = field(window.contentView!)!
let anywhere = NSRange(location: NSNotFound, length: 0)
view.insertText("--- \"и\u{306}\" 🌱\r\n", replacementRange: anywhere)
precondition(typed.utf8.elementsEqual("--- \"и\u{306}\" 🌱\r\n".utf8))
view.setMarkedText("nihao", selectedRange: NSRange(location: 5, length: 0), replacementRange: anywhere)
view.unmarkText()
precondition(typed.hasSuffix("nihao"))

print("Editor OK")
