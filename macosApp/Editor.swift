import SwiftUI
import VaultCore

/// A new vault may start with a copy of the private one that is open.
enum Selection { case restore, demo, sample, folder(URL), working(String), create(URL, copy: Bool), open(URL) }
enum Column: Hashable { case sidebar, list, detail }

private func supportFolder() throws -> URL {
    try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                appropriateFor: nil, create: true)
        .appendingPathComponent(Bundle.main.bundleIdentifier!, isDirectory: true)
}

private func workingRoots() throws -> URL {
    let roots = try supportFolder().appendingPathComponent("Working")
    try FileManager.default.createDirectory(at: roots, withIntermediateDirectories: true,
                                            attributes: [.posixPermissions: 0o700])
    close(try directory(roots.path))
    return roots
}

private let erased = ".deleted"

private func localRoots() throws -> URL { try supportFolder().appendingPathComponent("Folders") }

/// A private vault disappears at once or not at all, never by halves.
private func eraseVault(_ id: String) throws {
    guard UUID(uuidString: id)?.uuidString.lowercased() == id else { throw CocoaError(.fileNoSuchFile) }
    let roots = try workingRoots(), gone = roots.appendingPathComponent(id + erased)
    try FileManager.default.moveItem(at: roots.appendingPathComponent(id), to: gone)
    try? FileManager.default.removeItem(at: gone)
}

private func workingIDs() throws -> [String] {
    let fs = FileManager.default, roots = try workingRoots()
    // What an interrupted removal has left.
    for name in try fs.contentsOfDirectory(atPath: roots.path) where name.hasSuffix(erased) {
        try? fs.removeItem(at: roots.appendingPathComponent(name))
    }
    return try fs.contentsOfDirectory(atPath: roots.path).filter {
        UUID(uuidString: $0) != nil && fs.fileExists(atPath: roots.appendingPathComponent($0 + "/index").path)
    }.sorted()
}

/// The text behind a task card. Properties wait while the file has something unresolved.
struct Details {
    enum Obstacle { case draft, conflict }
    let id: String
    let text: String
    let obstacle: Obstacle?
}

/// What is known about the newest text and its draft on the disk.
enum Keeping { case settled, writing, written, restored, failed }

/// How a thought should be filed. Kept for every row until it leaves the Inbox.
struct Review {
    var kind = Classification.task
    var project: Exact?
    var title = ""
    var priority: Priority?
}

/// An unconfirmed capture. The text stays in the form.
struct Unsent {
    let text: String
    let reason: String
    /// The note that keeps the vault from being read.
    var path: String?
    /// The Inbox already holds a note with the key of this thought.
    var present = false
}

/// An opened vault. The key is its UUID, or "demo" for the bundled notes.
private struct Connection {
    let key: String
    let browser: Browser
    let report: String
}

/// Nil means that no vault has been chosen on this Mac yet.
private func connect(_ selection: Selection, from old: Browser?) throws -> Connection? {
    let roots = try workingRoots()
    let drafts = try supportFolder().appendingPathComponent("Drafts")
    let locals = try localRoots()
    let fs = FileManager.default
    var links = FolderLink.all()
    func attach(_ vault: WorkingVault, _ url: URL, _ report: String) -> Connection {
        links[vault.identity] = FolderLink(url)
        FolderLink.store(links)
        return Connection(key: vault.identity, browser: WorkingBrowser(vault, folder: url), report: report)
    }
    let key: String
    switch selection {
    case .create(let url, let copy):
        let source = copy ? (old as? WorkingBrowser)?.vault : nil
        guard !copy || source != nil else { throw CocoaError(.fileReadUnknown) }
        let (vault, folder, report) = try FolderFiles.create(at: url, drafts: locals, from: source)
        return attach(vault, folder, report)
    case .open(let url):
        let (vault, folder) = try FolderFiles.open(url, drafts: locals)
        // Two folders with one identity would share drafts and revisions.
        if let known = links[vault.identity]?.url, !FolderFiles.same(known, folder),
           let (twin, _) = try? FolderFiles.open(known, drafts: locals), twin.identity == vault.identity {
            throw Refusal(text: "Это копия хранилища, которое уже подключено: \((known.path as NSString).abbreviatingWithTildeInPath). Копия не открыта и не изменена.")
        }
        return attach(vault, folder, "")
    case .restore:
        guard let last = UserDefaults.standard.string(forKey: "working") else { return nil }
        key = last
    case .folder, .sample: key = UUID().uuidString.lowercased()
    case .working(let id): key = id
    case .demo: key = Place.demo
    }
    if key == Place.demo {
        return Connection(key: key, browser: try LocalVault(root: demoRoot(), drafts: drafts, demo: true), report: "")
    }
    if let link = links[key] {
        let (vault, folder) = try FolderFiles.open(link.url, drafts: locals)
        guard vault.identity == key else { throw Refusal(text: "По адресу \(link.shown) теперь другое хранилище. Откройте нужную папку заново.") }
        return attach(vault, folder, "")
    }
    guard UUID(uuidString: key)?.uuidString.lowercased() == key else { throw CocoaError(.fileReadUnknown) }
    let root = roots.appendingPathComponent(key)
    let source: ImportSource
    switch selection {
    case .folder(let folder): source = try LocalVault(root: folder, drafts: drafts)
    case .sample: source = Sample.shared
    default:
        return Connection(key: key, browser: WorkingBrowser(try WorkingVault(files: PrivateFiles(root))), report: "")
    }
    try fs.createDirectory(at: root, withIntermediateDirectories: false, attributes: [.posixPermissions: 0o700])
    do {
        let vault = try WorkingVault(files: PrivateFiles(root))
        let report = try vault.initialize(source: source).checked().report
        return Connection(key: key, browser: WorkingBrowser(vault), report: report)
    } catch {
        // A vault that was not filled completely is unusable and must not keep a copy of the data.
        try? fs.removeItem(at: root)
        throw error
    }
}

private struct DraftError: Error {}

/** Only the newest draft waits for the disk. Older ones are replaced before they are written. */
private final class PendingDraft {
    typealias Value = (doc: VaultCore.Document, text: String, revision: Int)
    private let lock = NSLock()
    private var value: Value?
    func put(_ next: Value) { lock.withLock { value = next } }
    func take() -> Value? { lock.withLock { defer { value = nil }; return value } }
}

/// Everything one navigation step reads on the vault queue. The window changes only after all of it succeeded.
private struct Screen {
    var place: Place
    var files = [Item]()
    var branches = [Exact: [Exact]]()
    var doc: VaultCore.Document?
    var result: BoardResult?
    var details: Details?
    var trash: [Trashed]?
}

private func cardDetails(_ store: Browser, _ note: KnowledgeNote) -> Details? {
    guard let doc = try? store.open(note.path) else { return nil }
    var text = doc.source ? "" : doc.body
    let heading = "# " + (note.title ?? "")
    if let first = text.split(separator: "\n", maxSplits: 1, omittingEmptySubsequences: false).first,
       first.trimmingCharacters(in: .whitespacesAndNewlines) == heading { text.removeFirst(first.count) }
    text = text.trimmingCharacters(in: .whitespacesAndNewlines)
    if text.count > 4000 { text = text.prefix(4000) + "…" }
    let draft = doc.source || doc.hasDraft || !doc.initial.utf8.elementsEqual(doc.body.utf8)
    return Details(id: note.version.noteId, text: text, obstacle: doc.conflict ? .conflict : draft ? .draft : nil)
}

/// Child folders of the given folder and of each child, so that disclosure triangles are known in advance.
private func level(_ store: Browser, _ folder: String) throws -> [Exact: [Exact]] {
    func children(_ path: String) throws -> [Exact] {
        try store.list(path).filter(\.directory).map { Exact(Paths.shared.child(folder: path, name: $0.name)) }
    }
    let first = try children(folder)
    var result = [Exact(folder): first]
    for child in first { result[child] = (try? children(child.text)) ?? [] } // it reports the trouble when opened
    return result
}

/// Every level that must be open to show the folder in the sidebar.
private func openBranches(_ store: Browser, to folder: String) throws -> [Exact: [Exact]] {
    var result = try level(store, "")
    for part in folder.isEmpty ? [] : ancestors(folder) + [folder] {
        result.merge(try level(store, part)) { $1 }
    }
    return result
}

final class Editor: ObservableObject {
    @Published private(set) var store: Browser?
    @Published private(set) var vault: String?
    /// Private vaults, then those in folders of the user.
    @Published private(set) var ids = [String]()
    @Published private(set) var links = [String: FolderLink]()
    @Published private(set) var place: Place?
    @Published private(set) var files = [Item]()
    @Published private(set) var branches = [Exact: [Exact]]()
    @Published var expanded = Set<Exact>()
    @Published private(set) var doc: VaultCore.Document? {
        didSet { // the vault queue has nothing to do with the new session yet
            header = doc?.describe()
            stored = doc?.hasDraft ?? false
            compare()
        }
    }
    /// Properties of the open file. Nil for the demo and during a conflict.
    @Published private(set) var header: KnowledgeNote?
    @Published private(set) var draft = "" { didSet { compare() } }
    /// The text is the one in the file. Asked many times for every key, so it is compared only once.
    @Published private(set) var clean = true
    @Published private(set) var keeping = Keeping.settled
    /// The disk holds a draft of the open note.
    @Published private(set) var stored = false
    /// Why the text has not reached its file, although it is safe as a draft.
    @Published private(set) var unsaved: String?
    /// Where the reader was in every note opened since the vault was chosen.
    var marks = [Exact: Mark]()
    /// The place in the text while the whole file is shown.
    private var aside: Mark?
    @Published private(set) var message = ""
    @Published private(set) var busy = false
    /// Typing stays possible while a save runs.
    @Published private(set) var saving = false
    /// The disk has kept the window waiting long enough to say so.
    @Published private(set) var slow = false
    /// Identity of the text view. A save keeps it, together with the cursor, focus and undo history.
    @Published private(set) var opened = 0
    @Published private(set) var board: Backlog?
    /// Why Inbox and projects cannot be read, and the note that stops them when it is known.
    @Published private(set) var failure: (reason: String, path: String?)?
    @Published private(set) var details: Details?
    /// Nil until the trash is opened, and when it cannot be read.
    @Published private(set) var trash: [Trashed]?
    /// The questions that wait for an answer.
    @Published var removing: Removing?
    @Published var purging: Trashed?
    @Published var loss: VaultLoss?
    /// The message tells about a success, although no vault is open.
    @Published private(set) var parted = false
    @Published var form: Form?
    @Published private(set) var refusedForm: String?
    @Published private(set) var folders = [Exact("")]
    /// The task that has just left this list, and its new project.
    @Published var moved: (id: String, project: Exact)?
    /// The capture panel is open. The text lives in memory only and outlasts the panel.
    @Published var composing = false
    /// The panel has the keyboard, so commands for the note and the card behind it must wait.
    @Published var typing = false
    /// The panel returns by itself and must not take the keyboard.
    var quiet = false
    @Published var thought = ""
    @Published private(set) var capturing = false
    @Published private(set) var refusal: Unsent?
    @Published var reviews = [String: Review]()
    /// Why the last command of a card was not confirmed.
    @Published private(set) var trouble: (id: String, text: String)?
    /// A column that should receive the keyboard once the window shows the new state.
    @Published var wanted: Column?

    private var controller: BoardController?
    private var last = [Int: Place]()
    private var receiver: Exact?
    private var waiting: (() -> Void)?
    /// What the running step has done to the open note before the window knows it. Belongs to the vault queue.
    /// A settled conflict needs no draft any more.
    private var outcome: (doc: VaultCore.Document, settled: Bool)?
    private let pending = PendingDraft()
    private let queue = DispatchQueue(label: "vault", qos: .userInitiated)
    private var revision = 0
    private var strokes = 0

    var working: Bool { controller != nil }
    /// The folder of the open vault. Nil for a private one.
    var location: URL? { (store as? WorkingBrowser)?.folder }

    func name(_ id: String) -> String { links[id]?.name ?? WorkingBrowser.name(id) }

    /// VoiceOver says it. Tests listen instead.
    var speaks: (String) -> Void = { AccessibilityNotification.Announcement($0).post() }
    private var spoken = false

    private func announce(_ text: String) {
        spoken = true
        speaks(text)
    }

    private func compare() {
        let next = same(draft, doc?.body ?? "")
        if next != clean { clean = next }
        if next, unsaved != nil, doc?.conflict != true { unsaved = nil } // nothing is left to save
    }

    var idle: Bool { !busy || saving || capturing }
    /// The draft cannot be written, so leaving the editor needs an explicit choice.
    var stuck: Bool { keeping == .failed }
    var canSave: Bool { doc != nil && !busy && !clean && doc?.conflict != true }
    /// An open note of a working vault without unsaved text or an unresolved conflict.
    var settledNote: Bool { working && !busy && clean && doc != nil && doc?.conflict != true }

    init() {
        select(.restore)
        NotificationCenter.default.addObserver(forName: NSApplication.willTerminateNotification,
                                               object: nil, queue: nil) { [queue] _ in queue.sync {} }
    }

    // MARK: Vault queue

    private func perform<T>(_ work: @escaping () throws -> T, failed: @escaping () -> Void = {},
                            apply: @escaping (T) -> Void) {
        guard !busy else { return }
        busy = true
        message = ""
        parted = false
        revision += 1
        let turn = revision
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
            if self.busy, self.revision == turn { self.slow = true }
        }
        queue.async {
            self.outcome = nil
            let result = Result { try work() }
            DispatchQueue.main.async {
                self.busy = false
                self.slow = false
                self.saving = false
                self.capturing = false
                self.spoken = false
                switch result {
                case .success(let value): apply(value)
                case .failure(let error):
                    if error is DraftError {
                        self.lose()
                    } else if error is Refusal || (error as NSError).domain == "Vault" {
                        self.message = error.localizedDescription
                    } else if (error as? CocoaError)?.code == .fileWriteFileExists {
                        self.message = "Для экспорта выберите пустую папку."
                    } else {
                        self.message = "Проверьте доступ, имя, UTF-8 и черновик. Запись не подтверждена."
                    }
                    failed()
                }
                if !self.message.isEmpty, !self.spoken { self.announce(self.message) } // the window shows it as text only
                let next = self.waiting
                self.waiting = nil
                if !self.stuck { next?() }
            }
        }
    }

    /// Fast arrow keys select faster than the disk answers. Only the newest choice is carried out.
    private func navigate(_ step: @escaping () -> Void) {
        guard busy else { return step() }
        let from = vault
        waiting = { if self.vault == from { step() } }
    }

    /// Runs a step after the choices that are still on their way.
    func afterwards(_ step: @escaping () -> Void) {
        guard busy else { return step() }
        let from = vault, first = waiting
        waiting = {
            guard self.vault == from else { return }
            first?()
            self.afterwards(step)
        }
    }

    private func transition<T>(_ work: @escaping () throws -> T, failed: @escaping () -> Void = {},
                               apply: @escaping (T) -> Void) {
        guard !busy else { return }
        PlainText.finish()
        // A text without edits and without a draft has nothing to lose, even if the disk is out of reach.
        let old = clean && !stored && keeping == .settled ? nil : doc, text = draft
        var kept = old == nil
        func settle() {
            guard kept, old != nil else { return }
            if stuck || keeping == .writing { keeping = clean ? .settled : .written }
            stored = old?.hasDraft ?? false
            compare()
        }
        perform({
            guard old?.checkpoint(value: text) != false else { throw DraftError() }
            kept = true
            return try work()
        }, failed: { settle(); failed() }) { settle(); apply($0) }
    }

    /// The last chance to write the newest text. Waits for the vault queue, never for the main one,
    /// which may be busy with quitting itself.
    func leave() -> Bool {
        PlainText.finish()
        guard let doc, !clean || saving || stuck else { return true }
        let text = draft, late = busy
        let ok = queue.sync { () -> Bool in
            guard late, let last = outcome else { return doc.checkpoint(value: text) }
            return last.settled || last.doc.checkpoint(value: text)
        }
        if !ok { lose() }
        return ok
    }

    private func lose() {
        keeping = .failed
        announce("Черновик не записан. Редактор остался открытым.")
    }

    // MARK: Places

    /// Reads a place. A lenient read, used after a restart, settles for the folder or the Inbox.
    private static func read(_ store: Browser, _ controller: BoardController?, _ place: Place, board: Backlog? = nil,
                             rescan: Bool, lenient: Bool = false, whole: Bool = false) throws -> Screen {
        func open(_ path: String) throws -> VaultCore.Document {
            guard whole, let vault = (store as? WorkingBrowser)?.vault else { return try store.open(path) }
            return try vault.readSource(path: path).checked().document!
        }
        var screen = Screen(place: place)
        if rescan { screen.result = controller?.show(project: place.project, change: nil) }
        switch place.route {
        case .folder(let folder):
            do { screen.files = try store.list(folder.text) } catch {
                guard lenient, !folder.text.isEmpty else { throw error }
                return try read(store, controller, Place(route: .folder(Exact(""))), rescan: rescan)
            }
            if case .note(let path) = place.pick {
                screen.doc = lenient ? try? store.open(path.text) : try store.open(path.text)
                if screen.doc == nil { screen.place.pick = nil }
            }
            screen.branches = try openBranches(store, to: folder.text)
        case .project, .inbox, .problems, .trash:
            if place.route == .trash { screen.trash = controller?.trash().items }
            screen.branches = try openBranches(store, to: "")
            if case .card(let id) = place.pick, let note = (screen.result?.board ?? board)?.note(id: id) {
                if place.source { screen.doc = lenient ? try? open(note.path) : try open(note.path) }
                if screen.doc == nil, place.project != nil { screen.details = cardDetails(store, note) }
            }
            screen.place.source = screen.doc != nil
        }
        return screen
    }

    private func show(_ screen: Screen) {
        if screen.place.route != place?.route { moved = nil }
        if screen.place != place { trouble = nil }
        details = screen.details
        trash = screen.trash
        if let result = screen.result { accept(result) }
        branches.merge(screen.branches) { $1 }
        files = screen.files
        // Unsaved text stays in sight even when its file has left the list.
        let loose = screen.doc.map { $0.conflict || !same($0.initial, $0.body) } ?? false
        place = screen.place.source && loose ? screen.place : settled(screen.place)
        let doc = place?.pick == nil ? nil : screen.doc
        show(doc, doc?.notice?.text ?? "")
        if let result = screen.result, screen.doc == nil, result.board != nil { message = result.message }
        if case .folder(let folder) = screen.place.route { expanded.formUnion(ancestors(folder.text).map(Exact.init)) }
        remember()
    }

    /// A project or card may be gone after a command or an external change.
    private func settled(_ place: Place) -> Place {
        guard let board else { return place }
        var place = place
        if case .project(let name) = place.route, !board.projects.contains(where: { Exact($0) == name }) {
            return Place(route: .inbox)
        }
        if case .problems = place.route, board.problems.isEmpty { return Place(route: .inbox) }
        if case .card(let id) = place.pick {
            let rows = place.route == .trash ? (trash ?? []).map(\.version.noteId) : place.route == .inbox ? board.inbox.map(\.expected.noteId)
                : (board.openTasks + board.doneTasks).map(\.change.expected.noteId)
            if !rows.contains(id) { (place.pick, place.source) = (nil, false) }
        }
        return place
    }

    /// An open source keeps its row while it is in the window.
    private func held(_ place: Place) -> Place {
        let next = settled(place)
        return place.source && doc != nil && next.pick == nil ? place : next
    }

    private func accept(_ result: BoardResult) {
        board = result.board
        failure = result.board == nil ? (result.message, result.problem?.path) : nil
    }

    private func remember() {
        guard let place, let vault else { return }
        if place.route != .problems, place.route != .trash { last[Self.section(place.route)] = place }
        place.store(vault, in: .standard)
    }

    private static func section(_ route: Route) -> Int {
        switch route {
        case .inbox, .problems, .trash: 1
        case .project: 2
        case .folder: 3
        }
    }

    private func show(_ next: VaultCore.Document?, _ text: String = "") {
        let typing = next != nil && PlainText.typing
        if next?.source != true { aside = nil }
        doc = next
        draft = next?.initial ?? ""
        strokes += 1
        keeping = clean ? .settled : .restored
        unsaved = nil
        tell(text)
        opened += 1
        if typing, wanted == nil { wanted = .detail } // the new text view takes over the keyboard
    }

    /// The window shows a conflict and a restored draft by itself.
    private func tell(_ notice: String) {
        let shown = doc?.version != nil && (doc?.conflict == true || !clean)
        message = shown ? "" : notice
        if doc?.conflict == true { announce(notice) }
    }

    func go(_ route: Route, _ pick: Pick? = nil, focus: Column? = nil) {
        // The same row again leaves the source open.
        go(Place(route: route, pick: pick, source: place?.source == true && place?.route == route && place?.pick == pick), focus: focus)
    }

    private func go(_ next: Place, focus: Column?, then: @escaping () -> Void = {}) {
        let route = next.route
        navigate { [self] in
            guard let store else { return }
            guard next != place else {
                if let focus { wanted = focus }
                return then()
            }
            let controller = controller, board = board
            // Entering a list reads committed files again. Moving inside it does not.
            let rescan = place?.route != route && Self.section(route) != 3
            transition({ try Self.read(store, controller, next, board: board, rescan: rescan) }) {
                self.show($0)
                if let focus { self.wanted = focus }
                then()
            }
        }
    }

    /// A card and the text of its file are two views of the same row.
    func flip() {
        guard flips, var next = place else { return }
        next.source.toggle()
        go(next, focus: .detail)
    }

    var flips: Bool {
        guard working, !busy, let place, place.route != .trash, case .card = place.pick else { return false }
        return !place.source || settled(place).pick != nil
    }

    /// Menu commands return to the last place of a section.
    func open(section: Int) {
        guard working || section == 3 else { return }
        let first = board?.projects.first.map { Route.project(Exact($0)) }
        let start: Route? = section == 1 ? .inbox : section == 2 ? first : .folder(Exact(""))
        guard let next = last[section] ?? start.map({ Place(route: $0) }) else { return }
        go(next, focus: .list)
    }

    /// Reads the current lists and the open note again. Unsaved text comes back from its draft and may turn out to be in conflict.
    func reload() {
        guard let store, let place, !busy else { return }
        PlainText.finish()
        var lists = place // the open note is read separately
        if case .note = place.pick { lists.pick = nil }
        lists.source = false
        trouble = nil
        let controller = controller, doc = doc, own = !clean, text = draft
        transition({ () -> (Screen, VaultCore.Document?) in
            let screen = try Self.read(store, controller, lists, rescan: true)
            guard let doc else { return (screen, nil) }
            let source = doc.source ? (store as? WorkingBrowser)?.vault : nil
            func again() -> VaultCore.Document? { source.map { $0.readSource(path: doc.id.path).document } ?? (try? store.open(doc.id.path)) }
            let fresh = again()
            // The file is gone, and only this session still knows its header. A draft that differs keeps both.
            guard let found = fresh, found.missing, !found.hasDraft, !doc.missing,
                  doc.checkpoint(value: text + "\n") else { return (screen, fresh) }
            return (screen, again())
        }) { screen, fresh in
            if let result = screen.result { self.accept(result) }
            self.files = screen.files
            self.details = screen.details
            self.trash = screen.trash
            self.branches.merge(screen.branches) { $1 }
            if place.source, !own, self.settled(place).pick == nil { self.show(nil) }
            self.place = self.held(place)
            self.remember()
            guard let fresh, self.doc != nil else { return }
            if fresh.missing, fresh.hasDraft || !self.draft.isEmpty {
                // The window may hold the last copy of a deleted file.
                self.doc = fresh
                self.unsaved = nil
                self.keepDraft(fresh)
                self.tell(fresh.notice?.text ?? "")
            } else if fresh.initial.utf8.elementsEqual(self.draft.utf8) {
                self.doc = fresh // the same text keeps the cursor
                self.unsaved = nil
                self.tell(fresh.notice?.text ?? "")
            } else {
                self.show(fresh, fresh.notice?.text ?? "")
            }
        }
    }

    func expand(_ folder: Exact, _ open: Bool) {
        guard open else { expanded.remove(folder); return }
        expanded.insert(folder)
        guard let store, let vault else { return }
        queue.async {
            guard let found = try? level(store, folder.text) else { return }
            DispatchQueue.main.async { if self.vault == vault { self.branches.merge(found) { $1 } } }
        }
    }

    // MARK: Vaults

    /// The thought in the panel lives in memory only.
    func leavesThought() -> Bool {
        guard !blank else { return true }
        if discards() { return true }
        composing = !blank // it may have been sent behind the question
        return false
    }

    /// Asks before the text is lost. Tests answer for the user.
    var discards: () -> Bool = {
        let alert = NSAlert()
        alert.messageText = "Мысль не отправлена в Inbox"
        alert.informativeText = "Если продолжить, её текст исчезнет."
        alert.addButton(withTitle: "Остаться")
        alert.addButton(withTitle: "Не сохранять").hasDestructiveAction = true
        return alert.runModal() == .alertSecondButtonReturn
    }

    func select(_ selection: Selection) {
        if case .working(let id) = selection, id == vault { return }
        if case .demo = selection, vault == Place.demo { return }
        guard !busy, leavesThought() else { return }
        let left = thought, old = store
        var known: [String]?
        transition({ () -> (Connection, BoardController?, Screen)? in
            known = try workingIDs()
            guard let next = try connect(selection, from: old) else { return nil }
            known = try workingIDs()
            let controller = (next.browser as? WorkingBrowser).map { BoardController(store: $0.vault.store) }
            let start = Place(route: controller == nil ? .folder(Exact("")) : .inbox)
            let place = Place.load(next.key, from: .standard) ?? start
            return (next, controller, try Self.read(next.browser, controller, place, rescan: true, lenient: true))
        }, failed: {
            self.know(known)
            if case .restore = selection, self.message.isEmpty || self.links[UserDefaults.standard.string(forKey: "working") ?? ""] == nil {
                self.message = "Последнее хранилище не открылось. Выберите другое."
            }
        }) { found in
            self.know(known ?? [])
            guard let (next, controller, screen) = found else { return }
            UserDefaults.standard.set(next.key, forKey: "working")
            // A long import leaves time to type another thought. It stays in the form.
            if self.thought.utf8.elementsEqual(left.utf8) { self.thought = "" }
            if self.thought.isEmpty { self.composing = false }
            self.clearVault()
            self.board = nil
            self.failure = nil
            self.controller = controller
            self.store = next.browser
            self.vault = next.key
            self.show(screen)
            self.wanted = .list
            if !next.report.isEmpty { self.message = next.report }
            if case .open = selection, let board = self.board, let folder = self.location, self.message.isEmpty {
                self.message = "Хранилище открыто: " + (folder.path as NSString).abbreviatingWithTildeInPath + ". " + board.summary
                self.announce(self.message)
            }
        }
    }

    func askVaultRemoval(_ id: String) {
        let link = links[id], open = id == vault, name = name(id)
        // The draft of the open note is written before anything is counted.
        transition({ () -> VaultLoss in
            let local = try localRoots().appendingPathComponent(id)
            let drafts = ((try? FileManager.default.contentsOfDirectory(atPath: local.path)) ?? []).filter { $0.hasSuffix(".draft") }
            let root = try workingRoots().appendingPathComponent(id)
            let contents = link == nil ? (try? PrivateFiles(root)).flatMap { WorkingVault(files: $0).contents() } : nil
            return VaultLoss(id: id, name: name, link: link, contents: contents, drafts: drafts.count, open: open)
        }) { self.loss = $0 }
    }

    /// A vault in a folder is only forgotten. Its files are never touched, its drafts wait on this Mac.
    func removeVault(_ loss: VaultLoss) {
        self.loss = nil
        guard !busy, !loss.open || leavesThought() else { return }
        transition({ () -> [String] in
            if loss.link == nil { try eraseVault(loss.id) } else {
                var links = FolderLink.all()
                links[loss.id] = nil
                FolderLink.store(links)
            }
            return try workingIDs()
        }) { found in
            let settings = UserDefaults.standard
            if settings.string(forKey: "working") == loss.id { settings.removeObject(forKey: "working") }
            if loss.link == nil { settings.removeObject(forKey: "place." + loss.id) }
            self.know(found)
            if loss.open { self.leaveVault() }
            self.message = loss.link.map { "Хранилище отключено. Файлы остались в папке \($0.shown)." } ?? "Хранилище удалено"
            self.announce(self.message)
        }
    }

    private func leaveVault() {
        show(nil)
        (store, vault, controller, place, board, failure, trash, details) = (nil, nil, nil, nil, nil, nil, nil, nil)
        clearVault()
        files = []
        thought = ""
        composing = false
        parted = true
    }

    /// Nothing that belongs to one vault may reach the next.
    private func clearVault() {
        refusal = nil
        reviews = [:]
        trouble = nil
        receiver = nil
        form = nil
        folders = [Exact("")]
        marks = [:]
        moved = nil
        branches = [:]
        expanded = []
        last = [:]
    }

    private func know(_ found: [String]?) {
        links = FolderLink.all()
        if let found { ids = found + links.keys.sorted { (name($0), $0) < (name($1), $1) } }
    }

    /// The name and the place are chosen together, as for any new document.
    func createVault(copy: Bool = false) {
        guard !busy else { return }
        let panel = NSSavePanel()
        panel.title = copy ? "Копия хранилища в папке" : "Новое хранилище"
        panel.message = "Axonory создаст папку с этим именем. Сохранённые заметки будут лежать в ней обычными файлами Markdown."
        panel.nameFieldLabel = "Имя:"
        panel.nameFieldStringValue = "Мои заметки"
        panel.prompt = "Создать"
        panel.directoryURL = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first
        guard panel.runModal() == .OK, let url = panel.url else { return }
        select(.create(url, copy: copy))
    }

    /// The same files again, for example after the app was removed.
    func openVault() {
        guard !busy else { return }
        let panel = NSOpenPanel()
        panel.message = "Выберите папку хранилища, созданную в Axonory."
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.allowsMultipleSelection = false
        panel.prompt = "Открыть"
        guard panel.runModal() == .OK, let url = panel.url else { return }
        select(.open(url))
    }

    func choose(export: Bool = false) {
        guard !busy else { return }
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.allowsMultipleSelection = false
        panel.canCreateDirectories = export
        panel.prompt = export ? "Экспорт в пустую папку" : "Импорт"
        guard panel.runModal() == .OK, let url = panel.url else { return }
        guard export else { select(.folder(url)); return }
        guard let working = store as? WorkingBrowser else { return }
        perform({
            let target = try LocalVault(root: url, drafts: supportFolder().appendingPathComponent("Drafts"))
            guard try target.childrenAt(folder: "").isEmpty else { throw CocoaError(.fileWriteFileExists) }
            return try working.vault.exportTo(target: target).checked().report
        }) { self.message = $0.isEmpty ? "Экспорт завершён" : "Экспорт завершён не полностью. " + $0 }
    }

    // MARK: Inbox

    private var blank: Bool { thought.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    var canCapture: Bool { working && !busy && !blank }
    /// The same text goes again under the same key, so it cannot become a duplicate.
    var repeating: Bool { refusal.map { $0.text.utf8.elementsEqual(thought.utf8) } ?? false }

    func forget() {
        thought = ""
        refusal = nil
        composing = false
    }

    /// Leaves the window alone: the open note keeps its text, cursor and undo history.
    func capture() {
        guard canCapture, let store, let controller, let place else { return }
        let command = controller.capture(text: thought)
        capturing = true
        perform({ () -> (Bool, Bool, BoardResult, [Item]?) in
            var result = controller.show(project: place.project, change: command)
            let captured = result.captured
            if result.board == nil { result = controller.show(project: place.project, change: nil) }
            let present = result.board?.note(id: command.noteId) != nil
            guard case .folder(let folder) = place.route else { return (captured, present, result, nil) }
            return (captured, present, result, try? store.list(folder.text))
        }) { captured, present, result, files in
            self.accept(result)
            if let files { self.files = files }
            self.place = self.held(place)
            self.remember()
            if captured {
                self.refusal = nil
                if self.thought.utf8.elementsEqual(command.text.utf8) { self.forget() }
            } else {
                self.refusal = Unsent(text: command.text, reason: self.failure?.reason ?? (present
                    ? "Похоже, мысль уже записана. Проверьте Inbox. Повтор не создаст вторую запись."
                    : "Проверьте Inbox перед повтором. Если изменить текст, он будет отправлен как новая мысль."),
                    path: self.failure?.path, present: present)
                if !self.composing { // hidden meanwhile, so the keyboard is needed elsewhere
                    self.quiet = true
                    self.composing = true
                }
            }
            self.announce(captured ? "Добавлено в Inbox" : "Запись не подтверждена")
        }
    }

    /// Projects with a single valid description. The core offers them and checks again.
    func receiving(_ project: Exact) -> Version? {
        board?.destinations.first { $0.project.map(Exact.init) == project }?.version
    }

    var receivers: [Exact] { (board?.destinations ?? []).compactMap { $0.project.map(Exact.init) } }

    /// The project of the previous record is the likely one for the next.
    func review(_ id: String) -> Review {
        let known = receivers
        var review = reviews[id] ?? Review(project: receiver.flatMap { known.contains($0) ? $0 : nil } ?? (known.count == 1 ? known[0] : nil))
        if let project = review.project, !known.contains(project) { review.project = nil }
        return review
    }

    /// Nil while something is missing.
    func command(for id: String) -> Triage? {
        let review = review(id)
        guard let board, let row = board.inbox.first(where: { $0.expected.noteId == id }),
              let name = review.project,
              let project = receiving(name),
              !review.title.trimmingCharacters(in: .whitespaces).isEmpty else { return nil }
        return Triage(expected: row.expected, project: project, kind: review.kind, title: review.title,
                      priority: review.kind == .task ? review.priority : nil)
    }

    /// Files the thought and moves on to the next one.
    func triage(_ id: String) {
        guard !busy, place?.pick == .card(id), let command = command(for: id), let rows = board?.inbox.map(\.expected.noteId),
              let index = rows.firstIndex(of: id) else { return }
        guard !locked else { return }
        let review = review(id)
        let next = index + 1 < rows.count ? rows[index + 1] : index > 0 ? rows[index - 1] : nil
        trouble = nil
        run(command, to: Place(route: .inbox, pick: next.map(Pick.card))) { [self] rejected in
            if rejected {
                if failure != nil {
                    message = "Запись не разобрана. Поля сохранены."
                } else if place?.pick == .card(id) {
                    if doc == nil { message = "" } // the source has no place for the reason
                    trouble = (id, "Проверьте заголовок и проект. Если у записи есть черновик, сохраните его в исходнике. "
                        + "Если она изменилась, здесь уже новая версия.")
                    wanted = .detail
                } else {
                    reviews[id] = nil
                    message = "Записи больше нет в Inbox. Возможно, она уже разобрана. Проверьте проект."
                    wanted = .list
                }
                announce("Запись не разобрана")
            } else {
                reviews[id] = nil
                receiver = review.project
                wanted = place?.pick == nil ? .list : .detail
                let result = review.kind == .task ? "Задача добавлена в" : "Заметка добавлена в"
                message = "\(result) «\(review.project?.text ?? "")»"
                announce(message)
            }
        }
    }

    // MARK: Workflow

    /// Opens the file behind a card.
    func reveal(_ id: String) {
        guard let path = board?.note(id: id)?.path else { return }
        go(.folder(Exact(Paths.shared.parent(path: path))), .note(Exact(path)), focus: .detail)
    }

    /// The selected task.
    var task: KnowledgeNote? {
        guard case .project = place?.route, case .card(let id) = place?.pick else { return nil }
        return board?.note(id: id)
    }

    /// Known only for the selected task. The core refuses the others.
    func locks(_ note: KnowledgeNote) -> Bool {
        details?.id == note.version.noteId && details?.obstacle != nil || locked && place?.pick == .card(note.version.noteId)
    }

    /// The open source holds something unresolved.
    var locked: Bool { doc != nil && (!clean || doc?.conflict == true) }

    func set(_ note: KnowledgeNote, status: TaskStatus) {
        if note.status != status { change(note, ChangeStatus(expected: note.version, target: status)) }
    }

    func set(_ note: KnowledgeNote, priority: Priority) {
        if note.priority != priority { change(note, ChangePriority(expected: note.version, target: priority)) }
    }

    func toggle(_ note: KnowledgeNote) { set(note, status: note.status == .done ? .open : .done) }

    /// The same command for the card, the menus and a drop on a project.
    @discardableResult
    func assign(_ id: String, to project: Exact) -> Bool {
        guard !busy, let board, let place, let note = board.note(id: id), note.project.map(Exact.init) != project,
              let target = receiving(project) else { return false }
        var next = place
        let rows = (board.openTasks + board.doneTasks).map(\.change.expected.noteId)
        if place.pick == .card(id), let index = rows.firstIndex(of: id) {
            next.pick = (index + 1 < rows.count ? rows[index + 1] : index > 0 ? rows[index - 1] : nil).map(Pick.card)
            next.source = false
        }
        change(note, AssignProject(expected: note.version, project: target), to: next) { [self] in
            // A project without a description is gone together with its last task.
            guard self.place?.route == place.route else { return go(.project(project), .card(id), focus: .list) }
            moved = (id, project)
            wanted = .list
        }
        return true
    }

    private func change(_ note: KnowledgeNote, _ command: WorkflowCommand, to next: Place? = nil,
                        done: @escaping () -> Void = {}) {
        guard !busy else { return }
        let id = note.version.noteId
        trouble = nil
        moved = nil
        run(command, to: next) { [self] rejected in
            guard rejected else {
                announce("Изменение сохранено")
                return done()
            }
            if place?.pick == .card(id), failure == nil {
                trouble = (id, "Показаны значения из файла. Если у задачи есть черновик, сначала сохраните его.")
                if doc == nil { message = "" } // the source has no place for the reason
            }
            announce("Изменение не подтверждено")
        }
    }

    /// Runs one command. The window moves to the next place only when the core has confirmed it.
    func run(_ change: WorkflowCommand, to next: Place? = nil, done: @escaping (_ rejected: Bool) -> Void = { _ in },
             failed: @escaping () -> Void = {}) {
        guard let store, let controller, let place else { return }
        let next = next ?? place, whole = doc?.source == true && next == place
        transition({ () -> (BoardResult, Bool, Screen?) in
            var result = controller.show(project: next.project, change: change)
            let rejected = !result.confirmed
            if result.board == nil { result = controller.show(project: place.project, change: nil) }
            // The command is over by now. Trouble with the lists must not look like its failure.
            var screen = try? Self.read(store, controller, rejected ? place : next, board: result.board,
                                        rescan: false, lenient: true, whole: whole)
            screen?.result = result
            return (result, rejected, screen)
        }, failed: failed) { result, rejected, screen in
            if rejected, self.doc != nil {
                self.accept(result) // the open note stays as it is, together with its cursor
            } else if let screen {
                self.show(screen)
            } else {
                self.accept(result)
                self.message = "Не удалось обновить список. Перечитайте хранилище."
            }
            if rejected { self.message = "Изменение не подтверждено. Проверьте актуальные свойства и черновик." }
            done(rejected)
        }
    }

    // MARK: Trash

    /// A question is open, so the commands of the window behind it must wait.
    var asking: Bool { form != nil || removing != nil || purging != nil || loss != nil }

    /// What the delete command takes: the open note or the selected card, once nothing in it is unsaved.
    var deletable: Version? {
        guard working, !busy else { return nil }
        switch place?.route {
        case .folder: return settledNote ? doc?.version : nil
        case .inbox, .project:
            guard !locked, case .card(let id) = place?.pick, let note = board?.note(id: id), !locks(note) else { return nil }
            return note.version
        default: return nil
        }
    }

    /// The only description of a project. Several must be sorted out as files.
    func description(_ project: Exact) -> Version? { board?.description(project: project.text)?.version }

    /// The question names what a deletion touches, so the lists are read first.
    func askDelete(_ version: Version?) {
        guard let version, let controller, let place, !busy else { return }
        transition({ controller.show(project: place.project, change: nil) }) { result in
            guard let board = result.board else { return self.message = result.message }
            self.accept(result)
            guard let note = board.note(id: version.noteId), note.version == version else {
                self.message = "Файл изменился. Выберите его заново."
                return
            }
            let thought = note.inboxPreview?.components(separatedBy: .newlines)
                .map { $0.trimmingCharacters(in: .whitespaces) }.first { !$0.isEmpty }
            self.removing = Removing(version: version, title: note.title ?? (note.type == "project" ? note.project : nil)
                ?? thought ?? version.address.name, impact: board.impact(noteId: version.noteId))
        }
    }

    func delete(moving target: KnowledgeNote? = nil) {
        guard let removing, let board, var next = place, !busy else { return }
        let id = removing.version.noteId
        self.removing = nil
        if let project = removing.impact?.project, next.route == .project(Exact(project)) {
            next = Place(route: .project(Exact(target?.project ?? project)))
        } else if next.pick == .card(id) {
            next = after(id, next.route == .inbox ? board.inbox.map(\.expected.noteId)
                : (board.openTasks + board.doneTasks).map(\.change.expected.noteId), next)
        } else if case .note(let path) = next.pick, path == Exact(removing.version.address.path) {
            next.pick = nil
        }
        remove(Delete(expected: removing.version, target: target?.version), to: next) { self.reviews[id] = nil }
    }

    func restore(_ item: Trashed) { leaveTrash(item, Restore(expected: item.version)) }
    func purge(_ item: Trashed) {
        purging = nil
        leaveTrash(item, Purge(expected: item.version))
    }

    private func leaveTrash(_ item: Trashed, _ command: Removal) {
        guard let place else { return }
        remove(command, to: after(item.version.noteId, (trash ?? []).map(\.version.noteId), place))
    }

    /// The neighbour of a row that is about to leave the list.
    private func after(_ id: String, _ rows: [String], _ place: Place) -> Place {
        guard let index = rows.firstIndex(of: id) else { return place }
        return Place(route: place.route, pick: (index + 1 < rows.count ? rows[index + 1] : index > 0 ? rows[index - 1] : nil).map(Pick.card))
    }

    private func remove(_ command: Removal, to next: Place, done: @escaping () -> Void = {}) {
        guard let store, let controller, let place else { return }
        trouble = nil
        moved = nil
        transition({ () -> (Removed, Screen?) in
            let removed = controller.remove(project: next.project, command: command)
            // The command is over by now. Trouble with the lists must not look like its failure.
            var screen = try? Self.read(store, controller, removed.done ? next : place, board: removed.result.board,
                                        rescan: false, lenient: true)
            screen?.result = removed.result
            return (removed, screen)
        }) { removed, screen in
            if !removed.done, self.doc != nil {
                self.accept(removed.result) // the open note stays as it is, together with its cursor
            } else if let screen {
                self.show(screen)
            } else {
                self.show(nil)
                self.place?.pick = nil
                self.accept(removed.result)
            }
            if removed.done {
                done()
                self.wanted = .list
            }
            self.message = removed.message
            self.announce(self.message)
        }
    }

    // MARK: Text

    func edit(_ text: String, session: Int) {
        guard let doc, idle, session == opened, !same(text, draft) else { return }
        draft = text
        message = ""
        if !saving { keepDraft(doc) } // otherwise the finished save does it
    }

    private func keepDraft(_ doc: VaultCore.Document) {
        strokes += 1
        if !stuck { keeping = .writing }
        pending.put((doc, draft, strokes))
        queue.async { [pending] in
            guard let next = pending.take() else { return }
            let ok = next.doc.checkpoint(value: next.text), stored = next.doc.hasDraft
            DispatchQueue.main.async {
                guard self.strokes == next.revision else { return }
                self.stored = stored
                self.compare() // the core may have finished an unconfirmed save
                if !ok, !self.stuck { self.announce("Черновик не записан") }
                self.keeping = !ok ? .failed : self.clean ? .settled : .written
            }
        }
    }

    func retryDraft() { transition({}) { self.announce("Черновик записан") } }

    func copyText() {
        PlainText.finish()
        NSPasteboard.general.clearContents()
        message = NSPasteboard.general.setString(draft, forType: .string) ? "Текст скопирован" : "Текст не скопирован"
        announce(message)
    }

    // MARK: Forms

    func propose(_ kind: Form.Kind, title: String = "") {
        guard working, !busy, let vault, let store else { return }
        var next = Form(kind: kind, vault: vault, title: title)
        if case .folder(let folder) = place?.route { next.folder = folder }
        if case .move(let version) = kind {
            next.folder = Exact(Paths.shared.parent(path: version.address.path))
            next.custom = version.address.name
        }
        let known = receivers, current = place?.project.map(Exact.init) ?? receiver
        next.project = current.flatMap { known.contains($0) ? $0 : nil } ?? (known.count == 1 ? known[0] : nil)
        refusedForm = nil
        form = next
        queue.async {
            let found = allFolders(store)
            DispatchQueue.main.async { if self.vault == vault { self.folders = found } }
        }
    }

    func move() { if let version = doc?.version { propose(.move(version)) } }

    /// Dropping a file on a folder opens the same form with the folder filled in.
    @discardableResult
    func move(_ path: Exact, to folder: Exact) -> Bool {
        let home = Exact(Paths.shared.parent(path: path.text))
        guard working, !busy, form == nil, home != folder else { return false }
        go(Place(route: .folder(home), pick: .note(path)), focus: nil) { [self] in
            guard settledNote, doc.map({ Exact($0.id.path) }) == path else {
                message = "Сначала сохраните черновик или разрешите конфликт. Потом заметку можно перенести."
                return announce(message)
            }
            move()
            form?.folder = folder
        }
        return true
    }

    /// An unconfirmed attempt may still have made the file. Its key stops every further attempt.
    func made(_ form: Form) -> KnowledgeNote? { board?.note(id: form.id) }

    func submit(_ form: Form) {
        guard !busy, form.vault == vault, let working = store as? WorkingBrowser, ready(form),
              let destination = Paths.shared.document(vault: working.vault.identity, path: form.path) else { return }
        refusedForm = nil
        moved = nil
        switch form.kind {
        case .task:
            guard let name = form.project, let project = receiving(name), let priority = form.priority else { return }
            finish(form, CreateTask(destination: destination, project: project, title: form.label, priority: priority,
                                    noteId: form.id), Place(route: .project(name), pick: .card(form.id)))
        case .project:
            finish(form, CreateProject(destination: destination, name: form.label, noteId: form.id),
                   Place(route: .project(Exact(form.label))))
        case .note: place(form, in: working, moving: nil)
        case .move(let version): place(form, in: working, moving: version)
        }
    }

    private func finish(_ form: Form, _ command: WorkflowCommand, _ next: Place) {
        run(command, to: next) { [self] rejected in
            if rejected {
                refuse(made(form).map { "Файл уже создан · \($0.path). Повтор не нужен, откройте его." }
                    ?? failure?.reason ?? (problems(in: form).project == nil ? nil : "Проект изменился, пока лист был открыт.") ?? "Создание не подтверждено. Проверьте имя, папку и список файлов перед повтором.")
            } else {
                self.form = nil
                wanted = .list
                announce("Создано")
            }
        } failed: { self.refuse(self.message) }
    }

    private func refuse(_ reason: String) {
        refusedForm = reason
        message = ""
        announce(reason)
    }

    private func place(_ form: Form, in working: WorkingBrowser, moving: Version?) {
        let controller = controller, path = form.path
        transition({ () -> Screen? in
            let free = (try? working.open(path)) == nil
            do {
                _ = try (moving.map { working.vault.rename(version: $0, path: path) }
                    ?? working.vault.create(path: path, text: "")).checked()
            } catch {
                // The confirmation may be lost after the write. A path that was free and is taken now is the answer.
                guard free, (try? working.open(path)) != nil else { throw error }
            }
            let place = Place(route: .folder(Exact(Paths.shared.parent(path: path))), pick: .note(Exact(path)))
            return try? Self.read(working, controller, place, rescan: true)
        }, failed: { self.refuse(self.message) }) {
            self.form = nil
            if let moving { self.marks[Exact(path)] = self.marks[Exact(moving.address.path)] }
            guard let screen = $0 else {
                self.place?.pick = nil
                self.show(nil, "Готово. Не удалось обновить список, перечитайте хранилище.")
                return
            }
            self.show(screen)
            self.message = "Готово"
            self.wanted = .detail
        }
    }

    /// Opens what an unconfirmed attempt has made after all.
    func open(_ note: KnowledgeNote) {
        guard let name = note.project else { return }
        form = nil
        go(.project(Exact(name)), note.type == "task" ? .card(note.version.noteId) : nil, focus: .list)
    }

    // MARK: Text

    /// Switch between the text alone and the whole file with its header.
    func toggleSource() {
        guard let working = store as? WorkingBrowser, let doc else { return }
        let key = Exact(doc.id.path)
        transition({
            let path = doc.id.path
            return try (doc.source ? working.vault.read(path: path) : working.vault.readSource(path: path))
                .checked().document
        }) { target in
            // YAML opens at its beginning. Without it the text returns to its place.
            if doc.source { self.marks[key] = self.aside ?? self.marks[key] }
            self.aside = doc.source ? nil : self.marks[key]
            if !doc.source { self.marks[key] = nil }
            if let target { self.show(target, target.notice?.text ?? "") }
            self.wanted = .detail
        }
    }

    /// Lists around the open note after its file changed. Failure to read them does not undo the change.
    private func surroundings(_ doc: VaultCore.Document) -> () -> ([Item]?, BoardResult?) {
        let store = store, controller = controller
        let project = place?.project
        return { (try? store?.list(doc.id.folder), controller?.show(project: project, change: nil)) }
    }

    private func refresh(_ around: ([Item]?, BoardResult?)) {
        if let items = around.0 { files = items }
        if let result = around.1 { accept(result) }
    }

    /// Keeps the row of a file that has just been written, possibly as a new one.
    private func follow(_ doc: VaultCore.Document?) {
        guard var next = place else { return }
        if case .folder = next.route {
            next.pick = doc.map { .note(Exact($0.id.path)) }
        } else if let id = doc?.version?.noteId {
            next.pick = .card(id)
            // The text may have named another project.
            if let name = next.project, let note = board?.note(id: id), note.type == "task",
               let project = note.project, Exact(project) != Exact(name) { moved = (id, Exact(project)) }
        } else {
            (next.pick, next.source) = (nil, false)
        }
        place = next
        remember()
    }

    func settle(keepMine: Bool, session: Int) {
        guard !busy, session == opened else { return }
        PlainText.finish()
        guard let doc else { return }
        let text = draft, around = surroundings(doc)
        perform({ () -> (Outcome, ([Item]?, BoardResult?)) in
            let result = keepMine ? doc.saveCopy(value: text) : doc.acceptDisk()
            self.outcome = (result.document, result.success)
            return (result, around())
        }) { result, lists in
            self.refresh(lists)
            if result.success {
                self.marks[Exact(result.document.id.path)] = self.marks[Exact(doc.id.path)]
                self.show(result.removed ? nil : result.document, result.message)
                self.follow(self.doc)
            } else {
                self.unsaved = result.message
                if keepMine { self.keeping = result.drafted ? .written : .failed }
            }
            self.announce(result.message)
        }
    }

    /// Gives up the text after the last written draft.
    func discard() {
        guard !busy else { return }
        if place?.source == true { place?.source = false } else { place?.pick = nil }
        show(nil)
        remember()
        reload()
    }

    func save() {
        guard !busy else { return }
        PlainText.finish()
        guard let doc, !clean, !doc.conflict else { return }
        let text = draft, around = surroundings(doc)
        saving = true
        perform({ () -> (Outcome, ([Item]?, BoardResult?)) in
            let result = doc.save(value: text)
            self.outcome = (result.document, false)
            return (result, around())
        }) { result, lists in
            let typed = !self.draft.utf8.elementsEqual(text.utf8)
            self.refresh(lists)
            self.unsaved = nil
            if result.success {
                self.doc = result.document
                self.follow(result.document) // a conflict may have opened a copy
                if !typed { self.draft = result.document.initial }
                self.keeping = .settled
                self.message = result.reply == .saved && !result.draftLeft ? "" : result.message
            } else {
                self.stored = result.document.hasDraft
                self.keeping = result.drafted ? .written : .failed
                if result.drafted, !doc.conflict { self.unsaved = result.message }
            }
            self.announce(result.message)
            if typed, let doc = self.doc { self.keepDraft(doc) }
        }
    }
}
