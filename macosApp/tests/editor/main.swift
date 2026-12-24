import AppKit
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
let card = editor.board!.openTasks[0].change.expected.noteId
editor.go(.project(Exact("Сад")), .card(card)); rest(editor)
let create = editor.actions.first { $0.project == "Озеро" }!
editor.run(create.command, opening: create.project); rest(editor)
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

// A missing vault leaves the others to choose from.
UserDefaults.standard.set(UUID().uuidString.lowercased(), forKey: "working")
editor = start()
precondition(editor.store == nil && editor.ids.count == 2 && !editor.message.isEmpty)

print("Editor OK")
