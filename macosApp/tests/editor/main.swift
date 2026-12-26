import SwiftUI
import VaultCore

// The window model on the real core. build.sh gives this process its own home and bundle ID.
let disk = FileManager.default
// Foundation can spell the same temporary directory as either /var or /private/var.
let home = URL(fileURLWithPath: ProcessInfo.processInfo.environment["CFFIXED_USER_HOME"]!).resolvingSymlinksInPath()
let support = try disk.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
precondition(support.resolvingSymlinksInPath().path.hasPrefix(home.path + "/"), "Tests must not touch the real home")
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
@MainActor func rest(_ editor: Editor) {
    spin { !editor.busy && editor.writer.keeping != .writing }
    RunLoop.main.run(until: Date().addingTimeInterval(0.02))
    spin { editor.writer.resting }
}
@MainActor func start() -> Editor {
    let editor = Editor()
    rest(editor)
    return editor
}
func note(_ path: String) -> Pick { .note(Exact(path)) }
func folder(_ path: String) -> Route { .folder(Exact(path)) }
@MainActor func type(_ text: String, _ editor: Editor) {
    editor.notes.edit(text, session: editor.notes.opened)
    rest(editor)
}
/// The stored copy of a note, found by its text.
@MainActor func stored(_ text: String, _ vault: String) throws -> URL {
    let root = app.appendingPathComponent("Working/" + vault)
    return try disk.contentsOfDirectory(at: root, includingPropertiesForKeys: nil).first {
        !VaultFolder.shared.registry(name: $0.lastPathComponent) && $0.lastPathComponent != VaultFolder.shared.COPY
            && (try? String(contentsOf: $0, encoding: .utf8))?.contains(text) == true
    }!
}

// The part of a crash: another process types into the chosen vault until it is killed.
if let mode = CommandLine.arguments.dropFirst().first {
    let editor = start()
    editor.notes.edit("написано до сбоя", session: editor.notes.opened)
    spin { editor.writer.keeping == .written }
    if mode == "save" {
        editor.notes.save()
        editor.notes.edit("написано до сбоя", session: editor.notes.opened)
    }
    FileHandle.standardOutput.write(Data("ready\n".utf8))
    while true { RunLoop.main.run(until: Date().addingTimeInterval(0.005)) }
}
func crash(_ mode: String, after delay: TimeInterval) throws {
    let child = Process()
    let pipe = Pipe()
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

// The queue keeps the same promises as on Android, whatever comes between it and the main thread.
try WriterContract.shared.verify { Bench() }

// Nothing is chosen on the first launch.
var editor = start()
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
@MainActor func fill(_ kind: Form.Kind, _ change: (inout Form) -> Void) {
    editor.forms.propose(kind)
    spin { editor.forms.form != nil && !editor.busy }
    var form = editor.forms.form!
    change(&form)
    editor.forms.submit(form)
    rest(editor)
    precondition(editor.forms.form == nil, editor.forms.refused ?? "")
}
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
    editor.session.store == nil && editor.vaults.ids == [own] && editor.writer.message.contains("No Axonory vault"), editor.writer.message)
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

// A thought typed while an import runs belongs to the user.
editor.vaults.select(.folder(source))
editor.inbox.thought = "важная мысль"
rest(editor)
precondition(editor.inbox.thought == "важная мысль" && editor.session.place == Place(route: .inbox))
editor.inbox.thought = ""
let first = editor.session.vault!

// Only the newest of several quick choices is carried out, the current row included.
editor.navigator.go(folder(""), note("a.md"))
rest(editor)
editor.navigator.go(folder(""), note("b.md"))
editor.navigator.go(folder(""), note("c.md"))
editor.navigator.go(folder(""), note("a.md"))
rest(editor)
precondition(editor.session.place?.pick == note("a.md") && editor.writer.doc?.id.path == "a.md")

// A draft survives navigation and a restart, together with the place.
type("альфа и черновик", editor)
precondition(editor.writer.keeping == .written && editor.writer.stored)
editor.navigator.go(folder("Дом/Глубже"), note("Дом/Глубже/d.md"))
rest(editor)
precondition(editor.session.expanded.contains(Exact("Дом")) && editor.writer.doc?.id.path == "Дом/Глубже/d.md")
editor.navigator.go(folder(""), note("a.md"))
rest(editor)
precondition(editor.writer.draft == "альфа и черновик")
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
let index = app.appendingPathComponent("Working/" + first)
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
    editor.session.place == Place(route: folder("")) && editor.writer.doc == nil && editor.writer.clean && !editor.session.files.isEmpty)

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
let second = editor.session.vault!
precondition(editor.forms.form == nil && second != first && editor.vaults.ids.count == 2 && editor.session.place == Place(route: .inbox))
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

// A thought is stored byte by byte. The open note keeps its text view and its unsaved text.
editor.navigator.go(folder(""), note("b.md"))
rest(editor)
type("бета и правка", editor)
let session = editor.notes.opened
let thought = "  Йод и и\u{306}од 🌱👩‍👩‍👧\r\n---\n\"кавычки\" -- и [[Тропа]]\n\n"
let header = "---\ntype: note\nstatus: inbox\n---\n"
editor.inbox.composing = true
editor.inbox.thought = thought
editor.inbox.capture()
editor.notes.edit("бета и новая правка", session: session)
rest(editor)
precondition(editor.inbox.thought.isEmpty && !editor.inbox.composing && editor.inbox.refusal == nil)
let written = try Data(contentsOf: stored("[[Тропа]]", first))
precondition(written == Data((header + thought).utf8))
precondition(editor.notes.opened == session && editor.writer.draft == "бета и новая правка" && editor.writer.keeping == .written)
precondition(editor.session.files.contains { $0.name.hasPrefix("Inbox-") } && editor.session.board?.inbox.count == 1)
editor.notes.save()
rest(editor)

// A refused capture keeps the text, and the repeated one leaves a single record.
try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
editor.inbox.thought = "вторая"
editor.inbox.capture()
editor.inbox.composing = false  // Esc while it is being sent
rest(editor)
precondition(editor.inbox.thought == "вторая" && editor.inbox.composing && editor.inbox.repeating)
precondition(editor.inbox.refusal?.path == nil && editor.inbox.refusal?.present == false)
try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
editor.inbox.capture()
rest(editor)
precondition(editor.inbox.thought.isEmpty && !editor.inbox.composing && editor.inbox.refusal == nil)
precondition(editor.session.board?.inbox.filter { $0.text == "вторая" }.count == 1)

// A note changed outside is found on the way back to the app. It stops the capture and is named.
let beta = try stored("бета и новая правка", first)
let kept = try Data(contentsOf: beta)
try Data("чужая".utf8).write(to: beta)
editor.navigator.look()
rest(editor)
precondition(editor.session.failure?.path == "b.md" && editor.session.board == nil)
editor.inbox.thought = "третья"
editor.inbox.capture()
rest(editor)
precondition(editor.inbox.thought == "третья" && editor.inbox.refusal?.path == "b.md" && editor.session.failure?.path == "b.md")
try kept.write(to: beta)
editor.inbox.capture()
rest(editor)
precondition(editor.inbox.thought.isEmpty && editor.session.board?.inbox.count == 3 && editor.session.failure == nil)

// Hiding the panel keeps the text. Losing it takes the user's word.
editor.inbox.composing = true
editor.inbox.thought = "не отправлено"
editor.inbox.composing = false
var asked = 0
editor.inbox.discards = {
    asked += 1
    return false
}
editor.vaults.select(.working(second))
rest(editor)
precondition(asked == 1 && editor.session.vault == first && editor.inbox.thought == "не отправлено" && editor.inbox.composing)
precondition(!editor.inbox.leavesThought())
editor.inbox.discards = { true }
precondition(editor.inbox.leavesThought())
editor.trash.ask(editor.projects.description(Exact("Двор")))
rest(editor)
precondition(editor.trash.state.removing != nil && editor.asking)
editor.vaults.select(.working(second))
rest(editor)
precondition(editor.session.vault == second && editor.inbox.thought.isEmpty && !editor.inbox.composing)
precondition(!editor.asking)  // the question was about a note of the first vault
editor.vaults.select(.working(first))
rest(editor)

// Three thoughts in a row. The form moves on by itself and remembers the project.
@MainActor func rows() -> [String] { editor.session.board!.inbox.map(\.expected.noteId) }
let queue = rows()
editor.navigator.go(.inbox, .card(queue[0]))
rest(editor)
precondition(
    editor.projects.receivers == [Exact("Двор"), Exact("Огород")] || editor.projects.receivers == [Exact("Огород"), Exact("Двор")])
precondition(editor.inbox.review(queue[0]).project == nil && editor.inbox.command(for: queue[0]) == nil)
let texts = Dictionary(uniqueKeysWithValues: editor.session.board!.inbox.map { ($0.expected.noteId, $0.text) })
editor.inbox.triage(queue[0])
rest(editor)
precondition(rows() == queue)
editor.inbox.reviews[queue[0]] = Review(project: Exact("Огород"), title: "Первая задача ", priority: .high)
editor.inbox.reviews[queue[1]] = Review(kind: .note, project: Exact("Огород"), title: "Заметка", priority: .low)
editor.inbox.triage(queue[0])
rest(editor)
precondition(rows() == Array(queue[1...]) && editor.session.place?.pick == .card(queue[1]) && editor.session.wanted == .detail)
precondition(
    editor.session.moved?.id == queue[0] && editor.session.moved?.project == Exact("Огород") && editor.session.moved?.task == true
        && editor.inbox.reviews[queue[0]] == nil)
let task = editor.session.board!.note(id: queue[0])!
precondition(task.type == "task" && task.title == "Первая задача" && task.priority == .high && task.project == "Огород")
precondition(task.path == "Огород — Первая задача.md" && task.version.noteId == queue[0])

// The record changed after it was shown: nothing is written, the fields stay, the next attempt works.
let core = (editor.session.store as! WorkingBrowser).vault
let row = editor.session.board!.inbox[0].expected
_ = try core.rename(version: row, path: "Дом/мысль.md").checked()
editor.inbox.triage(queue[1])
rest(editor)
precondition(editor.session.trouble?.id == queue[1] && editor.session.place?.pick == .card(queue[1]))
precondition(editor.inbox.review(queue[1]).title == "Заметка" && rows().contains(queue[1]))
editor.inbox.triage(queue[1])
rest(editor)
let filed = editor.session.board!.note(id: queue[1])!
precondition(editor.session.trouble == nil && filed.type == "note" && filed.priority == nil && filed.path == "Дом/мысль.md")

// An unsaved draft of the record stops the command. The keyboard stays with the kept fields.
editor.inbox.reviews[queue[2]] = Review(project: Exact("Двор"), title: "С черновиком")
editor.navigator.reveal(queue[2])
rest(editor)
let original = editor.writer.draft
type(original + "правка", editor)
editor.navigator.go(.inbox, .card(queue[2]))
rest(editor)
editor.navigator.focused()
editor.inbox.triage(queue[2])
rest(editor)
precondition(
    editor.session.trouble?.id == queue[2] && editor.session.wanted == .detail && editor.inbox.review(queue[2]).title == "С черновиком")
editor.navigator.reveal(queue[2])
rest(editor)
precondition(editor.writer.draft == original + "правка")
// Text put back while a thought is being sent does not leave the old draft behind.
editor.inbox.thought = "четвёртая"
editor.inbox.capture()
editor.notes.edit(original, session: editor.notes.opened)
rest(editor)
precondition(editor.writer.clean && editor.writer.doc?.hasDraft == false && editor.inbox.thought.isEmpty)
editor.navigator.go(.inbox)
rest(editor)

// A record filed behind the window's back is reported as gone, not as a wrong title.
let fourth = editor.session.board!.inbox.first { $0.text == "четвёртая" }!.expected
editor.navigator.go(.inbox, .card(fourth.noteId))
rest(editor)
editor.inbox.reviews[fourth.noteId] = Review(project: Exact("Двор"), title: "Дважды")
let aside = editor.inbox.command(for: fourth.noteId)!
precondition(Stranger(store: core.store).run(command: aside).message.isEmpty)
editor.inbox.triage(fourth.noteId)
rest(editor)
precondition(editor.session.place == Place(route: .inbox) && editor.session.trouble == nil && editor.inbox.reviews[fourth.noteId] == nil)
precondition(editor.writer.message.hasPrefix("Entry is no longer"))
editor.navigator.go(.inbox, .card(queue[2]))
rest(editor)
editor.inbox.reviews[queue[2]] = nil

// A refused write keeps the fields as well.
precondition(editor.session.place?.pick == .card(queue[2]) && editor.inbox.review(queue[2]).project == Exact("Огород"))
// The file name follows the title until the user types another one. A taken or impossible name stops the form.
editor.inbox.reviews[queue[2]] = Review(project: Exact("Двор"), title: "Последняя")
let final = editor.session.board!.inbox.first { $0.expected.noteId == queue[2] }!
precondition(editor.inbox.name(for: final) == "Двор — Последняя.md" && editor.inbox.command(for: queue[2])?.path == "Двор — Последняя.md")
for bad in ["огород — первая задача", "а/б"] {
    editor.inbox.reviews[queue[2]]!.name = bad
    precondition(editor.inbox.nameProblem(for: final) != nil && editor.inbox.command(for: queue[2]) == nil)
}
editor.inbox.reviews[queue[2]]!.name = "Совсем последняя"
try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
editor.inbox.triage(queue[2])
rest(editor)
try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
precondition(rows() == [queue[2]] && editor.inbox.review(queue[2]).title == "Последняя")
editor.navigator.focused()
editor.inbox.triage(queue[2])
rest(editor)
precondition(rows().isEmpty && editor.session.place == Place(route: .inbox) && editor.session.wanted == .list)
precondition(editor.session.board!.note(id: queue[2])!.path == "Совсем последняя.md")
for id in queue {
    let file = try String(contentsOf: index.appendingPathComponent(id + ".md"), encoding: .utf8)
    precondition(file.utf8.count > texts[id]!.utf8.count && Array(file.utf8.suffix(texts[id]!.utf8.count)) == Array(texts[id]!.utf8))
}

// A technical name is replaced only when the user agrees. The list shows words in any case.
let nameless = "Inbox-" + UUID().uuidString.lowercased() + ".md"
let origin = try core.create(path: nameless, text: "\n## Старая мысль\nтекст").checked().document!.version!.noteId
editor.navigator.go(.folder(Exact("")))
rest(editor)
precondition(editor.session.files.first { $0.name == nameless }?.heading == "Старая мысль")
editor.navigator.go(.folder(Exact("")), .note(Exact(nameless)))
rest(editor)
editor.forms.move()
rest(editor)
precondition(
    editor.forms.form?.path == "Старая мысль.md" && editor.forms.ready(editor.forms.form!) && editor.writer.doc?.id.path == nameless)
editor.forms.submit(editor.forms.form!)
rest(editor)
precondition(
    editor.writer.doc?.id.path == "Старая мысль.md" && editor.writer.doc?.version?.noteId == origin
        && editor.writer.draft == "\n## Старая мысль\nтекст")
editor.forms.move()
rest(editor)
precondition(editor.forms.form?.path == "Старая мысль.md" && !editor.forms.ready(editor.forms.form!))
editor.forms.form = nil
editor.navigator.go(.inbox)
rest(editor)

// Every property command changes its own value and not one byte more.
let garden = Exact("Огород")
let yard = Exact("Двор")
let plain =
    "---\r\n# комментарий\r\ntype: task\r\ntitle: \"Полить\"\r\nproject: Огород   # куда\r\nstatus: open\r\npriority: P3\r\ntags: [а, б]\r\n---\r\n# Полить\r\n\r\n  Текст 🌱  \r\n"
_ = try core.create(path: "Дом/Полить.md", text: plain).checked()
_ = try core.create(path: "Дом/Вторая.md", text: "---\ntype: task\nproject: Огород\nstatus: open\n---\nвторая\n").checked()
editor.navigator.reload()
rest(editor)
editor.navigator.go(.project(garden))
rest(editor)
@MainActor func find(_ path: String) -> KnowledgeNote {
    (editor.session.board!.openTasks + editor.session.board!.doneTasks).compactMap {
        editor.session.board!.note(id: $0.change.expected.noteId)
    }.first { $0.path == path }!
}
let water = find("Дом/Полить.md").version.noteId
func bytes() throws -> String { String(decoding: try Data(contentsOf: index.appendingPathComponent(water + ".md")), as: UTF8.self) }
editor.navigator.go(.project(garden), .card(water))
rest(editor)
precondition(editor.session.details?.text == "Текст 🌱" && editor.session.details?.obstacle == nil)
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
precondition(editor.session.place?.route == .project(garden) && editor.session.moved?.id == water && editor.session.moved?.project == yard)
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
let alone = find("Дом/Последняя.md").version.noteId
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

// A draft holds the properties of its task and nothing else.
editor.navigator.reveal(water)
rest(editor)
type(editor.writer.draft + "черновик", editor)
editor.navigator.go(.project(yard), .card(water))
rest(editor)
precondition(editor.session.details?.obstacle == .draft)
editor.projects.toggle(editor.projects.task!)
rest(editor)
precondition(editor.session.trouble?.id == water && editor.projects.task?.status == .open && (try! bytes()) == expected)
editor.navigator.reveal(water)
rest(editor)
precondition(editor.writer.draft.hasSuffix("черновик"))
type(editor.writer.doc!.body, editor)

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
precondition(editor.projects.task?.path == "Дом/Глубже/Двор — Проверить - фонарь.md" && editor.projects.task?.title == "Проверить / фонарь")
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

// A form over a changed note: a refusal keeps the editor as it is, a new note keeps the draft.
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
    editor.forms.form != nil && editor.forms.refused != nil && editor.notes.opened == under && editor.writer.draft == "правка под листом")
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
precondition(editor.writer.draft == "правка под листом")
type(editor.writer.doc!.body, editor)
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

// Properties of the open file are read by the core. The whole file keeps them as text.
editor.navigator.go(folder("Дом"), note("Дом/Полить.md"))
rest(editor)
precondition(editor.writer.header?.properties.count == 6 && editor.writer.header?.priority == .low && editor.writer.doc?.source == false)
editor.notes.toggleSource()
rest(editor)
precondition(editor.writer.doc?.source == true && editor.writer.draft.hasPrefix("---\n# комментарий") && editor.session.wanted == .detail)
editor.notes.toggleSource()
rest(editor)
precondition(editor.writer.doc?.source == false)

// A card and its file are two views of one row. The place survives a restart.
@MainActor func text(_ path: String) throws -> String {  // the committed file, found in the vault by the core
    let id = (try core.read(path: path).checked().document!.version!).noteId
    return String(decoding: try Data(contentsOf: index.appendingPathComponent(id + ".md")), as: UTF8.self)
}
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
precondition(editor.projects.locks(editor.projects.task!) && !editor.session.settledNote)
editor = start()
precondition(editor.session.place == Place(route: .project(yard), pick: .card(viewed), source: true) && editor.writer.keeping == .restored)
precondition(editor.writer.draft == "текст задачи и правка" && editor.writer.message.isEmpty)
editor.navigator.flip()
rest(editor)
precondition(editor.writer.doc == nil && editor.session.details?.obstacle == .draft && editor.projects.locks(editor.projects.task!))
editor.navigator.flip()
rest(editor)
editor.notes.save()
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
try Data("---\ntype: task\nproject: Огород\nstatus: open\n---\nчужой текст".utf8).write(to: index.appendingPathComponent(viewed + ".md"))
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
    editor.writer.draft == "лишний текст" && editor.writer.doc?.conflict == true && editor.notes.opened == kept2 && editor.writer.stored)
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
    precondition(["написано до сбоя", "до сохранения \(delay)"].contains(String(decoding: try! Data(contentsOf: beta2), as: UTF8.self)))
}

// Quitting during a save waits for it and writes what was typed meanwhile. The main queue is not needed.
type("перед выходом", editor)
editor.notes.save()
editor.notes.edit("перед самым выходом", session: editor.notes.opened)
precondition(editor.writer.saving && editor.writer.leave())
rest(editor)
editor = start()
precondition(
    editor.writer.draft == "перед самым выходом" && editor.writer.doc?.body == "перед выходом" && editor.writer.keeping == .restored)

// Quitting without a written draft is refused, whatever was tried before it.
try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
editor.notes.edit("только в окне", session: editor.notes.opened)
precondition(!editor.writer.leave() && editor.writer.stuck && editor.writer.draft == "только в окне")
editor.notes.retryDraft()
rest(editor)
editor.notes.settle(keepMine: true, session: editor.notes.opened)
rest(editor)
precondition(editor.writer.stuck && editor.writer.draft == "только в окне" && editor.writer.unsaved != nil)
try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
editor.notes.retryDraft()
rest(editor)
precondition(editor.writer.keeping == .written && editor.writer.leave())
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
editor.navigator.go(folder(""), note("a.md"))
rest(editor)
type(editor.writer.draft + " не сохранено", editor)
editor.navigator.go(folder(""), note("b.md"))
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

// The text view gives back exactly what was typed or pasted, unfinished input included.
_ = NSApplication.shared
var typed = ""
let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 300, height: 200), styleMask: [], backing: .buffered, defer: true)
window.contentView = NSHostingView(rootView: PlainText(text: Binding(get: { typed }, set: { typed = $0 }), label: "Мысль") {})
window.contentView!.layoutSubtreeIfNeeded()
@MainActor func field(_ view: NSView) -> NSTextView? { view as? NSTextView ?? view.subviews.lazy.compactMap(field).first }
let view = field(window.contentView!)!
let anywhere = NSRange(location: NSNotFound, length: 0)
view.insertText("--- \"и\u{306}\" 🌱\r\n", replacementRange: anywhere)
precondition(typed.utf8.elementsEqual("--- \"и\u{306}\" 🌱\r\n".utf8))
view.setMarkedText("nihao", selectedRange: NSRange(location: 5, length: 0), replacementRange: anywhere)
view.unmarkText()
precondition(typed.hasSuffix("nihao"))

// Real keys with every system substitution switched on: the plain control changes them, the note does not.
@MainActor func press(_ text: String, _ view: NSTextView) {
    window.makeFirstResponder(view)
    for sign in text {
        view.keyDown(
            with: NSEvent.keyEvent(
                with: .keyDown, location: .zero, modifierFlags: [], timestamp: ProcessInfo.processInfo.systemUptime,
                windowNumber: window.windowNumber, context: nil, characters: String(sign), charactersIgnoringModifiers: String(sign),
                isARepeat: false, keyCode: 0)!)
        RunLoop.main.run(until: Date().addingTimeInterval(0.01))
    }
    RunLoop.main.run(until: Date().addingTimeInterval(0.3))
}
UserDefaults.standard.register(defaults: [
    "NSAutomaticDashSubstitutionEnabled": true, "NSAutomaticQuoteSubstitutionEnabled": true,
    "NSAutomaticPeriodSubstitutionEnabled": true, "NSAutomaticTextReplacementEnabled": true, "NSAutomaticSpellingCorrectionEnabled": true,
])
let keys = "a -- b \"c\" d  e --- f "
let control = NSTextView(frame: window.contentView!.bounds)
control.isAutomaticDashSubstitutionEnabled = true
control.isAutomaticQuoteSubstitutionEnabled = true
window.contentView = control
press(keys, control)
precondition(control.string != keys, "The control must show that substitutions work here")
var note2 = ""
window.contentView = NSHostingView(
    rootView: PlainText(
        text: Binding(get: { note2 }, set: { note2 = $0 }), label: "Текст",
        page: Page(size: 15, source: false, mark: nil) { _ in }
    ) {})
window.contentView!.layoutSubtreeIfNeeded()
RunLoop.main.run(until: Date().addingTimeInterval(0.05))
press(keys, field(window.contentView!)!)
precondition(note2 == keys, note2.debugDescription)

// A note returns to its place in the text, also when the header above it appears.
var marks: Mark?
@MainActor func open(_ text: String, source: Bool) -> NSTextView {
    let page = Page(size: 15, source: source, mark: marks) { marks = $0 }
    window.contentView = NSHostingView(rootView: PlainText(text: .constant(text), label: "Текст", page: page) {})
    window.contentView!.layoutSubtreeIfNeeded()
    RunLoop.main.run(until: Date().addingTimeInterval(0.1))
    return field(window.contentView!)!
}
let long = (1...400).map { "строка \($0) 🌱\n" }.joined()
let head = "---\ntitle: \"длинный\"\n---\n"
let spot = (long as NSString).range(of: "строка 200")
var shownText = open(long, source: false)
shownText.setSelectedRange(spot)
shownText.scrollRangeToVisible(spot)
let seen = shownText.visibleRect.minY
precondition(seen > 0 && marks?.length == spot.length)
let seenMark = marks
shownText = open(head + long, source: true)
precondition((shownText.string as NSString).substring(with: shownText.selectedRange()) == "строка 200")
precondition(
    shownText.visibleRect.intersects(
        shownText.layoutManager!.boundingRect(forGlyphRange: shownText.selectedRange(), in: shownText.textContainer!)))
marks = Mark(start: long.utf16.count)
precondition(open(head + long, source: true).visibleRect.minY == 0)  // the beginning stays the beginning
marks = seenMark
shownText = open(long, source: false)
precondition(shownText.selectedRange() == spot && abs(shownText.visibleRect.minY - seen) < 40, "\(shownText.visibleRect.minY) \(seen)")

// The switch above the card is clicked while a menu of the card has the keyboard. The window must live through it.
@MainActor func all<T: NSView>(_ type: T.Type, in view: NSView) -> [T] {
    (view as? T).map { [$0] } ?? view.subviews.flatMap { all(type, in: $0) }
}
let watchdog = DispatchWorkItem { fatalError("The window has frozen") }
DispatchQueue.global().asyncAfter(deadline: .now() + 20, execute: watchdog)
editor = start()
editor.vaults.select(.sample)
rest(editor)
editor.navigator.go(
    .project(Exact(editor.session.board!.projects.first!)), .card(editor.session.board!.openTasks.first!.change.expected.noteId))
rest(editor)
let host = NSHostingController(rootView: Shell(editor: editor))
host.sceneBridgingOptions = .all
let stage = NSWindow(contentViewController: host)
stage.setContentSize(NSSize(width: 1180, height: 740))
stage.makeKeyAndOrderFront(nil)
@MainActor func flip(to index: Int) {
    var control: NSSegmentedControl?
    spin {
        control = all(NSSegmentedControl.self, in: stage.contentView!.superview!).first {
            $0.segmentCount == 2 && $0.label(forSegment: 1) == "Source"
        }
        return control?.isEnabled == true
    }
    control!.selectedSegment = index
    control!.sendAction(control!.action, to: control!.target)
    spin { editor.writer.idle && editor.session.place?.source == (index == 1) }
}
for index in 0..<4 {
    spin {
        all(PopUp.Button.self, in: stage.contentView!).count > 1 && all(PopUp.Button.self, in: stage.contentView!).allSatisfy(\.isEnabled)
    }
    let menu = all(PopUp.Button.self, in: stage.contentView!)[index % 2]
    precondition(stage.makeFirstResponder(menu) && stage.firstResponder === menu)
    flip(to: 1)
    precondition(editor.writer.doc != nil)
    flip(to: 0)
}

// A command disables the menus for a moment. The keyboard must come back to the same menu, not go to the sidebar.
for index in 0..<2 {
    let menus = { all(PopUp.Button.self, in: stage.contentView!) }
    spin { menus().count > 1 && menus().allSatisfy(\.isEnabled) }
    let menu = menus()[index]
    precondition(stage.makeFirstResponder(menu))
    var off = false
    let task = editor.projects.task!
    if index == 0 {
        editor.projects.set(task, status: task.status == .active ? .blocked : .active)
    } else {
        editor.projects.set(task, priority: task.priority == .medium ? .low : .medium)
    }
    spin {
        if !menu.isEnabled {
            off = true
            precondition(stage.firstResponder === stage, "The keyboard has gone to another control")
        }
        return editor.writer.idle && off && menu.isEnabled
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
editor.writer.speaks = { heard.append($0) }
editor.navigator.go(folder("Нет такой папки"))
rest(editor)
precondition(!editor.writer.message.isEmpty && heard == [editor.writer.message])
heard = []
editor.vaults.select(.folder(source))
rest(editor)
editor.navigator.go(folder(""))
rest(editor)
let items = editor.session.files.map { $0.directory ? Pick.folder(Exact($0.name)) : note($0.name) }
precondition(items.count > 2)
var entered: Pick?
editor.navigator.go(folder(""), items[0])
editor.navigator.go(folder(""), items[1])
editor.navigator.go(folder(""), items[2])
editor.writer.afterwards { entered = editor.session.place?.pick }
precondition(entered == nil)
rest(editor)
spin { entered != nil }
precondition(entered == items[2])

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
precondition(editor.session.store == nil && editor.session.vault == nil && editor.vaults.ids == others && editor.writer.parted)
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
precondition(files.keys.allSatisfy { disk.fileExists(atPath: source.appendingPathComponent($0).path) }, "The imported folder is not ours")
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

// Projects hold notes next to tasks. The folder is in sight, so every write can be compared.
let shelf = home.appendingPathComponent("Полка")
editor.vaults.select(.create(shelf, copy: false))
rest(editor)
func lines(_ path: String) -> String { try! String(contentsOf: shelf.appendingPathComponent(path), encoding: .utf8) }
@MainActor func key(_ path: String) -> String {
    let board = editor.session.board!
    let notes = board.loose + board.filed(tag: nil).flatMap(\.notes)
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

// A file of another program has no project until the user gives it one. Only the header is added.
let imported = (editor.session.store as! WorkingBrowser).vault
_ = try imported.create(path: "Тропа.md", text: "Тропа вдоль берега\n").checked()
_ = try imported.create(path: "Хлеб.md", text: "Мука и вода\n").checked()
editor.navigator.go(.loose)
rest(editor)
precondition(editor.session.board!.loose.count == 2)
let trail = key("Тропа.md")
let bread = key("Хлеб.md")
editor.navigator.go(.loose, .card(trail))
rest(editor)
precondition(editor.writer.draft == "Тропа вдоль берега\n" && editor.projects.assignable(trail)?.bare == true)
type("Тропа вдоль леса\n", editor)
precondition(!editor.session.settledNote && editor.projects.locks(editor.projects.assignable(trail)!))
editor.projects.assign(trail, to: river)
rest(editor)
precondition(lines("Тропа.md") == "Тропа вдоль берега\n" && editor.writer.draft == "Тропа вдоль леса\n")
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
precondition(editor.session.board!.tags == ["лес"] && editor.session.board!.filed(tag: "лес").flatMap(\.notes).count == 1)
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

// Many notes that this Mac has never read. The reading can be stopped, and nothing incomplete is shown.
let many = home.appendingPathComponent("many")
try disk.createDirectory(at: many.appendingPathComponent("Склад"), withIntermediateDirectories: true)
for i in 0..<600 {
    try Data("---\ntype: task\nproject: Склад\nstatus: open\n---\n# Задача \(i)\n".utf8).write(
        to: many.appendingPathComponent("Склад/\(i).md"))
}
editor.session.desk.idles = false  // the queue would be faster than this test
editor.vaults.select(.folder(many))
rest(editor)
precondition(editor.session.reading?.stopped == false)
editor.navigator.stop()
precondition(editor.session.reading?.stopped == true && editor.session.board == nil && editor.session.failure == nil)
editor.session.desk.idles = true
editor.navigator.go(.folder(Exact("")))
rest(editor)
precondition(editor.session.files.map(\.name) == ["Склад"] && editor.session.reading?.stopped == true)
editor.inbox.thought = "не ждёт"
editor.inbox.capture()
rest(editor)
precondition(editor.inbox.thought.isEmpty && editor.session.board == nil && editor.session.failure == nil)
editor.navigator.go(.inbox)
rest(editor)
precondition(editor.session.reading?.stopped == true && editor.session.board == nil)
// A step in the middle of the reading is carried out first.
editor.navigator.resume()
editor.navigator.go(.folder(Exact("")))
rest(editor)
precondition(editor.session.reading == nil && editor.session.place?.route == .folder(Exact("")))
precondition(editor.session.board?.taskCount == 600 && editor.session.lists.inbox.map(\.text) == ["не ждёт"])
// The next start shows the lists before it looks at the files. The window before it is gone and hears nothing more.
let closed = editor
let parting = closed.session.state
closed.close()
closed.navigator.go(.inbox)
rest(closed)
precondition(closed.session.state === parting && closed.session.place?.route == .folder(Exact("")))
editor = Editor()
spin { editor.session.store != nil }
precondition(editor.session.board?.taskCount == 600 && editor.session.reading == nil)
rest(editor)
// Lists that cannot be read leave the window at rest. Otherwise one failed look would lead to the next.
editor.navigator.go(.inbox)
rest(editor)
precondition(editor.writer.doc == nil)
let hole = try stored("# Задача 7\n", editor.session.own!.identity)
let spare = home.appendingPathComponent("aside.md")
try disk.moveItem(at: hole, to: spare)
editor.navigator.look()
rest(editor)
precondition(editor.session.board == nil && editor.session.failure?.path == "Склад/7.md" && editor.session.reading == nil)
try disk.moveItem(at: spare, to: hole)
editor.navigator.look()
rest(editor)
precondition(editor.session.board?.taskCount == 600 && editor.session.failure == nil)

print("Editor OK")
