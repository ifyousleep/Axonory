import SwiftUI
import VaultCore

/// The choice of a vault. The files themselves are the business of VaultFiles.
@Observable final class VaultController {
    private let session: Session
    private let notes: NoteController
    private let inbox: InboxController
    private let forms: FormController
    private let writer: Writer
    var busy: Bool { writer.busy }

    /// Private vaults, then those in folders of the user.
    private(set) var ids = [String]()
    private(set) var links = [String: FolderLink]()
    /// The question before a vault leaves the list.
    var loss: VaultLoss?

    init(_ session: Session, _ notes: NoteController, _ inbox: InboxController, _ forms: FormController) {
        (self.session, self.notes, self.inbox, self.forms, writer) = (session, notes, inbox, forms, session.writer)
    }

    func name(_ id: String) -> String { links[id]?.name ?? WorkingBrowser.name(id) }

    func select(_ selection: Selection) {
        if case .working(let id) = selection, id == session.vault { return }
        if case .demo = selection, session.vault == Place.demo { return }
        guard !writer.busy, inbox.leavesThought() else { return }
        // The question may have been open for long, and a check behind it may have begun a step.
        let left = inbox.thought
        writer.afterwards { self.enter(selection, leaving: left) }
    }

    private func enter(_ selection: Selection, leaving left: String) {
        session.send(WindowIntentEnter(door: VaultDoor(self, selection, left, from: session.store)))
    }

    /// The way into the chosen vault.
    private final class VaultDoor: Door {
        private let vaults: VaultController
        private let selection: Selection, left: String, old: Browser?
        private var known: [String]?
        private var next: Connection?

        init(_ vaults: VaultController, _ selection: Selection, _ left: String, from old: Browser?) {
            (self.vaults, self.selection, self.left, self.old) = (vaults, selection, left, old)
        }

        func open() throws -> Found {
            do {
                known = try VaultFiles.ids()
                next = try VaultFiles.connect(selection, from: old)
                known = try VaultFiles.ids()
            } catch {
                vaults.session.desk.trouble = error
                throw error
            }
            guard let next else { return Found(arrival: nil) }
            let controller = (next.browser as? WorkingBrowser)?.scenarios()
            let start = Place(route: controller == nil ? .folder(Exact("")) : .inbox)
            let place = Place.load(next.key, from: .standard) ?? start
            return Found(arrival: Arrival(vault: OpenVault(next.key, next.browser), board: controller, place: place.core, others: [], atNotes: [],
                                          whole: false, greeting: arrived))
        }

        private var arrived: String? {
            guard case .open = selection, let folder = (next?.browser as? WorkingBrowser)?.folder else { return nil }
            return "Хранилище открыто: " + (folder.path as NSString).abbreviatingWithTildeInPath + "."
        }

        func leaving() {
            vaults.leave(for: next?.key, leaving: left) // a long import leaves time to type another thought
        }

        func entered(arrival: Arrival?, lists: BoardResult?) {
            vaults.know(known ?? [])
            guard let next else { return }
            let writer = vaults.writer
            VaultFiles.last = next.key
            vaults.session.focus(.list)
            if !next.report.isEmpty { writer.message = next.report }
            if let arrived, writer.message.isEmpty {
                writer.message = lists?.board.map { arrived + " " + $0.summary } ?? arrived
                writer.announce(writer.message)
            }
        }

        func failed() {
            vaults.know(known)
            if case .restore = selection, vaults.writer.message.isEmpty || vaults.links[VaultFiles.last ?? ""] == nil {
                vaults.writer.message = "Последнее хранилище не открылось. Выберите другое."
            }
        }
    }

    /// Nothing that belongs to one vault may reach the next.
    private func leave(for next: String?, leaving thought: String) {
        inbox.enter(leaving: thought)
        forms.enter()
        notes.marks = [:]
        writer.vault = next
    }

    func askRemoval(_ id: String) {
        let link = links[id], open = id == session.vault, name = name(id)
        // The draft of the open note is written before anything is counted.
        writer.transition({ try VaultFiles.loss(id, name: name, link: link, open: open) }) { self.loss = $0 }
    }

    func remove(_ loss: VaultLoss) {
        self.loss = nil
        guard !writer.busy, !loss.open || inbox.leavesThought() else { return }
        writer.afterwards { self.erase(loss) }
    }

    private func erase(_ loss: VaultLoss) {
        writer.transition({ try VaultFiles.remove(loss) }) { [self] found in
            VaultFiles.forget(loss)
            know(found)
            if loss.open { leave() }
            writer.message = loss.link.map { "Хранилище отключено. Файлы остались в папке \($0.shown)." } ?? "Хранилище удалено"
            writer.announce(writer.message)
        }
    }

    private func leave() {
        leave(for: nil, leaving: inbox.thought)
        session.send(WindowIntentLeave.shared)
        writer.parted = true
    }

    private func know(_ found: [String]?) {
        links = FolderLink.all()
        if let found { ids = found + links.keys.sorted { (name($0), $0) < (name($1), $1) } }
    }

    /// The name and the place are chosen together, as for any new document.
    func create(copy: Bool = false) {
        guard !writer.busy else { return }
        let panel = NSSavePanel()
        panel.title = copy ? "Копия хранилища в папке" : "Новое хранилище"
        panel.message = "Axonory создаст папку с этим именем. Сохранённые заметки будут лежать в ней обычными файлами Markdown."
        panel.nameFieldLabel = "Имя:"
        panel.nameFieldStringValue = "Мои заметки"
        panel.prompt = "Создать"
        panel.directoryURL = VaultFiles.documents
        guard panel.runModal() == .OK, let url = panel.url else { return }
        writer.afterwards { self.select(.create(url, copy: copy)) }
    }

    /// The same files again, for example after the app was removed.
    func open() {
        guard !writer.busy else { return }
        let panel = NSOpenPanel()
        panel.message = "Выберите папку хранилища, созданную в Axonory."
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.allowsMultipleSelection = false
        panel.prompt = "Открыть"
        guard panel.runModal() == .OK, let url = panel.url else { return }
        writer.afterwards { self.select(.open(url)) }
    }

    func choose(export: Bool = false) {
        guard !writer.busy else { return }
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.allowsMultipleSelection = false
        panel.canCreateDirectories = export
        panel.prompt = export ? "Экспорт в пустую папку" : "Импорт"
        guard panel.runModal() == .OK, let url = panel.url else { return }
        writer.afterwards { [self] in
            guard export else { return select(.folder(url)) }
            guard let own = session.own else { return }
            writer.perform({ try VaultFiles.export(own, to: url) }) {
                self.writer.message = $0.isEmpty ? "Экспорт завершён" : "Экспорт завершён не полностью. " + $0
            }
        }
    }
}
