import SwiftUI
import VaultCore

/// The choice of a vault. The files themselves are the business of VaultFiles.
@Observable final class VaultController {
    private let session: Session
    private let notes: NoteController
    private let navigator: Navigator
    private let inbox: InboxController
    private let forms: FormController
    private let writer: Writer

    /// Private vaults, then those in folders of the user.
    private(set) var ids = [String]()
    private(set) var links = [String: FolderLink]()
    /// The question before a vault leaves the list.
    var loss: VaultLoss?

    init(_ session: Session, _ notes: NoteController, _ navigator: Navigator, _ inbox: InboxController, _ forms: FormController) {
        (self.session, self.notes, self.navigator, self.inbox, self.forms, writer) = (session, notes, navigator, inbox, forms, session.writer)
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
        let old = session.store
        var known: [String]?
        writer.transition({ () -> (Connection, BoardController?, Screen)? in
            known = try VaultFiles.ids()
            guard let next = try VaultFiles.connect(selection, from: old) else { return nil }
            known = try VaultFiles.ids()
            let controller = (next.browser as? WorkingBrowser)?.scenarios()
            let start = Place(route: controller == nil ? .folder(Exact("")) : .inbox)
            let place = Place.load(next.key, from: .standard) ?? start
            return (next, controller, try Navigator.read(next.browser, controller, place, look: .glance, lenient: true))
        }, failed: { [self] in
            know(known)
            if case .restore = selection, writer.message.isEmpty || links[VaultFiles.last ?? ""] == nil {
                writer.message = "Последнее хранилище не открылось. Выберите другое."
            }
        }) { [self] found in
            know(known ?? [])
            guard let (next, controller, screen) = found else { return }
            VaultFiles.last = next.key
            enter(next.browser, next.key, controller, leaving: left) // a long import leaves time to type another thought
            navigator.show(screen)
            session.wanted = .list
            if !next.report.isEmpty { writer.message = next.report }
            if case .open = selection, let folder = session.location, writer.message.isEmpty {
                let arrived = "Хранилище открыто: " + (folder.path as NSString).abbreviatingWithTildeInPath + "."
                if session.reading != nil { session.arrived = arrived }
                writer.message = session.board.map { arrived + " " + $0.summary } ?? arrived
                writer.announce(writer.message)
            }
        }
    }

    private func enter(_ store: Browser?, _ vault: String?, _ controller: BoardController?, leaving thought: String) {
        inbox.enter(leaving: thought)
        forms.enter()
        notes.marks = [:]
        session.enter(store, vault, controller)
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
        notes.show(nil)
        enter(nil, nil, nil, leaving: inbox.thought)
        session.place = nil
        session.trash = nil
        session.details = nil
        session.files = []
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
