import Foundation
import VaultCore

let root = URL(fileURLWithPath: "/private/tmp").appendingPathComponent(UUID().uuidString)
try FileManager.default.createDirectory(at: root, withIntermediateDirectories: false)
defer { try? FileManager.default.removeItem(at: root) }
let url = root.appendingPathComponent("Note.md")
let file = DemoFile(url)
let prefix = "\u{feff}---\r\next: [a, b]\r\n---\r\n"
try Data((prefix + "Мир").utf8).write(to: url)
let original = try file.read()
precondition(Data(original.utf8) == Data((prefix + "Мир").utf8))
let note = Note(original: original)
precondition(note.body == "Мир")
precondition(note.save(draft: "Сад", file: file) == .saved)
let saved = try Data(contentsOf: url)
precondition(saved == Data((prefix + "Сад").utf8))
try Data("Лес".utf8).write(to: url)
precondition(note.save(draft: "Дом", file: file) == .conflict)
let external = try file.read()
precondition(external == "Лес")
try Data([0xff]).write(to: url)
precondition(note.save(draft: "Дом", file: file) == .conflict)
let bad = try Data(contentsOf: url)
precondition(bad == Data([0xff]))
try FileManager.default.removeItem(at: url)
precondition(note.save(draft: "Дом", file: file) == .conflict)
let remaining = try FileManager.default.contentsOfDirectory(atPath: root.path)
precondition(remaining.isEmpty)
print("DemoFile OK")

try file.persist(note.checkpoint(draft: "Черновик 🌱"))
let restored = try DemoFile(url).open()
precondition(restored.conflict && restored.recovered)
let copy = try file.conflictCopy(restored.note.render(draft: restored.draft))
let local = try DemoFile(copy).read()
precondition(local == prefix + "Черновик 🌱")
precondition(!FileManager.default.fileExists(atPath: url.path))
try file.persist(nil)
precondition(!file.hasDraft)
print("Recovery OK")

try Data([0xff]).write(to: url)
try file.persist(note.checkpoint(draft: "Правка"))
let damagedOriginal = try file.open()
precondition(damagedOriginal.conflict && damagedOriginal.draft == "Правка")
try Data("Saved".utf8).write(to: url)
try Data([0xff]).write(to: file.checkpoint)
let fallback = try file.open()
precondition(fallback.damagedDraft && fallback.draft == "Saved")
let backup = try FileManager.default.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)
    .first { $0.pathExtension == "invalid" }!
let bytes = try Data(contentsOf: backup)
precondition(bytes == Data([0xff]))
try file.persist(note.checkpoint(draft: "Saved"))
// The original note carries a header, so this is a real conflict.
let different = try file.open()
precondition(different.conflict && file.hasDraft)
try file.persist(Note(original: "old").checkpoint(draft: "Saved"))
let clean = try file.open()
precondition(!clean.recovered && !file.hasDraft)
try FileManager.default.createDirectory(at: file.checkpoint, withIntermediateDirectories: false)
let child = file.checkpoint.appendingPathComponent("keep")
try Data([1]).write(to: child)
do {
    try file.persist(nil)
    fatalError("A directory cannot be a checkpoint")
} catch {
    precondition(FileManager.default.fileExists(atPath: child.path))
}
print("Damaged files and cleanup OK")

func verifyVaults() throws {
    let fs = FileManager.default
    let drafts = root.appendingPathComponent("private/Drafts")
    let a = root.appendingPathComponent("A")
    let b = root.appendingPathComponent("B")
    let sub = "Projects/Axonory/2026/12"
    let path = sub + "/backlog.md"
    let year = "Projects/Axonory/2026/backlog.md"
    let body = "[[Сад]]  \r\n🌱"
    let source = Data((prefix + body).utf8)
    for folder in [a, b] {
        try fs.createDirectory(at: folder.appendingPathComponent(sub), withIntermediateDirectories: true)
        try source.write(to: folder.appendingPathComponent(path))
    }
    let file = a.appendingPathComponent(path)
    try Data("year".utf8).write(to: a.appendingPathComponent(year))
    try Data("user".utf8).write(to: file.appendingPathExtension("draft"))
    let first = try LocalVault(root: a, drafts: drafts)
    let second = try LocalVault(root: b, drafts: drafts)
    precondition(first.identity != second.identity)
    precondition((try? LocalVault(root: root, drafts: drafts)) == nil)
    let doc = try first.open(path)
    precondition(doc.checkpoint(value: "draft"))
    let restarted = try LocalVault(root: a, drafts: drafts)
    let restored = try restarted.open(path)
    let other = try second.open(path)
    let yearly = try first.open(year)
    precondition(restored.initial == "draft" && other.initial == doc.body && yearly.initial == "year")
    let saved = restored.save(value: doc.body + "!")
    precondition(saved.success)
    let bytes = try Data(contentsOf: file)
    precondition(bytes == source + Data("!".utf8))
    let old = try Data(contentsOf: file.appendingPathExtension("draft"))
    precondition(old == Data("user".utf8))
    try fs.setAttributes([.posixPermissions: 0o444], ofItemAtPath: file.path)
    precondition(!saved.document.save(value: "retry").success)
    try fs.setAttributes([.posixPermissions: 0o600], ofItemAtPath: file.path)
    let retry = try first.open(path)
    precondition(retry.initial == "retry")
    try Data("external".utf8).write(to: file)
    let conflict = retry.save(value: "retry")
    precondition(conflict.success && conflict.document.id.path != path)
    let external = try Data(contentsOf: file)
    let local = try Data(contentsOf: a.appendingPathComponent(conflict.document.id.path))
    precondition(external == Data("external".utf8) && local == Data((prefix + "retry").utf8))
    let fresh = try first.open(path)
    try fs.removeItem(at: file)
    precondition(fresh.save(value: "deleted").success && !fs.fileExists(atPath: file.path))
    try fs.createSymbolicLink(at: file, withDestinationURL: b.appendingPathComponent(path))
    precondition((try? first.open(path)) == nil)
    precondition(!fresh.save(value: "escape").success)
    let link = a.appendingPathComponent("alias")
    try fs.createSymbolicLink(at: link, withDestinationURL: b)
    precondition((try? first.open("alias/" + path)) == nil)
    precondition((try? first.list("alias")) == nil)
    precondition((try? first.open("../B/" + path)) == nil)
    precondition((try? first.open(year.uppercased())) == nil)
    let untouched = try Data(contentsOf: b.appendingPathComponent(path))
    precondition(untouched == source)
    let demo = root.appendingPathComponent("Demo")
    try fs.createDirectory(at: demo, withIntermediateDirectories: false)
    let legacy = demo.appendingPathComponent("old.md.draft")
    try Data(Note(original: "old").checkpoint(draft: "legacy").utf8).write(to: legacy)
    let storage = try LocalVault(root: demo, drafts: drafts, demo: true)
    let items = try storage.list("")
    let migrated = try storage.open("old.md")
    precondition(items.first?.hasDraft == true && migrated.initial == "legacy" && !fs.fileExists(atPath: legacy.path))
    print("Selected vault, migration, access and confinement OK")
}
try verifyVaults()

func verifyWorking() throws {
    let fs = FileManager.default
    let support = root.appendingPathComponent("private")
    let drafts = support.appendingPathComponent("Drafts")
    let source = root.appendingPathComponent("input")
    let out = root.appendingPathComponent("export")
    let work = support.appendingPathComponent(UUID().uuidString.lowercased())
    for dir in [source.appendingPathComponent("sub"), out, work] {
        try fs.createDirectory(at: dir, withIntermediateDirectories: true)
    }
    let bytes = Data((prefix + "[[Сад]]  \r\n").utf8)
    let input = source.appendingPathComponent("sub/a.md")
    try bytes.write(to: input)
    try Data([0,255]).write(to: source.appendingPathComponent("x.bin"))
    let files = try PrivateFiles(work)
    let vault = WorkingVault(files: files)
    _ = try vault.initialize(source: LocalVault(root: source, drafts: drafts)).checked()
    var doc = try WorkingBrowser(vault).open("sub/a.md")
    let id = doc.version!.noteId
    let file = work.appendingPathComponent(id + ".md")
    for _ in 1...3 {
        let saved = doc.save(value: doc.body + "!")
        precondition(saved.success && saved.document.version!.noteId == id)
        precondition(saved.document.version!.revision != doc.version!.revision)
        doc = saved.document
    }
    let previous = vault.previous(version: doc.version!).text!
    precondition(Data(previous.utf8) == bytes + Data("!!".utf8))
    let new = vault.create(path: "new.md", text: "new").document!
    let moved = vault.rename(version: new.version!, path: "sub/new.md").document!
    precondition(moved.version!.noteId == new.version!.noteId)
    precondition(vault.create(path: "new.md", text: "").document!.version!.noteId != new.version!.noteId)
    let target = try LocalVault(root: out, drafts: drafts)
    _ = try vault.exportTo(target: target).checked()
    precondition(vault.exportTo(target: target).status == .conflict)
    let exported = try Data(contentsOf: out.appendingPathComponent("sub/a.md"))
    let binary = try Data(contentsOf: out.appendingPathComponent("x.bin"))
    let original = try Data(contentsOf: input)
    precondition(exported == bytes + Data("!!!".utf8) && original == bytes && binary == Data([0,255]))
    try fs.setAttributes([.posixPermissions: 0o444], ofItemAtPath: file.path)
    precondition(doc.save(value: "retry").status == .access)
    try fs.setAttributes([.posixPermissions: 0o600], ofItemAtPath: file.path)
    let retry = try WorkingBrowser(WorkingVault(files: PrivateFiles(work))).open("sub/a.md")
    precondition(retry.initial == "retry" && retry.save(value: "retry").success)
    let fresh = try WorkingBrowser(vault).open("sub/a.md")
    try Data("external".utf8).write(to: file)
    precondition(fresh.save(value: "mine").status == .conflict)
    let untouched = try Data(contentsOf: file)
    precondition(untouched == Data("external".utf8))
    try fs.removeItem(at: file)
    try fs.createSymbolicLink(at: file, withDestinationURL: input)
    precondition(vault.read(path: "sub/a.md").status != .ok)
    print("Working vault OK")
}
try verifyWorking()

// Simulate a process stopping after the Markdown rename, before the final index rename.
final class InterruptedFiles: NSObject, WorkingFiles {
    let disk: PrivateFiles
    var identity: String { disk.identity }
    init(_ disk: PrivateFiles) { self.disk = disk }
    func digest(text: String) -> String { disk.digest(text: text) }
    func fetch(name: String) throws -> FileValue { try disk.fetch(name: name) }
    func put(name: String, expected: String?, value: String?) throws -> Status {
        if name == "index", let expected, !expected.components(separatedBy: "\n")[2].isEmpty {
            return .failed
        }
        return try disk.put(name: name, expected: expected, value: value)
    }
}
func restartAfterPublication() throws {
    let dir = root.appendingPathComponent(UUID().uuidString.lowercased())
    try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: false)
    let disk = try PrivateFiles(dir)
    let initial = WorkingVault(files: disk)
    _ = try initial.initialize(source: nil).checked()
    let old = initial.create(path: "test.md", text: "base").document!
    let interrupted = WorkingVault(files: InterruptedFiles(disk))
    let doc = interrupted.read(path: "test.md").document!
    precondition(!doc.save(value: "new").success)
    let id = doc.version!.noteId
    let bytes = try Data(contentsOf: dir.appendingPathComponent(id + ".md"))
    let draft = try disk.fetch(name: id + ".draft")
    precondition(bytes == Data("new".utf8) && draft.text != nil)
    let restarted = try WorkingVault(files: PrivateFiles(dir))
    let recovered = restarted.read(path: "test.md").document!
    let clean = try disk.fetch(name: id + ".draft")
    precondition(recovered.version!.noteId == id && recovered.version!.revision != old.version!.revision)
    precondition(recovered.body == "new" && clean.text == nil && restarted.previous(version: recovered.version!).text == "base")
    print("Interrupted publication OK")
}
try restartAfterPublication()

// Composed and decomposed names, attachments over the limit and links in one import.
func namesAndSkippedEntries() throws {
    let fs = FileManager.default
    let base = root.appendingPathComponent("names")
    let source = base.appendingPathComponent("source"), out = base.appendingPathComponent("out")
    let work = base.appendingPathComponent(UUID().uuidString.lowercased())
    for dir in [source, out, work] { try fs.createDirectory(at: dir, withIntermediateDirectories: true) }
    // Raw calls keep the exact bytes of a name.
    let folder = "Мой ёж".precomposedStringWithCanonicalMapping
    let note = folder + ".md"
    let decomposed = "Чай.md".decomposedStringWithCanonicalMapping
    precondition(mkdir(source.path + "/" + folder, 0o700) == 0)
    for path in [folder + "/" + note, decomposed] {
        let fd = open(source.path + "/" + path, O_WRONLY | O_CREAT | O_EXCL, 0o600)
        precondition(fd >= 0 && write(fd, "text", 4) == 4)
        close(fd)
    }
    try Data(count: 4194305).write(to: source.appendingPathComponent("large.png"))
    try fs.createSymbolicLink(at: source.appendingPathComponent("link"), withDestinationURL: out)
    let drafts = base.appendingPathComponent("private/Drafts")
    let vault = try WorkingVault(files: PrivateFiles(work))
    let imported = try vault.initialize(source: LocalVault(root: source, drafts: drafts)).checked()
    precondition(Set(imported.skipped.map { $0.path }) == ["large.png", "link"])
    precondition(vault.read(path: folder + "/" + note).document?.body == "text")
    precondition(vault.create(path: "Чай.md".precomposedStringWithCanonicalMapping, text: "").status == .conflict)
    let exported = try vault.exportTo(target: LocalVault(root: out, drafts: drafts)).checked()
    precondition(exported.skipped.isEmpty)
    let names = try LocalVault(root: out, drafts: drafts).childrenAt(folder: "").map { Array($0.name.utf8) }
    precondition(names.count == 2 && names.contains(Array(folder.utf8)) && names.contains(Array(decomposed.utf8)))
    print("Names and skipped entries OK")
}
try namesAndSkippedEntries()

// Where the window returns after a restart.
let composed = "\u{439}", decomposed = "\u{438}\u{306}"
precondition(composed == decomposed && Exact(composed) != Exact(decomposed))
precondition(Set([Exact(composed), Exact(decomposed), Exact(composed)]).count == 2)
let suite = "com.ifyou.axonory.test.place"
let settings = UserDefaults(suiteName: suite)!
defer { settings.removePersistentDomain(forName: suite) }
let places = [Place(route: .inbox, pick: .card("a")), Place(route: .problems), Place(route: .project(Exact(composed))),
              Place(route: .folder(Exact("")), pick: .folder(Exact("Проекты"))),
              Place(route: .folder(Exact("Проекты/Сад")), pick: .note(Exact("Проекты/Сад/\(decomposed).md")))]
for place in places {
    place.store("one", in: settings)
    precondition(Place.load("one", from: settings) == place)
    precondition(Place.load("two", from: settings) == nil)
}
settings.set(Data("{}".utf8), forKey: "place.one")
precondition(Place.load("one", from: settings) == nil)
precondition(ancestors("") == [] && ancestors("a.md") == [] && ancestors("a/b/c.md") == ["a", "a/b"])

// The sidebar hides in a narrow window and comes back, but never against the user's choice.
var wide = SidebarRule()
precondition(wide.resized(to: 1180, visible: true) == nil)
precondition(wide.resized(to: 800, visible: true) == false)
precondition(wide.resized(to: 780, visible: false) == nil)
precondition(wide.resized(to: 900, visible: false) == true)
precondition(wide.resized(to: 800, visible: false) == nil)
precondition(wide.resized(to: 1000, visible: false) == nil)
precondition(wide.resized(to: 0, visible: true) == nil)
print("Place OK")
