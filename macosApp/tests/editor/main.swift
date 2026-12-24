import SwiftUI
import VaultCore

// The window model on the real core. build.sh gives this process its own home and bundle ID.
let disk = FileManager.default
let home = URL(fileURLWithPath: ProcessInfo.processInfo.environment["CFFIXED_USER_HOME"]!)
let support = try disk.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
precondition(support.path.hasPrefix(home.path), "Tests must not touch the real home")
let app = support.appendingPathComponent(Bundle.main.bundleIdentifier!)

/// Stands in for the app itself, which has its own entry point.
enum Axonory { static let window = "vault" }

func spin(_ done: () -> Bool) {
    let limit = Date().addingTimeInterval(20)
    while !done() {
        precondition(Date() < limit, "Timed out")
        RunLoop.main.run(until: Date().addingTimeInterval(0.005))
    }
}
/// Waits for the current step, the queued one and the draft.
func rest(_ editor: Editor) {
    spin { !editor.busy && editor.keeping != .writing }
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

// The part of a crash: another process types into the chosen vault until it is killed.
if let mode = CommandLine.arguments.dropFirst().first {
    let editor = start()
    editor.edit("написано до сбоя", session: editor.opened)
    spin { editor.keeping == .written }
    if mode == "save" {
        editor.save()
        editor.edit("написано до сбоя", session: editor.opened)
    }
    FileHandle.standardOutput.write(Data("ready\n".utf8))
    while true { RunLoop.main.run(until: Date().addingTimeInterval(0.005)) }
}
func crash(_ mode: String, after delay: TimeInterval) throws {
    let child = Process(), pipe = Pipe()
    child.executableURL = Bundle.main.executableURL
    child.arguments = [mode]
    child.standardOutput = pipe
    try child.run()
    precondition(String(decoding: pipe.fileHandleForReading.availableData, as: UTF8.self) == "ready\n")
    Thread.sleep(forTimeInterval: delay)
    kill(child.processIdentifier, SIGKILL)
    child.waitUntilExit()
    precondition(child.terminationReason == .uncaughtSignal)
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

// The first launch: a vault in a folder of the user, a project, a task, a thought and a note.
let documents = home.appendingPathComponent("Документы")
try disk.createDirectory(at: documents, withIntermediateDirectories: true)
let mine = documents.appendingPathComponent("Мои заметки")
editor.select(.create(documents.appendingPathComponent(".плохое"), copy: false)); rest(editor)
precondition(editor.store == nil && !editor.message.isEmpty && (try! disk.contentsOfDirectory(atPath: documents.path)).isEmpty)
editor.select(.create(mine, copy: false)); rest(editor)
let own = editor.vault!
precondition(editor.board?.blank == true && editor.store?.label == "Мои заметки" && editor.ids == [own])
precondition(editor.location.map { FolderFiles.same($0, mine) } == true)
func fill(_ kind: Form.Kind, _ change: (inout Form) -> Void) {
    editor.propose(kind)
    spin { editor.form != nil && !editor.busy }
    var form = editor.form!
    change(&form)
    editor.submit(form); rest(editor)
    precondition(editor.form == nil, editor.refusedForm ?? "")
}
fill(.project) { $0.title = "Сад?" }
fill(.task) { ($0.title, $0.project, $0.priority) = ("Когда полив?", Exact("Сад?"), .high) }
fill(.note) { $0.custom = "Заметка" }
type("[[Сад-]] и текст", editor)
editor.save(); rest(editor)
editor.thought = "мысль"
editor.capture(); rest(editor)
let names = try disk.contentsOfDirectory(atPath: mine.path)
precondition(Set(["Сад-.md", "Сад- — Когда полив-.md", "Заметка.md"]).isSubset(of: names) && names.count == 5)
precondition(try! String(contentsOf: mine.appendingPathComponent("Заметка.md"), encoding: .utf8) == "[[Сад-]] и текст")
let ids = editor.files.count
precondition(ids == 4)

// An edit in another program is simply there. With unsaved text it is a conflict.
try Data("из другого редактора".utf8).write(to: mine.appendingPathComponent("Заметка.md"))
editor.thought = "вторая"
editor.capture(); rest(editor) // reads every note again behind the open one
type("моя правка", editor)
precondition(editor.doc?.conflict == true && editor.draft == "моя правка" && editor.keeping == .written)
editor.settle(keepMine: false, session: editor.opened); rest(editor)
precondition(editor.draft == "из другого редактора" && editor.clean)

// The app and everything it kept privately are gone. The folder opens as the same vault.
func reset() throws {
    try disk.removeItem(at: app)
    UserDefaults.standard.removePersistentDomain(forName: Bundle.main.bundleIdentifier!)
}
let listed = try disk.contentsOfDirectory(atPath: mine.path).sorted()
try reset()
editor = start()
precondition(editor.store == nil && editor.ids.isEmpty && editor.message.isEmpty)
editor.select(.open(documents)); rest(editor)
precondition(editor.store == nil && editor.message.contains("Мои заметки"))
editor.select(.open(mine)); rest(editor)
precondition(editor.vault == own && editor.ids == [own] && editor.board?.projects == ["Сад?"] && editor.board?.inbox.count == 2)
precondition(editor.message.contains("Проекты: 1 · задачи: 1 · записи и заметки: 3"), editor.message)
precondition(try! disk.contentsOfDirectory(atPath: mine.path).sorted() == listed)
editor.select(.open(mine)); rest(editor)
precondition(editor.vault == own && editor.ids == [own])

// A copy made in the Finder has the same identity and must not share its drafts.
let twin = documents.appendingPathComponent("Копия")
try disk.copyItem(at: mine, to: twin)
editor.select(.open(twin)); rest(editor)
precondition(editor.message.contains("копия") && editor.location.map { FolderFiles.same($0, mine) } == true)
try disk.removeItem(at: twin)

// The folder follows a new name and is asked for again when it is gone.
let renamed = documents.appendingPathComponent("Новое имя")
try disk.moveItem(at: mine, to: renamed)
editor = start()
precondition(editor.vault == own && editor.store?.label == "Новое имя")
let away = home.appendingPathComponent("away.zip")
try disk.moveItem(at: renamed.appendingPathComponent(".axonory"), to: away)
editor = start()
precondition(editor.store == nil && editor.ids == [own] && editor.message.contains("нет хранилища"), editor.message)
try disk.moveItem(at: away, to: renamed.appendingPathComponent(".axonory"))
editor.select(.working(own)); rest(editor)
precondition(editor.vault == own)

// A private vault gets a copy in a folder and stays as it was.
editor.select(.sample); rest(editor)
let hidden = editor.vault!, tasks = editor.board!.projects
precondition(editor.location == nil)
editor.select(.create(documents.appendingPathComponent("Из приложения"), copy: true)); rest(editor)
precondition(editor.location != nil && editor.board?.projects == tasks && editor.ids.contains(hidden) && editor.ids.count == 3)
try reset()
editor = start()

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
precondition(editor.keeping == .written && editor.stored)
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
spin { editor.stuck }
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
precondition(editor.draft == "бета 3" && editor.doc?.body == "бета 2" && editor.keeping == .written)
editor.save(); rest(editor)
precondition(editor.clean && editor.keeping == .settled && !editor.stored)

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
precondition(editor.opened == session && editor.draft == "бета и новая правка" && editor.keeping == .written)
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
precondition(BoardController(store: core.store).show(project: nil, change: aside).message.isEmpty)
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
let other = BoardController(store: core.store)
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
editor.form!.title = "две\u{2028}строки"
precondition(editor.problems(in: editor.form!).title == "Введите одну строку" && !editor.ready(editor.form!))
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
let other2 = BoardController(store: core.store)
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

// Properties of the open file are read by the core. The whole file keeps them as text.
editor.go(folder("Дом"), note("Дом/Полить.md")); rest(editor)
precondition(editor.header?.properties.count == 6 && editor.header?.priority == .low && editor.doc?.source == false)
editor.toggleSource(); rest(editor)
precondition(editor.doc?.source == true && editor.draft.hasPrefix("---\n# комментарий") && editor.wanted == .detail)
editor.toggleSource(); rest(editor)
precondition(editor.doc?.source == false)

// A card and its file are two views of one row. The place survives a restart.
func text(_ path: String) throws -> String { // the committed file, found in the vault by the core
    let id = (try core.read(path: path).checked().document!.version!).noteId
    return String(decoding: try Data(contentsOf: index.appendingPathComponent(id + ".md")), as: UTF8.self)
}
_ = try core.create(path: "Дом/Вид.md", text: "---\ntype: task\nproject: Двор\nstatus: open\n---\nтекст задачи").checked()
editor.reload(); rest(editor)
editor.go(.project(yard)); rest(editor)
let viewed = find("Дом/Вид.md").version.noteId
precondition(!editor.flips)
editor.go(.project(yard), .card(viewed)); rest(editor)
editor.flip(); rest(editor)
precondition(editor.place == Place(route: .project(yard), pick: .card(viewed), source: true) && editor.draft == "текст задачи")
editor.go(.project(yard), .card(viewed)); rest(editor)
precondition(editor.place?.source == true) // the same row again changes nothing
type("текст задачи и правка", editor)
precondition(editor.locks(editor.task!) && !editor.settledNote)
editor = start()
precondition(editor.place == Place(route: .project(yard), pick: .card(viewed), source: true) && editor.keeping == .restored)
precondition(editor.draft == "текст задачи и правка" && editor.message.isEmpty)
editor.flip(); rest(editor)
precondition(editor.doc == nil && editor.details?.obstacle == .draft && editor.locks(editor.task!))
editor.flip(); rest(editor)
editor.save(); rest(editor)
precondition(editor.place?.source == true && editor.place?.pick == .card(viewed) && editor.clean)
precondition(try! text("Дом/Вид.md") == "---\ntype: task\nproject: Двор\nstatus: open\n---\nтекст задачи и правка")
editor.toggleSource(); rest(editor)
editor.set(editor.task!, status: .active); rest(editor)
precondition(editor.doc?.source == true && editor.draft.contains("status: in-progress"))
editor.toggleSource(); rest(editor)
precondition(editor.place?.source == true && editor.task?.status == .active && editor.draft == "текст задачи и правка")
editor.flip(); rest(editor)
precondition(editor.details?.text == "текст задачи и правка" && !editor.locks(editor.task!))
editor.flip(); rest(editor)

// Another project in the text takes the task away from the list, not from the editor.
editor.toggleSource(); rest(editor)
type(editor.draft.replacingOccurrences(of: "project: Двор", with: "project: Огород"), editor)
editor.save(); rest(editor)
precondition(editor.doc?.id.path == "Дом/Вид.md" && editor.moved?.project == garden && !editor.flips)
let gone = editor.draft
type(gone + "\nещё строка", editor)
editor.thought = "мысль поверх исходника"
editor.capture(); rest(editor)
precondition(editor.place == Place(route: .project(yard), pick: .card(viewed), source: true)) // the open text keeps its row
editor = start()
precondition(editor.draft.hasSuffix("ещё строка") && editor.keeping == .restored)
type(gone, editor)
editor.reload(); rest(editor)
precondition(editor.doc == nil && editor.place == Place(route: .project(yard)))
editor.go(.project(garden), .card(viewed)); rest(editor)
editor.flip(); rest(editor)

// The file was changed outside: the user's text becomes a note of its own, the disk version stays.
type("мой текст", editor)
try Data("---\ntype: task\nproject: Огород\nstatus: open\n---\nчужой текст".utf8).write(to: index.appendingPathComponent(viewed + ".md"))
editor.save(); rest(editor)
precondition(editor.doc?.conflict == true && editor.unsaved == nil && editor.draft == "мой текст" && editor.stored && !editor.canSave)
editor.settle(keepMine: true, session: editor.opened); rest(editor)
precondition(editor.doc?.conflict == false && editor.draft == "мой текст" && editor.failure == nil && editor.place?.source == true)
let copied = editor.doc!.version!.noteId
precondition(copied != viewed && editor.place?.pick == .card(copied) && editor.task?.version.noteId == copied)
precondition(try! text("Дом/Вид.md").hasSuffix("чужой текст") && (try! text(editor.doc!.id.path)).hasSuffix("status: in-progress\n---\nмой текст"))

// The other answer drops the draft and takes the version from the disk.
editor.go(folder("Дом"), note("Дом/Вид.md")); rest(editor)
type("лишний текст", editor)
try Data("---\ntype: task\nproject: Огород\nstatus: open\n---\nс диска".utf8).write(to: index.appendingPathComponent(viewed + ".md"))
let kept2 = editor.opened
editor.reload(); rest(editor)
precondition(editor.draft == "лишний текст" && editor.doc?.conflict == true && editor.opened == kept2 && editor.stored)
editor.settle(keepMine: false, session: editor.opened); rest(editor)
precondition(editor.draft == "с диска" && editor.clean && !editor.stored && editor.failure == nil)
precondition(!disk.fileExists(atPath: index.appendingPathComponent(viewed + ".draft").path))

// A deleted file without edits: the separate copy still has every byte, the header included.
for (name, whole) in [("Цел.md", "---\ntype: task\nproject: Двор\nstatus: open # пока\n---\nтекст"), ("Пуст.md", "---\ntype: note\ntag: x\n---\n")] {
    _ = try core.create(path: "Дом/" + name, text: whole).checked()
    editor.reload(); rest(editor)
    editor.go(folder("Дом"), note("Дом/" + name)); rest(editor)
    let shown = editor.draft
    try disk.removeItem(at: index.appendingPathComponent(editor.doc!.version!.noteId + ".md"))
    editor.reload(); rest(editor)
    precondition(editor.doc?.missing == true && editor.stored && editor.draft == shown)
    editor.settle(keepMine: true, session: editor.opened); rest(editor)
    precondition(try! text(editor.doc!.id.path) == whole && editor.failure == nil && !editor.files.contains { $0.name == name })
}

// A deleted file without a draft leaves nothing behind.
editor.go(folder("Дом"), note("Дом/Вид.md")); rest(editor)
try disk.removeItem(at: index.appendingPathComponent(viewed + ".md"))
editor.reload(); rest(editor)
type("последний текст", editor)
precondition(editor.doc?.missing == true)
editor.settle(keepMine: false, session: editor.opened); rest(editor)
precondition(editor.doc == nil && editor.failure == nil && !editor.files.contains { $0.name == "Вид.md" })

// The file refuses to be replaced: the draft is safe, the reason stays until a save succeeds.
editor.go(folder(""), note("b.md")); rest(editor)
let beta2 = index.appendingPathComponent(editor.doc!.version!.noteId + ".md"), was = editor.draft
type(was + " и ещё", editor)
try disk.setAttributes([.immutable: true], ofItemAtPath: beta2.path)
editor.save(); rest(editor)
precondition(editor.unsaved != nil && editor.keeping == .written && editor.stored && editor.doc?.conflict == false, "\(editor.unsaved ?? "-") \(editor.keeping)")
type(was + " и ещё раз", editor)
precondition(editor.unsaved != nil)
try disk.setAttributes([.immutable: false], ofItemAtPath: beta2.path)
editor.save(); rest(editor)
precondition(editor.unsaved == nil && editor.clean, "\(editor.unsaved ?? "-")")
precondition(String(decoding: try! Data(contentsOf: beta2), as: UTF8.self) == was + " и ещё раз")
type(was, editor)
try disk.setAttributes([.immutable: true], ofItemAtPath: beta2.path)
editor.save(); rest(editor)
precondition(editor.unsaved != nil)
type(was + " и ещё раз", editor) // the text of the file again, so nothing is left to save
precondition(editor.clean && editor.unsaved == nil && editor.keeping == .settled)
try disk.setAttributes([.immutable: false], ofItemAtPath: beta2.path)

// A crash keeps the written draft, also in the middle of a save.
try crash("draft", after: 0)
editor = start()
precondition(editor.draft == "написано до сбоя" && editor.keeping == .restored)
for delay in [0, 0.002, 0.005, 0.01, 0.03] {
    type("до сохранения \(delay)", editor)
    editor.save(); rest(editor)
    try crash("save", after: delay)
    editor = start()
    precondition(editor.draft == "написано до сбоя", editor.draft)
    precondition(["написано до сбоя", "до сохранения \(delay)"].contains(String(decoding: try! Data(contentsOf: beta2), as: UTF8.self)))
}

// Quitting during a save waits for it and writes what was typed meanwhile. The main queue is not needed.
type("перед выходом", editor)
editor.save()
editor.edit("перед самым выходом", session: editor.opened)
precondition(editor.saving && editor.leave())
rest(editor)
editor = start()
precondition(editor.draft == "перед самым выходом" && editor.doc?.body == "перед выходом" && editor.keeping == .restored)

// Quitting without a written draft is refused, whatever was tried before it.
try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
editor.edit("только в окне", session: editor.opened)
precondition(!editor.leave() && editor.stuck && editor.draft == "только в окне")
editor.retryDraft(); rest(editor)
editor.settle(keepMine: true, session: editor.opened); rest(editor)
precondition(editor.stuck && editor.draft == "только в окне" && editor.unsaved != nil)
try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
editor.retryDraft(); rest(editor)
precondition(editor.keeping == .written && editor.leave())
// The text is back, but its old draft cannot be removed: it would return after a restart.
try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
editor.edit(editor.doc!.body, session: editor.opened)
spin { editor.stuck }
precondition(editor.clean && !editor.leave())
try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
editor.retryDraft(); rest(editor)
precondition(!editor.stuck && !editor.stored && editor.leave())
// A note without edits has nothing to lose, whatever happens to the disk.
try disk.setAttributes([.posixPermissions: 0], ofItemAtPath: index.path)
editor.go(folder("Дом")); rest(editor)
precondition(!editor.stuck && editor.doc?.id.path == "b.md" && !editor.message.isEmpty)
try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)

// Quitting while a conflict is being settled does not bring the draft back.
for mine in [true, false] {
    editor.go(folder(""), note("b.md")); rest(editor)
    type("спорный текст \(mine)", editor)
    try Data("чужое \(mine)".utf8).write(to: index.appendingPathComponent(editor.doc!.version!.noteId + ".md"))
    editor.reload(); rest(editor)
    precondition(editor.doc?.conflict == true)
    editor.settle(keepMine: mine, session: editor.opened)
    precondition(editor.busy && editor.leave())
    rest(editor)
    precondition(!editor.stuck && !editor.stored && editor.draft == (mine ? "спорный текст true" : "чужое false"))
}
type("дальше", editor)
editor.save(); rest(editor)

// A file dropped on a folder is asked about first. A draft keeps it where it is.
precondition(!editor.move(Exact("c.md"), to: Exact("")) && editor.move(Exact("b.md"), to: Exact("Дом")))
rest(editor)
precondition(editor.form?.path == "Дом/b.md" && editor.form?.isMove == true && editor.ready(editor.form!))
editor.form = nil
editor.go(folder(""), note("a.md")); rest(editor)
type(editor.draft + " не сохранено", editor)
editor.go(folder(""), note("b.md")); rest(editor)
precondition(editor.move(Exact("a.md"), to: Exact("Дом")))
rest(editor)
precondition(editor.form == nil && editor.doc?.id.path == "a.md" && !editor.message.isEmpty)

// A place written by an older version has no source.
let old = try JSONSerialization.jsonObject(with: JSONEncoder().encode(Place(route: .inbox, pick: .card("x")))) as! [String: Any]
let older = try JSONSerialization.data(withJSONObject: old.filter { $0.key != "source" })
precondition(try! JSONDecoder().decode(Place.self, from: older) == Place(route: .inbox, pick: .card("x")))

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

// Real keys with every system substitution switched on: the plain control changes them, the note does not.
func press(_ text: String, _ view: NSTextView) {
    window.makeFirstResponder(view)
    for sign in text {
        view.keyDown(with: NSEvent.keyEvent(with: .keyDown, location: .zero, modifierFlags: [], timestamp: ProcessInfo.processInfo.systemUptime,
            windowNumber: window.windowNumber, context: nil, characters: String(sign), charactersIgnoringModifiers: String(sign), isARepeat: false, keyCode: 0)!)
        RunLoop.main.run(until: Date().addingTimeInterval(0.01))
    }
    RunLoop.main.run(until: Date().addingTimeInterval(0.3))
}
UserDefaults.standard.register(defaults: ["NSAutomaticDashSubstitutionEnabled": true, "NSAutomaticQuoteSubstitutionEnabled": true,
    "NSAutomaticPeriodSubstitutionEnabled": true, "NSAutomaticTextReplacementEnabled": true, "NSAutomaticSpellingCorrectionEnabled": true])
let keys = "a -- b \"c\" d  e --- f "
let control = NSTextView(frame: window.contentView!.bounds)
control.isAutomaticDashSubstitutionEnabled = true
control.isAutomaticQuoteSubstitutionEnabled = true
window.contentView = control
press(keys, control)
precondition(control.string != keys, "The control must show that substitutions work here")
var note2 = ""
window.contentView = NSHostingView(rootView: PlainText(text: Binding(get: { note2 }, set: { note2 = $0 }), label: "Текст",
    page: Page(size: 15, source: false, mark: nil) { _ in }) {})
window.contentView!.layoutSubtreeIfNeeded()
RunLoop.main.run(until: Date().addingTimeInterval(0.05))
press(keys, field(window.contentView!)!)
precondition(note2 == keys, note2.debugDescription)

// A note returns to its place in the text, also when the header above it appears.
var marks: Mark?
func open(_ text: String, source: Bool) -> NSTextView {
    let page = Page(size: 15, source: source, mark: marks) { marks = $0 }
    window.contentView = NSHostingView(rootView: PlainText(text: .constant(text), label: "Текст", page: page) {})
    window.contentView!.layoutSubtreeIfNeeded()
    RunLoop.main.run(until: Date().addingTimeInterval(0.1))
    return field(window.contentView!)!
}
let long = (1...400).map { "строка \($0) 🌱\n" }.joined(), head = "---\ntitle: \"длинный\"\n---\n"
let spot = (long as NSString).range(of: "строка 200")
var shownText = open(long, source: false)
shownText.setSelectedRange(spot)
shownText.scrollRangeToVisible(spot)
let seen = shownText.visibleRect.minY
precondition(seen > 0 && marks?.length == spot.length)
let seenMark = marks
shownText = open(head + long, source: true)
precondition((shownText.string as NSString).substring(with: shownText.selectedRange()) == "строка 200")
precondition(shownText.visibleRect.intersects(shownText.layoutManager!.boundingRect(forGlyphRange: shownText.selectedRange(), in: shownText.textContainer!)))
marks = Mark(start: long.utf16.count)
precondition(open(head + long, source: true).visibleRect.minY == 0) // the beginning stays the beginning
marks = seenMark
shownText = open(long, source: false)
precondition(shownText.selectedRange() == spot && abs(shownText.visibleRect.minY - seen) < 40, "\(shownText.visibleRect.minY) \(seen)")

// The switch above the card is clicked while a menu of the card has the keyboard. The window must live through it.
func all<T: NSView>(_ type: T.Type, in view: NSView) -> [T] { (view as? T).map { [$0] } ?? view.subviews.flatMap { all(type, in: $0) } }
let watchdog = DispatchWorkItem { fatalError("The window has frozen") }
DispatchQueue.global().asyncAfter(deadline: .now() + 20, execute: watchdog)
editor = start()
editor.select(.sample); rest(editor)
editor.go(.project(Exact(editor.board!.projects.first!)), .card(editor.board!.openTasks.first!.change.expected.noteId)); rest(editor)
let host = NSHostingController(rootView: Shell(editor: editor))
host.sceneBridgingOptions = .all
let stage = NSWindow(contentViewController: host)
stage.setContentSize(NSSize(width: 1180, height: 740))
stage.makeKeyAndOrderFront(nil)
func flip(to index: Int) {
    var control: NSSegmentedControl?
    spin {
        control = all(NSSegmentedControl.self, in: stage.contentView!.superview!).first { $0.segmentCount == 2 && $0.label(forSegment: 1) == "Исходник" }
        return control?.isEnabled == true
    }
    control!.selectedSegment = index
    control!.sendAction(control!.action, to: control!.target)
    spin { editor.idle && editor.place?.source == (index == 1) }
}
for index in 0..<4 {
    spin { all(PopUp.Button.self, in: stage.contentView!).count > 1 && all(PopUp.Button.self, in: stage.contentView!).allSatisfy(\.isEnabled) }
    let menu = all(PopUp.Button.self, in: stage.contentView!)[index % 2]
    precondition(stage.makeFirstResponder(menu) && stage.firstResponder === menu)
    flip(to: 1)
    precondition(editor.doc != nil)
    flip(to: 0)
}

// A command disables the menus for a moment. The keyboard must come back to the same menu, not go to the sidebar.
for index in 0..<2 {
    let menus = { all(PopUp.Button.self, in: stage.contentView!) }
    spin { menus().count > 1 && menus().allSatisfy(\.isEnabled) }
    let menu = menus()[index]
    precondition(stage.makeFirstResponder(menu))
    var off = false
    let task = editor.task!
    if index == 0 { editor.set(task, status: task.status == .active ? .blocked : .active) }
    else { editor.set(task, priority: task.priority == .medium ? .low : .medium) }
    spin {
        if !menu.isEnabled {
            off = true
            precondition(stage.firstResponder === stage, "The keyboard has gone to another control")
        }
        return editor.idle && off && menu.isEnabled
    }
    precondition(stage.firstResponder === menu, "The keyboard has left the card")
}
stage.orderOut(nil)

// The same without SwiftUI: AppKit offers the keyboard of a disabled control to the next one, which must not get it.
let menu = PopUp.Button(frame: NSRect(x: 0, y: 40, width: 100, height: 24), pullsDown: false)
let neighbour = PopUp.Button(frame: NSRect(x: 0, y: 0, width: 100, height: 24), pullsDown: false)
let desk = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 200, height: 100), styleMask: .titled, backing: .buffered, defer: false)
desk.autorecalculatesKeyViewLoop = false
for view in [menu, neighbour] { desk.contentView!.addSubview(view) }
(menu.nextKeyView, neighbour.nextKeyView) = (neighbour, menu)
precondition(desk.makeFirstResponder(menu))
menu.isEnabled = false
spin { !menu.isEnabled }
precondition(desk.firstResponder === desk, "The keyboard has gone to the next control")
menu.isEnabled = true
spin { menu.isEnabled }
precondition(desk.firstResponder === menu)
watchdog.cancel()

// VoiceOver hears every result once, and a step after fast arrows waits for the newest row.
var heard: [String] = []
editor.speaks = { heard.append($0) }
editor.go(folder("Нет такой папки")); rest(editor)
precondition(!editor.message.isEmpty && heard == [editor.message])
heard = []
editor.select(.folder(source)); rest(editor)
editor.go(folder("")); rest(editor)
let items = editor.files.map { $0.directory ? Pick.folder(Exact($0.name)) : note($0.name) }
precondition(items.count > 2)
var entered: Pick?
editor.go(folder(""), items[0])
editor.go(folder(""), items[1])
editor.go(folder(""), items[2])
editor.afterwards { entered = editor.place?.pick }
precondition(entered == nil)
rest(editor); spin { entered != nil }
precondition(entered == items[2])

// Deletion. A vault of its own in a folder: every file is in sight.
editor.speaks = { _ in }
let bed = home.appendingPathComponent("Грядка")
editor.select(.create(bed, copy: false)); rest(editor)
let bedID = editor.vault!
func visible() -> Set<String> { Set(try! disk.contentsOfDirectory(atPath: bed.path).filter { !$0.hasPrefix(".") }) }
fill(.project) { $0.title = "Сад" }
fill(.project) { $0.title = "Дом" }
for title in ["Раз", "Два"] { fill(.task) { ($0.title, $0.project, $0.priority) = (title, Exact("Сад"), .medium) } }
fill(.note) { $0.custom = "Заметка" }
type("нужный текст", editor)
precondition(editor.deletable == nil, "Unsaved text must stop a deletion")
editor.askDelete(editor.doc!.version); rest(editor)
editor.delete(); rest(editor)
precondition(visible().contains("Заметка.md") && editor.draft == "нужный текст" && !editor.message.isEmpty)
editor.removing = nil
editor.save(); rest(editor)

// The open note goes to the trash and comes back with its text.
editor.askDelete(editor.deletable); rest(editor)
precondition(editor.removing?.title == "Заметка.md" && editor.removing?.impact == nil && editor.asking)
editor.delete(); rest(editor)
precondition(editor.doc == nil && editor.place == Place(route: folder("")) && editor.message.contains("корзин"), editor.message)
precondition(!visible().contains("Заметка.md") && !editor.files.contains { $0.name == "Заметка.md" })
editor.go(.trash); rest(editor)
precondition(editor.trash?.count == 1 && editor.place == Place(route: .trash))
editor.go(.trash, .card(editor.trash![0].version.noteId)); rest(editor)
precondition(editor.deletable == nil && editor.doc == nil && editor.task == nil)
editor.restore(editor.trash![0]); rest(editor)
precondition(editor.trash?.isEmpty == true && editor.place == Place(route: .trash), editor.message)
precondition(try! String(contentsOf: bed.appendingPathComponent("Заметка.md"), encoding: .utf8) == "нужный текст")

// A task leaves its neighbour selected.
editor.go(.project(Exact("Сад"))); rest(editor)
let pair = editor.board!.openTasks.map(\.change.expected.noteId)
precondition(pair.count == 2)
editor.go(.project(Exact("Сад")), .card(pair[0])); rest(editor)
editor.askDelete(editor.deletable); rest(editor)
precondition(editor.removing != nil && editor.removing?.impact == nil)
editor.delete(); rest(editor)
precondition(editor.place?.pick == .card(pair[1]) && editor.board!.openTasks.count == 1)

// A stale question changes nothing.
let outdated = editor.deletable!
editor.toggle(editor.task!); rest(editor)
editor.askDelete(outdated); rest(editor)
precondition(editor.removing == nil && !editor.message.isEmpty)
editor.toggle(editor.task!); rest(editor)

// The project takes no cards along. They stay, or move first.
let standing = visible()
editor.askDelete(editor.description(Exact("Сад"))); rest(editor)
precondition(editor.removing?.impact?.tasks == 1 && editor.removing?.impact?.targets.compactMap(\.project) == ["Дом"])
editor.delete(); rest(editor)
precondition(visible() == standing.subtracting(["Сад.md"]) && editor.place?.route == .project(Exact("Сад")))
precondition(editor.description(Exact("Сад")) == nil && editor.board!.openTasks.count == 1)
editor.go(.trash); rest(editor)
let described = editor.trash!.first { $0.project == "Сад" }!
editor.restore(described); rest(editor)
precondition(visible() == standing)
editor.go(.project(Exact("Сад"))); rest(editor)
editor.askDelete(editor.description(Exact("Сад"))); rest(editor)
editor.delete(moving: editor.removing!.impact!.targets[0]); rest(editor)
precondition(editor.place?.route == .project(Exact("Дом")) && editor.board!.projects == ["Дом"] && editor.board!.openTasks.count == 1, editor.message)

// Purging takes one entry and leaves the rest.
editor.go(.trash); rest(editor)
precondition(editor.trash?.count == 2)
editor.purge(editor.trash![0]); rest(editor)
precondition(editor.trash?.count == 1 && visible().count == 3)

// A vault in a folder is only disconnected. Its draft waits on this Mac.
editor.go(folder(""), note("Заметка.md")); rest(editor)
type("нужный текст и черновик", editor)
let all = try disk.subpathsOfDirectory(atPath: bed.path).sorted()
let others = editor.ids.filter { $0 != bedID }
precondition(!others.isEmpty)
editor.askVaultRemoval(bedID); rest(editor)
let question = editor.loss!
precondition(question.link != nil && question.open && question.drafts == 1 && question.contents == nil)
editor.removeVault(question); rest(editor)
precondition(editor.store == nil && editor.vault == nil && editor.ids == others && editor.parted)
precondition(try! disk.subpathsOfDirectory(atPath: bed.path).sorted() == all)
editor = start()
precondition(editor.store == nil && editor.ids == others)
editor.select(.open(bed)); rest(editor)
editor.go(folder(""), note("Заметка.md")); rest(editor)
precondition(editor.vault == bedID && editor.draft == "нужный текст и черновик")

// A private vault is erased, although another one is open. The rest is untouched.
let victim = others.first { editor.links[$0] == nil }!
let place2 = app.appendingPathComponent("Working/" + victim)
precondition(disk.fileExists(atPath: place2.path))
editor.askVaultRemoval(victim); rest(editor)
precondition(editor.loss?.link == nil && editor.loss?.open == false && (editor.loss?.contents?.notes ?? 0) > 0)
editor.removeVault(editor.loss!); rest(editor)
precondition(!disk.fileExists(atPath: place2.path) && !editor.ids.contains(victim) && editor.vault == bedID)
precondition(editor.draft == "нужный текст и черновик" && (try! disk.subpathsOfDirectory(atPath: bed.path).sorted()) == all)
precondition(files.keys.allSatisfy { disk.fileExists(atPath: source.appendingPathComponent($0).path) }, "The imported folder is not ours")
precondition(editor.ids == editor.ids.filter { $0 != victim } && editor.message == "Хранилище удалено")

// The same for the open one. A thought that was not sent takes the user's word.
editor.select(.sample); rest(editor)
let last = editor.vault!
editor.thought = "не отправлено"
editor.askVaultRemoval(last); rest(editor)
editor.discards = { false }
editor.removeVault(editor.loss!); rest(editor)
precondition(editor.vault == last && editor.thought == "не отправлено")
editor.discards = { true }
editor.askVaultRemoval(last); rest(editor)
editor.removeVault(editor.loss!); rest(editor)
precondition(editor.vault == nil && editor.thought.isEmpty && !editor.ids.contains(last))
precondition(!disk.fileExists(atPath: app.appendingPathComponent("Working/" + last).path))

print("Editor OK")
