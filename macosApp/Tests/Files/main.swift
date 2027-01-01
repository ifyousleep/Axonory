import CryptoKit
import Foundation
import VaultCore

func realTemporaryDirectory() -> URL {
    let raw = FileManager.default.temporaryDirectory.path
    guard let resolved = realpath(raw, nil) else { return URL(fileURLWithPath: raw, isDirectory: true) }
    defer { free(resolved) }
    return URL(fileURLWithPath: String(cString: resolved), isDirectory: true)
}

/// What the user has written. A save dates the note in its header.
func words(_ text: String?) -> String { Note(original: text ?? "").body }
func words(_ file: URL) throws -> String { words(String(decoding: try Data(contentsOf: file), as: UTF8.self)) }

let root = realTemporaryDirectory().appendingPathComponent(UUID().uuidString)
try FileManager.default.createDirectory(at: root, withIntermediateDirectories: false)
defer { try? FileManager.default.removeItem(at: root) }
let url = root.appendingPathComponent("Note.md")
let file = DemoFile(url)
// The day of another program stays as it is, so the bytes can be compared.
let prefix = "\u{feff}---\r\next: [a, b]\r\nupdated: 2026-12-31\r\n---\r\n"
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

try file.persist(note.checkpoint(id: file.id, draft: "Черновик 🌱"))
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
try file.persist(note.checkpoint(id: file.id, draft: "Правка"))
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
try file.persist(note.checkpoint(id: file.id, draft: "Saved"))
// The original note carries a header, so this is a real conflict.
let different = try file.open()
precondition(different.conflict && file.hasDraft)
try file.persist(Note(original: "old").checkpoint(id: file.id, draft: "Saved"))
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
    let adjacent = demo.appendingPathComponent("note.md.draft")
    try Data("user".utf8).write(to: adjacent)
    try Data("base".utf8).write(to: demo.appendingPathComponent("note.md"))
    let storage = try LocalVault(root: demo, drafts: drafts, demo: true)
    let note = try storage.open("note.md")
    precondition(note.checkpoint(value: "private"))
    let reopened = try LocalVault(root: demo, drafts: drafts, demo: true)
    let items = try reopened.list("")
    let recovered = try reopened.open("note.md")
    let untouchedDraft = try Data(contentsOf: adjacent)
    precondition(items.first?.hasDraft == true && recovered.initial == "private" && untouchedDraft == Data("user".utf8))
    print("Selected vault, private drafts, access and confinement OK")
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
    try Data([0, 255]).write(to: source.appendingPathComponent("x.bin"))
    let files = try PrivateFiles(work)
    let vault = WorkingVault(files: files)
    let plainSource = try LocalVault(root: source, drafts: drafts)
    let pending = try plainSource.open("sub/a.md")
    precondition(pending.checkpoint(value: "pending"))
    _ = try vault.initialize(source: LocalVault(root: source, drafts: drafts)).checked()
    let imported = try WorkingBrowser(vault).open("sub/a.md")
    let unchanged = try Data(contentsOf: input)
    precondition(imported.initial == "pending" && unchanged == bytes)
    precondition(imported.checkpoint(value: imported.body))
    // A new file has no stamp yet, but it is there.
    let attachment = try fs.contentsOfDirectory(atPath: work.path).first { $0.hasSuffix(".bin") }!
    precondition(files.missing(names: [attachment, "none.bin"]) == ["none.bin"])
    let folder = try directory(source.path)
    defer { close(folder) }
    let gone = ["sub/b.md", "none/a.md", "x.bin/a.md"]
    precondition(missingFiles(folder, ["sub/a.md", "x.bin"] + gone) { $0 } == Set(gone))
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
    precondition(exported == bytes + Data("!!!".utf8) && original == bytes && binary == Data([0, 255]))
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
    // Invalid UTF-8 in thought.draft must not wedge future reads or writes.
    let thoughtURL = work.appendingPathComponent("thought.draft")
    try Data([0xFF, 0xFE]).write(to: thoughtURL)
    let corruptThought = try files.fetch(name: "thought.draft").text
    let overwroteThought = try files.put(name: "thought.draft", expected: "", value: "после сбоя")
    let restoredThought = try files.fetch(name: "thought.draft").text
    let removedThought = try files.put(name: "thought.draft", expected: "после сбоя", value: nil)
    precondition(corruptThought == "" && overwroteThought == .ok && restoredThought == "после сбоя" && removedThought == .ok)
    precondition(!fs.fileExists(atPath: thoughtURL.path))
    print("Working vault OK")
}
try verifyWorking()

// Simulate a process stopping after the Markdown rename, before the final rename of the log.
final class InterruptedFiles: NSObject, WorkingFiles {
    let disk: PrivateFiles
    var identity: String { disk.identity }
    init(_ disk: PrivateFiles) { self.disk = disk }
    let visible = false
    func mkdir(path: String) throws -> Status { .ok }
    func digest(text: String) -> String { disk.digest(text: text) }
    func fetch(name: String) throws -> FileValue { try disk.fetch(name: name) }
    func put(name: String, expected: String?, value: String?) throws -> Status {
        if name == "log", let expected, !expected.components(separatedBy: "\n")[2].isEmpty {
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
    let bytes = try words(dir.appendingPathComponent(id + ".md"))
    let draft = try disk.fetch(name: id + ".draft")
    precondition(bytes == "new" && draft.text != nil)
    let restarted = try WorkingVault(files: PrivateFiles(dir))
    let recovered = restarted.read(path: "test.md").document!
    let clean = try disk.fetch(name: id + ".draft")
    precondition(recovered.version!.noteId == id && recovered.version!.revision != old.version!.revision)
    precondition(recovered.body == "new" && clean.text == nil && words(restarted.previous(version: recovered.version!).text) == "base")
    print("Interrupted publication OK")
}
try restartAfterPublication()

// A part of the search index that cannot be read or written must not keep words of removed notes.
func searchParts() throws {
    let dir = root.appendingPathComponent(UUID().uuidString.lowercased())
    try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: false)
    let files = try PrivateFiles(dir)
    let first = dir.appendingPathComponent(VaultFolder.shared.search(part: 0))
    precondition(files.recallSearch(part: 0) == nil)
    precondition(files.rememberSearch(part: 0, data: "old") && files.rememberSearch(part: 1, data: "other"))
    precondition(files.recallSearch(part: 0) == "old" && files.recallSearch(part: 1) == "other")

    try Data([0xff]).write(to: first)
    precondition(files.recallSearch(part: 0) == "")
    precondition(files.rememberSearch(part: 0, data: "old"))

    // A limit on the size of a file fails the write as a full disk does.
    var limit = rlimit()
    precondition(getrlimit(RLIMIT_FSIZE, &limit) == 0)
    let handler = signal(SIGXFSZ, SIG_IGN)
    var small = rlimit(rlim_cur: 4, rlim_max: limit.rlim_max)
    precondition(setrlimit(RLIMIT_FSIZE, &small) == 0)
    let written = files.rememberSearch(part: 0, data: "longer than the limit")
    precondition(setrlimit(RLIMIT_FSIZE, &limit) == 0)
    signal(SIGXFSZ, handler)
    precondition(!written && files.recallSearch(part: 0) == nil && files.recallSearch(part: 1) == "other")
    let left = try files.leftovers()
    precondition(left == [VaultFolder.shared.search(part: 1)])

    // A locked file can be neither replaced nor removed. The old text stays, so this must not pass for a success.
    let second = dir.appendingPathComponent(VaultFolder.shared.search(part: 1)).path
    precondition(chflags(second, UInt32(UF_IMMUTABLE)) == 0)
    let replaced = files.rememberSearch(part: 1, data: "new")
    precondition(chflags(second, 0) == 0)
    precondition(!replaced && files.recallSearch(part: 1) == "other")
    precondition(files.rememberSearch(part: 1, data: "new") && files.recallSearch(part: 1) == "new")
    print("Search parts OK")
}
try searchParts()

// Composed and decomposed names, attachments over the limit and links in one import.
func namesAndSkippedEntries() throws {
    let fs = FileManager.default
    let base = root.appendingPathComponent("names")
    let source = base.appendingPathComponent("source")
    let out = base.appendingPathComponent("out")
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
    try Data(count: 4_194_305).write(to: source.appendingPathComponent("large.png"))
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

// A vault in a folder of the user. Private data of the app may disappear at any moment.
func folderVault() throws {
    let fs = FileManager.default
    let base = root.appendingPathComponent("folders")
    let place = base.appendingPathComponent("Документы")
    try fs.createDirectory(at: place, withIntermediateDirectories: true)
    var installs = 0
    func fresh() -> URL {
        installs += 1
        return base.appendingPathComponent("app\(installs)/Folders")
    }
    func refusal(_ work: () throws -> Void) -> String {
        do { try work() } catch { return (error as? Refusal)?.text ?? "\(error)" }
        return ""
    }
    func tree() throws -> [String: Data] {
        var result = [String: Data]()
        for path in try fs.subpathsOfDirectory(atPath: place.path) {
            result[path] = fs.contents(atPath: place.appendingPathComponent(path).path) ?? Data()
        }
        return result
    }
    let (vault, home, _) = try FolderFiles.create(at: place.appendingPathComponent("Заметки"), drafts: fresh())
    let file = home.appendingPathComponent("Мой ёж.md")
    let first = vault.create(path: "Мой ёж.md", text: "один").document!
    try fs.setAttributes([.posixPermissions: 0o640], ofItemAtPath: file.path)
    precondition(setxattr(file.path, "user.tag", "x", 1, 0, 0) == 0)
    let saved = first.save(value: "два").document
    precondition(try! words(file) == "два")
    // The file keeps what its owner has set on it.
    precondition(try! fs.attributesOfItem(atPath: file.path)[.posixPermissions] as! Int == 0o640)
    precondition(getxattr(file.path, "user.tag", nil, 0, 0, 0) == 1)
    precondition(saved.checkpoint(value: "черновик"))
    precondition(try! tree().values.allSatisfy { !String(decoding: $0, as: UTF8.self).contains("черновик") })
    precondition(try! fs.contentsOfDirectory(atPath: home.path).sorted() == [".axonory", "Мой ёж.md"])

    // Removed and installed again: the same identity, the confirmed text, no draft and no second copy.
    let before = try tree()
    let (again, _) = try FolderFiles.open(home, drafts: fresh())
    let note = again.read(path: "Мой ёж.md").document!
    precondition(again.identity == vault.identity && note.version == saved.version && note.initial == "два")
    precondition(words(again.previous(version: note.version!).text) == "один")
    precondition(try! tree() == before)

    // An edit from outside is taken over, but never against a draft.
    try Data("снаружи".utf8).write(to: file)
    precondition(again.read(path: "Мой ёж.md").document!.body == "снаружи")
    let mine = again.read(path: "Мой ёж.md").document!
    precondition(mine.checkpoint(value: "моё"))
    try Data("снаружи 2".utf8).write(to: file)
    precondition(mine.save(value: "моё").status == .conflict)
    precondition(try! String(contentsOf: file, encoding: .utf8) == "снаружи 2")
    let taken = mine.acceptDisk().document
    let moved = again.rename(version: taken.version!, path: "Ёж.md").document!
    precondition(moved.version!.noteId == note.version!.noteId && !fs.fileExists(atPath: file.path))
    let other = again.create(path: "ёж.md", text: "")
    precondition(other.status == .conflict)
    try fs.createSymbolicLink(at: home.appendingPathComponent("link.md"), withDestinationURL: base)
    precondition(again.create(path: "link.md", text: "").status == .conflict)
    try fs.removeItem(at: home.appendingPathComponent("link.md"))

    // The trash keeps the file inside the service folder, purging leaves no text at all.
    let rose = again.create(path: "Роза.md", text: "роза").document!
    precondition(again.delete(version: rose.version!).status == .ok)
    precondition(!fs.fileExists(atPath: home.appendingPathComponent("Роза.md").path))
    precondition(try! tree().contains { $0.key.hasSuffix(".trash") && words(String(decoding: $0.value, as: UTF8.self)) == "роза" })
    let binned = Stranger(store: again.store)
    precondition(again.restore(version: binned.trash()[0].version).document!.body == "роза")
    precondition(again.delete(version: again.read(path: "Роза.md").document!.version!).status == .ok)
    precondition(again.purge(version: binned.trash()[0].version).status == .ok)
    precondition(try! tree().values.allSatisfy { !String(decoding: $0, as: UTF8.self).contains("роза") })
    precondition(binned.trash().isEmpty)

    // Folders that are not ours stay as they are.
    let foreign = place.appendingPathComponent("Obsidian")
    try fs.createDirectory(at: foreign.appendingPathComponent(".obsidian"), withIntermediateDirectories: true)
    try Data("чужое".utf8).write(to: foreign.appendingPathComponent("a.md"))
    let all = try tree()
    precondition(refusal { _ = try FolderFiles.open(foreign, drafts: fresh()) }.contains("Import Folder Copy"))
    precondition(refusal { _ = try FolderFiles.open(place, drafts: fresh()) }.contains("Заметки"))
    precondition(refusal { _ = try FolderFiles.open(place.appendingPathComponent("Нет"), drafts: fresh()) }.contains("unavailable"))
    precondition(refusal { _ = try FolderFiles.create(at: foreign, drafts: fresh()) }.contains("already exists"))
    precondition(refusal { _ = try FolderFiles.create(at: home, drafts: fresh()) }.contains("vault already exists"))
    precondition(
        refusal { _ = try FolderFiles.create(at: home.appendingPathComponent("Внутри"), drafts: fresh()) }.contains("inside vault"))
    precondition(
        refusal { _ = try FolderFiles.create(at: place.appendingPathComponent(".скрытое"), drafts: fresh()) }.contains("folder name"))
    let own = fresh()
    precondition(
        refusal {
            _ = try FolderFiles.create(
                at: own.deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("app\(installs)"), drafts: own)
        }.contains("internal data"))
    precondition(try! tree() == all)

    // A place without write access leaves nothing behind, neither does a damaged registry get replaced.
    try fs.setAttributes([.posixPermissions: 0o500], ofItemAtPath: foreign.path)
    precondition(!refusal { _ = try FolderFiles.create(at: foreign.appendingPathComponent("Новое"), drafts: fresh()) }.isEmpty)
    try fs.setAttributes([.posixPermissions: 0o700], ofItemAtPath: foreign.appendingPathComponent("Новое").deletingLastPathComponent().path)
    let index = home.appendingPathComponent(".axonory/index")
    let registry = try Data(contentsOf: index)
    try Data("?".utf8).write(to: index)
    precondition(refusal { _ = try FolderFiles.open(home, drafts: fresh()) }.contains("corrupted"))
    precondition(try! Data(contentsOf: index) == Data("?".utf8))
    try registry.write(to: index)

    // An empty folder made in the Finder is used as it is.
    let empty = place.appendingPathComponent("Пустая")
    try fs.createDirectory(at: empty, withIntermediateDirectories: false)
    try Data().write(to: empty.appendingPathComponent(".DS_Store"))
    let (copy, there, _) = try FolderFiles.create(at: empty, drafts: fresh(), from: again)
    precondition(FolderFiles.same(there, empty) && copy.identity != again.identity)
    precondition(copy.read(path: "Ёж.md").document!.version!.noteId == note.version!.noteId)

    // A folder deleted in the Finder takes its notes along: they are gone, not unreadable.
    let origin = base.appendingPathComponent("origin")
    let nested = place.appendingPathComponent("С папкой")
    try fs.createDirectory(at: origin.appendingPathComponent("Дом"), withIntermediateDirectories: true)
    try Data("ё".utf8).write(to: origin.appendingPathComponent("Дом/a.md"))
    let hidden = base.appendingPathComponent(UUID().uuidString.lowercased())
    try fs.createDirectory(at: hidden, withIntermediateDirectories: false)
    let inner = WorkingVault(files: try PrivateFiles(hidden))
    let filled = try LocalVault(root: origin, drafts: base.appendingPathComponent("other/d"))
    precondition(inner.initialize(source: filled).status == .ok)
    let (outer, _, _) = try FolderFiles.create(at: nested, drafts: fresh(), from: inner)
    precondition(outer.read(path: "Дом/a.md").document!.body == "ё")
    try fs.removeItem(at: nested.appendingPathComponent("Дом"))
    precondition(outer.read(path: "Дом/a.md").document?.missing == true)

    // The Finder renames the folder. The link still leads to it.
    let link = FolderLink(home)
    try fs.moveItem(at: home, to: place.appendingPathComponent("Другое имя"))
    precondition(try! FolderFiles.open(link.url, drafts: fresh()).0.identity == vault.identity)
    print("Folder vault OK")
}

/// The same steps as in the tests of the core and of Android.
func discoverMarkdown() throws {
    let drafts = root.appendingPathComponent("discovery-app/Folders")
    let (vault, home, _) = try FolderFiles.create(at: root.appendingPathComponent("Survey"), drafts: drafts)
    let note = home.appendingPathComponent("Новая.MD")
    let bytes = Data((prefix + "🌱").utf8)
    try bytes.write(to: note)
    try Data([0xff]).write(to: home.appendingPathComponent("invalid.md"))
    try FileManager.default.createSymbolicLink(at: home.appendingPathComponent("link.md"), withDestinationURL: url)
    let log = home.appendingPathComponent(".axonory/log")
    let before = try Data(contentsOf: log)
    let offer = vault.discover { KotlinBoolean(bool: true) }
    precondition(offer?.count == 1)
    precondition(try! Data(contentsOf: log) == before)
    precondition(offer?.accept().status == .ok)
    let (again, _) = try FolderFiles.open(home, drafts: drafts)
    precondition(again.discover { KotlinBoolean(bool: true) } == nil)
    precondition(again.list(folder: "").items.map { $0.name } == ["Новая.MD"])
    precondition(try! Data(contentsOf: note) == bytes)
}

func storeContract() throws {
    let base = root.appendingPathComponent("contract")
    let work = base.appendingPathComponent(UUID().uuidString.lowercased())
    let place = base.appendingPathComponent("Документы")
    for dir in [work, place] { try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true) }
    _ = try WorkingVault(files: PrivateFiles(work)).initialize(source: nil).checked()
    try StoreContract.shared.verify { WorkingVault(files: try! PrivateFiles(work)).store }
    let drafts = base.appendingPathComponent("app/Folders")
    let (_, home, _) = try FolderFiles.create(at: place.appendingPathComponent("Заметки"), drafts: drafts)
    let beforeUser = try FileManager.default.contentsOfDirectory(atPath: home.path).sorted()
    let beforeService = try FileManager.default.contentsOfDirectory(atPath: home.appendingPathComponent(".axonory").path).sorted()
    try StoreContract.shared.verify { try! FolderFiles.open(home, drafts: drafts).0.store }
    let afterUser = try FileManager.default.contentsOfDirectory(atPath: home.path)
    let afterService = try FileManager.default.contentsOfDirectory(atPath: home.appendingPathComponent(".axonory").path)
    precondition(!afterUser.contains("thought.draft") && !afterService.contains("thought.draft"))
    precondition(beforeUser.allSatisfy { !$0.hasSuffix(".draft") } && beforeService.allSatisfy { !$0.hasSuffix(".draft") })
    print("Store contract OK")
}
func folderContract() throws {
    let id = UUID().uuidString.lowercased()
    func made(_ path: String) -> URL {
        let url = root.appendingPathComponent("folders/" + path)
        try! FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }
    try FolderContract.shared.verify {
        try! PrivateFiles(made("private/" + id))
    } stranger: { _ in
        fatalError()
    }
    _ = made("visible/.axonory")
    try FolderContract.shared.verify {
        try! FolderFiles.files(made("visible"), id, made("drafts"))
    } stranger: {
        _ = made("visible/" + $0)
    }
    precondition(FileManager.default.fileExists(atPath: made("visible").appendingPathComponent("Проект/Дизайн/Цвета.md").path))
    print("Folder contract OK")
}
/// A vault from a backup on the files of this platform, and nothing but empty places for it.
func backupContract() throws {
    let base = root.appendingPathComponent("backup")
    let sum: (KotlinByteArray) -> String = { bytes in
        let data = Data((0..<bytes.size).map { UInt8(bitPattern: bytes.get(index: $0)) })
        return SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }
    func made(_ path: String) -> URL {
        let url = base.appendingPathComponent(path)
        try! FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }
    try BackupContract.shared.verify(visible: false, sum: sum) { try! PrivateFiles(made("private/" + $0)) }
    try BackupContract.shared.verify(visible: true, sum: sum) { id in
        _ = made("folders/\(id)/.axonory")
        return try! FolderFiles.files(made("folders/" + id), id, made("drafts"))
    }

    let id = UUID().uuidString.lowercased()
    precondition(try! PrivateFiles(made("empty/" + id)).leftovers().isEmpty)
    let link = made("empty/" + id).appendingPathComponent("link")
    try FileManager.default.createSymbolicLink(at: link, withDestinationURL: root.appendingPathComponent("nowhere"))
    try Data().write(to: made("empty/" + id).appendingPathComponent(".hidden"))
    precondition(try! PrivateFiles(made("empty/" + id)).leftovers().sorted() == [".hidden", "link"])
    _ = made("empty/folder/.axonory/deep")
    try Data().write(to: made("empty/folder").appendingPathComponent("foreign.txt"))
    let folder = try FolderFiles.files(made("empty/folder"), id, made("empty"))
    precondition(try! folder.leftovers().sorted() == [".hidden", "deep", "foreign.txt", "link"])
    print("Backup contract OK")
}
/// Only a file with exactly the name of a stage goes. Writes that were really cut off are in the window tests.
func sweptStages() throws {
    let fs = FileManager.default
    let dir = root.appendingPathComponent(UUID().uuidString.lowercased())
    try fs.createDirectory(at: dir, withIntermediateDirectories: false)
    let files = try PrivateFiles(dir)
    let id = UUID().uuidString
    let kept = [
        id.lowercased() + ".draft", "." + id + ".draft", "thought.draft", "." + id.lowercased(), id, "." + id + ".partial",
        "." + id.dropLast(), "..\(id)", ".hidden", VaultFolder.shared.INDEX, VaultFolder.shared.COPY,
    ]
    for name in kept { try Data("kept".utf8).write(to: dir.appendingPathComponent(name)) }
    let (folder, link) = ("." + UUID().uuidString, "." + UUID().uuidString)
    try fs.createDirectory(at: dir.appendingPathComponent(folder), withIntermediateDirectories: false)
    try fs.createSymbolicLink(at: dir.appendingPathComponent(link), withDestinationURL: dir.appendingPathComponent("thought.draft"))
    for _ in 0..<3 { try Data("words".utf8).write(to: dir.appendingPathComponent("." + UUID().uuidString)) }
    precondition(try! files.leftovers().count == kept.count + 5, "A stale stage is still something that is there")
    files.sweep()
    precondition(try! files.leftovers().sorted() == (kept + [folder, link]).sorted())
    precondition(kept.allSatisfy { (try? Data(contentsOf: dir.appendingPathComponent($0))) == Data("kept".utf8) })
    print("Stages OK")
}
try sweptStages()
try folderVault()
try discoverMarkdown()
try storeContract()
try folderContract()
try backupContract()

// Where the window returns after a restart.
let composed = "\u{439}"
let decomposed = "\u{438}\u{306}"
precondition(composed == decomposed && Exact(composed) != Exact(decomposed))
precondition(Set([Exact(composed), Exact(decomposed), Exact(composed)]).count == 2)
let suite = ProcessInfo.processInfo.environment["AXONORY_TEST_SUITE"] ?? "com.ifyou.axonory.test.place.\(UUID())"
let settings = UserDefaults(suiteName: suite)!
defer { settings.removePersistentDomain(forName: suite) }
let places = [
    Place(route: .inbox, pick: .card("a")), Place(route: .problems), Place(route: .loose, pick: .card("b"), source: true),
    Place(route: .notes(Exact(decomposed))), Place(route: .project(Exact(composed))),
    Place(route: .folder(Exact("")), pick: .folder(Exact("Проекты"))),
    Place(route: .folder(Exact("Проекты/Сад")), pick: .note(Exact("Проекты/Сад/\(decomposed).md"))),
]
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

// A rename keeps the same directory fingerprint. The native lock also refuses a separate open descriptor.
do {
    let locks = DeviceLocks { root }
    let id = UUID().uuidString.lowercased()
    let owner = VaultSession(locks: locks)
    let other = VaultSession(locks: locks)
    let start = root.appendingPathComponent("owner-test")
    let moved = root.appendingPathComponent("owner-moved")
    try FileManager.default.createDirectory(at: start, withIntermediateDirectories: false)
    try owner.reserve(id, start)
    precondition(locks.acquire(key: "id/" + id) == nil)
    try FileManager.default.moveItem(at: start, to: moved)
    do {
        try other.reserve(UUID().uuidString.lowercased(), moved)
        preconditionFailure("An occupied folder admitted a second owner")
    } catch is Refusal {}
    owner.close()
    try other.reserve(id, moved)
    other.close()
}
