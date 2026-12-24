import SwiftUI
import VaultCore

enum Selection { case restore, demo, sample, folder(URL), working(String) }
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

private func workingIDs() throws -> [String] {
    let fs = FileManager.default, roots = try workingRoots()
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

/// How a thought should be filed. Kept for every row until it leaves the Inbox.
struct Review {
    var kind = Classification.task
    var project: Exact?
    var title = ""
    var priority: Priority?
}

/// An unconfirmed capture. The text stays in the form.
struct Refusal {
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
private func connect(_ selection: Selection) throws -> Connection? {
    let roots = try workingRoots()
    let drafts = try supportFolder().appendingPathComponent("Drafts")
    let fs = FileManager.default
    let key: String
    switch selection {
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

private func announce(_ text: String) { AccessibilityNotification.Announcement(text).post() }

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
    @Published private(set) var ids = [String]()
    @Published private(set) var place: Place?
    @Published private(set) var files = [Item]()
    @Published private(set) var branches = [Exact: [Exact]]()
    @Published var expanded = Set<Exact>()
    @Published private(set) var doc: VaultCore.Document?
    @Published private(set) var draft = ""
    @Published private(set) var message = ""
    @Published private(set) var busy = false
    /// Typing stays possible while a save runs.
    @Published private(set) var saving = false
    /// The disk has kept the window waiting long enough to say so.
    @Published private(set) var slow = false
    /// The draft cannot be written, so leaving the editor needs an explicit choice.
    @Published private(set) var stuck = false
    /// Identity of the text view. A save keeps it, together with the cursor, focus and undo history.
    @Published private(set) var opened = 0
    @Published private(set) var board: Backlog?
    /// Why Inbox and projects cannot be read, and the note that stops them when it is known.
    @Published private(set) var failure: (reason: String, path: String?)?
    @Published private(set) var details: Details?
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
    @Published private(set) var refusal: Refusal?
    @Published var reviews = [String: Review]()
    /// Why the last command of a card was not confirmed.
    @Published private(set) var trouble: (id: String, text: String)?
    /// A column that should receive the keyboard once the window shows the new state.
    @Published var wanted: Column?

    private var controller: BoardController?
    private var last = [Int: Place]()
    private var receiver: Exact?
    private var waiting: (() -> Void)?
    private let pending = PendingDraft()
    private let queue = DispatchQueue(label: "vault", qos: .userInitiated)
    private var revision = 0

    var working: Bool { controller != nil }
    var clean: Bool { draft.utf8.elementsEqual((doc?.body ?? "").utf8) }
    var idle: Bool { !busy || saving || capturing }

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
        revision += 1
        let turn = revision
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
            if self.busy, self.revision == turn { self.slow = true }
        }
        queue.async {
            let result = Result { try work() }
            DispatchQueue.main.async {
                self.busy = false
                self.slow = false
                self.saving = false
                self.capturing = false
                switch result {
                case .success(let value): apply(value)
                case .failure(let error):
                    self.stuck = error is DraftError
                    if self.stuck {
                        self.message = "Черновик не записан. "
                            + (self.working ? "Сохраните текст отдельной заметкой или закройте без записи."
                                : "Освободите место и повторите сохранение или закройте без записи.")
                    } else if (error as NSError).domain == "Vault" {
                        self.message = error.localizedDescription
                    } else if (error as? CocoaError)?.code == .fileWriteFileExists {
                        self.message = "Для экспорта выберите пустую папку."
                    } else {
                        self.message = "Проверьте доступ, имя, UTF-8 и черновик. Запись не подтверждена."
                    }
                    failed()
                }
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

    private func transition<T>(_ work: @escaping () throws -> T, failed: @escaping () -> Void = {},
                               apply: @escaping (T) -> Void) {
        let old = doc, text = draft
        perform({
            guard old?.checkpoint(value: text) != false else { throw DraftError() }
            return try work()
        }, failed: failed, apply: apply)
    }

    // MARK: Places

    /// Reads a place. A lenient read, used after a restart, settles for the folder or the Inbox.
    private static func read(_ store: Browser, _ controller: BoardController?, _ place: Place, board: Backlog? = nil,
                             rescan: Bool, lenient: Bool = false) throws -> Screen {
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
        case .project, .inbox, .problems:
            screen.branches = try openBranches(store, to: "")
            if case .project = place.route, case .card(let id) = place.pick,
               let note = (screen.result?.board ?? board)?.note(id: id) { screen.details = cardDetails(store, note) }
        }
        return screen
    }

    private func show(_ screen: Screen) {
        if screen.place.route != place?.route { moved = nil }
        if screen.place != place { trouble = nil }
        details = screen.details
        if let result = screen.result { accept(result) }
        branches.merge(screen.branches) { $1 }
        files = screen.files
        place = settled(screen.place)
        show(screen.doc, screen.doc?.notice ?? "")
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
            let rows = place.route == .inbox ? board.inbox.map(\.expected.noteId)
                : (board.openTasks + board.doneTasks).map(\.change.expected.noteId)
            if !rows.contains(id) { place.pick = nil }
        }
        return place
    }

    private func accept(_ result: BoardResult) {
        board = result.board
        failure = result.board == nil ? (result.message, result.problem?.path) : nil
    }

    private func remember() {
        guard let place, let vault else { return }
        if place.route != .problems { last[Self.section(place.route)] = place }
        place.store(vault, in: .standard)
    }

    private static func section(_ route: Route) -> Int {
        switch route {
        case .inbox, .problems: 1
        case .project: 2
        case .folder: 3
        }
    }

    private func show(_ next: VaultCore.Document?, _ text: String = "") {
        doc = next
        draft = next?.initial ?? ""
        message = text
        stuck = false
        opened += 1
    }

    func go(_ route: Route, _ pick: Pick? = nil, focus: Column? = nil) {
        let next = Place(route: route, pick: pick)
        navigate { [self] in
            guard let store else { return }
            guard next != place else {
                if let focus { wanted = focus }
                return
            }
            let controller = controller, board = board
            // Entering a list reads committed files again. Moving inside it does not.
            let rescan = place?.route != route && Self.section(route) != 3
            transition({ try Self.read(store, controller, next, board: board, rescan: rescan) }) {
                self.show($0)
                if let focus { self.wanted = focus }
            }
        }
    }

    /// Menu commands return to the last place of a section.
    func open(section: Int) {
        guard working || section == 3 else { return }
        let first = board?.projects.first.map { Route.project(Exact($0)) }
        let start: Route? = section == 1 ? .inbox : section == 2 ? first : .folder(Exact(""))
        guard let next = last[section] ?? start.map({ Place(route: $0) }) else { return }
        go(next.route, next.pick, focus: .list)
    }

    /// Reads the current lists again, and the open note too unless it holds unsaved text.
    func reload() {
        guard let store, let place else { return }
        var lists = place // the open note is read separately
        if case .note = place.pick { lists.pick = nil }
        trouble = nil
        let controller = controller, doc = clean ? doc : nil
        transition({ () -> (Screen, VaultCore.Document?) in
            let screen = try Self.read(store, controller, lists, rescan: true)
            guard let doc else { return (screen, nil) }
            let source = doc.source ? (store as? WorkingBrowser)?.vault : nil
            return (screen, source.map { $0.readSource(path: doc.id.path).document } ?? (try? store.open(doc.id.path)))
        }) { screen, fresh in
            self.stuck = false
            if let result = screen.result { self.accept(result) }
            self.files = screen.files
            self.details = screen.details
            self.branches.merge(screen.branches) { $1 }
            self.place = self.settled(place)
            self.remember()
            guard let fresh else { return }
            if fresh.missing, !self.draft.isEmpty {
                // The window may hold the last copy of a deleted file.
                self.doc = fresh
                self.keepDraft(fresh)
            } else if fresh.initial.utf8.elementsEqual(self.draft.utf8) {
                self.doc = fresh // the same text keeps the cursor
                self.message = fresh.notice
            } else {
                self.show(fresh, fresh.notice)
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
        let left = thought
        var known: [String]?
        transition({ () -> (Connection, BoardController?, Screen)? in
            known = try workingIDs()
            guard let next = try connect(selection) else { return nil }
            known = try workingIDs()
            let controller = (next.browser as? WorkingBrowser).map { BoardController(vault: $0.vault) }
            let start = Place(route: controller == nil ? .folder(Exact("")) : .inbox)
            let place = Place.load(next.key, from: .standard) ?? start
            return (next, controller, try Self.read(next.browser, controller, place, rescan: true, lenient: true))
        }, failed: {
            if let known { self.ids = known }
            if case .restore = selection {
                self.message = "Последнее хранилище не открылось. Выберите другое в меню слева."
            }
        }) { found in
            self.ids = known ?? []
            guard let (next, controller, screen) = found else { return }
            UserDefaults.standard.set(next.key, forKey: "working")
            // A long import leaves time to type another thought. It stays in the form.
            if self.thought.utf8.elementsEqual(left.utf8) { self.thought = "" }
            if self.thought.isEmpty { self.composing = false }
            self.refusal = nil
            self.reviews = [:]
            self.trouble = nil
            self.receiver = nil
            self.board = nil
            self.failure = nil
            self.form = nil
            self.folders = [Exact("")]
            self.moved = nil
            self.branches = [:]
            self.expanded = []
            self.last = [:]
            self.controller = controller
            self.store = next.browser
            self.vault = next.key
            self.show(screen)
            self.wanted = .list
            if !next.report.isEmpty { self.message = next.report }
        }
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
            self.place = self.settled(place)
            self.remember()
            if let doc = self.doc, !self.clean { self.keepDraft(doc) } // restores the status that this step has cleared
            if captured {
                self.refusal = nil
                if self.thought.utf8.elementsEqual(command.text.utf8) { self.forget() }
            } else {
                self.refusal = Refusal(text: command.text, reason: self.failure?.reason ?? (present
                    ? "Похоже, мысль уже записана. Проверьте Inbox. Повтор не создаст вторую запись."
                    : "Проверьте Inbox перед повтором. Если изменить текст, он будет отправлен как новая мысль."),
                    path: self.failure?.path, present: present)
                if !self.composing { // hidden meanwhile, so the keyboard is needed elsewhere
                    self.quiet = true
                    self.composing = true
                }
            }
            announce(captured ? "Добавлено в Inbox" : "Запись не подтверждена")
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
        let review = review(id)
        let next = index + 1 < rows.count ? rows[index + 1] : index > 0 ? rows[index - 1] : nil
        trouble = nil
        run(command, to: Place(route: .inbox, pick: next.map(Pick.card))) { [self] rejected in
            if rejected {
                if failure != nil {
                    message = "Запись не разобрана. Поля сохранены."
                } else if place?.pick == .card(id) {
                    message = ""
                    trouble = (id, "Проверьте заголовок и проект. Если у записи есть черновик, сохраните его в заметках. "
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
    func locks(_ note: KnowledgeNote) -> Bool { details?.id == note.version.noteId && details?.obstacle != nil }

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
                message = ""
            }
            announce("Изменение не подтверждено")
        }
    }

    /// Runs one command. The window moves to the next place only when the core has confirmed it.
    func run(_ change: WorkflowCommand, to next: Place? = nil, done: @escaping (_ rejected: Bool) -> Void = { _ in },
             failed: @escaping () -> Void = {}) {
        guard let store, let controller, let place else { return }
        let next = next ?? place
        transition({ () -> (BoardResult, Bool, Screen?) in
            var result = controller.show(project: next.project, change: change)
            let rejected = result.board == nil || change is Triage && !result.message.isEmpty
            if result.board == nil { result = controller.show(project: place.project, change: nil) }
            // The command is over by now. Trouble with the lists must not look like its failure.
            var screen = try? Self.read(store, controller, rejected ? place : next, board: result.board,
                                        rescan: false, lenient: true)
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

    // MARK: Text

    func edit(_ text: String, session: Int) {
        guard let doc, idle, session == opened, !text.utf8.elementsEqual(draft.utf8) else { return }
        draft = text
        if !saving { keepDraft(doc) } // otherwise the finished save does it
    }

    private func keepDraft(_ doc: VaultCore.Document) {
        revision += 1
        message = "Запись черновика…"
        pending.put((doc, draft, revision))
        queue.async { [pending] in
            guard let next = pending.take() else { return }
            let ok = next.doc.checkpoint(value: next.text)
            DispatchQueue.main.async {
                guard self.revision == next.revision else { return }
                if ok { self.stuck = false }
                self.message = ok ? (next.text.utf8.elementsEqual(next.doc.body.utf8) ? "" : "Черновик записан")
                    : "Ошибка черновика. Не закрывайте редактор."
            }
        }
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
        transition({
            let path = doc.id.path
            return try (doc.source ? working.vault.read(path: path) : working.vault.readSource(path: path))
                .checked().document
        }) { target in
            if let target { self.show(target, target.notice) }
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

    func settle(keepMine: Bool, session: Int) {
        guard let doc, session == opened else { return }
        let text = draft, around = surroundings(doc)
        perform({ (keepMine ? doc.saveCopy(value: text) : doc.acceptDisk(), around()) }) { result, lists in
            self.refresh(lists)
            if result.success {
                self.show(result.removed ? nil : result.document)
                self.place?.pick = self.doc.map { .note(Exact($0.id.path)) }
                self.remember()
            }
            self.message = result.message
        }
    }

    func discard() {
        guard !busy else { return }
        place?.pick = nil
        show(nil)
        remember()
        reload()
    }

    func save() {
        guard let doc, !busy, !clean, !doc.conflict else { return }
        let text = draft, around = surroundings(doc)
        saving = true
        perform({ (doc.save(value: text), around()) }) { result, lists in
            if result.success {
                self.doc = result.document
                self.place?.pick = .note(Exact(result.document.id.path)) // a conflict may have opened a copy
                self.remember()
                self.stuck = false
                if self.draft.utf8.elementsEqual(text.utf8) { self.draft = result.document.initial }
            }
            self.refresh(lists)
            self.message = result.message
            if let doc = self.doc, !self.draft.utf8.elementsEqual(text.utf8),
               !self.draft.utf8.elementsEqual(result.document.initial.utf8) { self.keepDraft(doc) }
        }
    }
}
