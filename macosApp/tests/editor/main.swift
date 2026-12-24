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
let create = editor.actions.first { $0.project == "Озеро" }!
editor.run(create.command, to: Place(route: .project(Exact(create.project)))); rest(editor)
precondition(editor.place == Place(route: .project(Exact("Сад")), pick: .card(card)) && !editor.message.isEmpty)

// A form opened for one vault does nothing in another.
editor.go(folder(""), note("c.md")); rest(editor)
let move = PathForm.move(in: editor)!
var new = PathForm.create(in: editor)
new.path = "чужая.md"
editor.select(.sample); rest(editor)
let second = editor.vault!
precondition(second != first && editor.ids.count == 2 && editor.place == Place(route: .inbox))
let before = editor.place
editor.changePath(move); rest(editor)
editor.changePath(new); rest(editor)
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
var form = PathForm.move(in: editor)!
form.path = "Дом/c.md"
editor.changePath(form); rest(editor)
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
