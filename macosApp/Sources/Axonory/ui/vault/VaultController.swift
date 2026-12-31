import SwiftUI
import VaultCore

/// The choice of a vault. The files themselves are the business of VaultFiles.
@MainActor
@Observable final class VaultController {
    private let owner = VaultFiles.session()
    let backup: BackupController
    private let session: Session
    private let notes: NoteController
    private let inbox: InboxController
    private let writer: Writer
    var held: Bool { writer.slow }

    /// Private vaults, then those in folders of the user.
    private(set) var ids = [String]()
    private(set) var links = [String: FolderLink]()
    /// The question before a vault leaves the list.
    var loss: VaultLoss?

    init(_ session: Session, _ notes: NoteController, _ inbox: InboxController) {
        backup = BackupController(session, inbox, owner)
        (self.session, self.notes, self.inbox, writer) = (session, notes, inbox, session.writer)
    }

    func name(_ id: String) -> String { links[id]?.name ?? WorkingBrowser.name(id) }

    func select(_ selection: Selection) {
        if case .working(let id) = selection, id == session.vault { return }
        if case .demo = selection, session.vault == Place.demo { return }
        guard !writer.busy else { return ask { $0.select(selection) } }
        let flushed = inbox.flush()
        guard flushed || inbox.leavesThought() else { return }
        // Abandon in-flight text only when flushing failed or leaving a non-working vault (so typing during import stays).
        if !flushed || !session.working { inbox.giveUp() }
        writer.afterwards { self.enter(selection) }
    }

    /// The command comes right after a short step.
    private func ask(_ command: @escaping @MainActor (VaultController) -> Void) {
        writer.afterwards(.question) { [weak self] in Self.outside { if let self { command(self) } } }
    }

    /// A panel inside a block of the main queue would hold up the queue until it is closed, so the run loop opens it.
    private static func outside(_ step: @escaping @MainActor () -> Void) {
        RunLoop.main.perform { MainActor.assumeIsolated(step) }
    }

    private func enter(_ selection: Selection) {
        session.send(WindowIntentEnter(door: VaultDoor(self, selection, from: session.store)))
    }

    /// The way into the chosen vault.
    private final class VaultDoor: @preconcurrency Door {
        private let owner: VaultSession
        private let vaults: VaultController
        private let desk: WindowDesk
        private let selection: Selection, old: Browser?
        private let lock = NSLock()
        private var known: [String]?
        private var next: Connection?

        @MainActor init(_ vaults: VaultController, _ selection: Selection, from old: Browser?) {
            owner = vaults.owner
            desk = vaults.session.desk
            (self.vaults, self.selection, self.old) = (vaults, selection, old)
        }

        func open() throws -> Found {
            do {
                let first = try VaultFiles.ids()
                lock.withLock { known = first }
                let connected = try VaultFiles.connect(selection, from: old, owner: owner)
                let after = try VaultFiles.ids()
                lock.withLock {
                    next = connected
                    known = after
                }
            } catch {
                desk.trouble = error
                throw error
            }
            guard let next = lock.withLock({ self.next }) else { return Found(arrival: nil) }
            let working = next.browser as? WorkingBrowser
            let start = Place(route: working == nil ? .folder(Exact("")) : .inbox)
            let place = Place.load(next.key, from: .standard) ?? start
            return Found(
                arrival: Arrival(
                    vault: OpenVault(next.key, next.browser), store: working?.store, place: place.core, others: [], atNotes: [],
                    whole: false, greeting: arrived(for: next)))
        }

        private func arrived(for next: Connection) -> String? {
            guard case .open = selection, let folder = (next.browser as? WorkingBrowser)?.folder else { return nil }
            return localized("Vault opened: %@.", (folder.path as NSString).abbreviatingWithTildeInPath)
        }

        @MainActor func leaving() {
            vaults.leave(for: lock.withLock { next?.key })
        }

        @MainActor func entered(arrival: Arrival?, lists: BoardResult?) {
            let (known, next) = lock.withLock { (self.known, self.next) }
            vaults.know(known ?? [])
            if case .restore = selection, let notice = VaultFiles.recoveryNotice() { vaults.writer.message = notice }
            guard let next else { return }
            vaults.writer.ownership(owner.accept)
            let greeting = arrived(for: next)
            vaults.inbox.entered()
            let writer = vaults.writer
            VaultFiles.last = next.key
            vaults.session.focus(.list)
            if !next.report.isEmpty { writer.message = next.report }
            if let greeting, writer.message.isEmpty {
                writer.succeed(lists?.board.map { greeting + " " + $0.summary } ?? greeting)
                writer.announce(writer.message)
            }
        }

        @MainActor func failed() {
            vaults.writer.ownership(owner.cancel)
            vaults.know(lock.withLock { known })
            if case .restore = selection, let notice = VaultFiles.recoveryNotice() {
                vaults.writer.message = notice
                return
            }
            if desk.trouble is Refusal { return }
            if case .restore = selection, vaults.writer.message.isEmpty || vaults.links[VaultFiles.last ?? ""] == nil {
                vaults.writer.message = localized("Could not open the last vault. Choose another one.")
            }
        }
    }

    /// The shared stores forget by themselves what was begun in the old vault. This is what the platform keeps.
    private func leave(for next: String?) {
        notes.marks = [:]
        writer.vault = next
    }

    func askRemoval(_ id: String) {
        let link = links[id]
        let open = id == session.vault
        let name = name(id)
        guard !writer.busy else { return ask { $0.askRemoval(id) } }
        // The draft of the open note is written before anything is counted.
        writer.transition(
            { [owner] in
                try VaultFiles.exclusive(owner, id, link) { try VaultFiles.loss(owner, id, name: name, link: link, open: open) }
            }, apply: { self.loss = $0 })
    }

    func remove(_ loss: VaultLoss) {
        self.loss = nil
        guard !writer.busy else {
            return writer.command("remove", loss.id) { [weak self] in Self.outside { self?.remove(loss) } }
        }
        guard !loss.open || inbox.leavesThought() else { return }
        writer.afterwards { self.erase(loss) }
    }

    private func erase(_ loss: VaultLoss) {
        writer.transition(
            leaving: loss.open,
            { [owner] in try VaultFiles.exclusive(owner, loss.id, loss.link) { try VaultFiles.remove(loss) } },
            apply: { [self] found in
                VaultFiles.forget(loss)
                know(found)
                if loss.open { leave() }
                writer.succeed(
                    loss.link.map { localized("Vault disconnected. Files remain in %@.", $0.shown) } ?? localized("Vault deleted"))
                writer.announce(writer.message)
            }
        )
    }

    func close() {
        backup.close()
        writer.ownership(owner.close)
    }

    func refresh() {
        writer.read({ try? VaultFiles.ids() }, apply: { self.know($0) })
    }

    private func leave() {
        inbox.giveUp()
        leave(for: nil)
        session.send(WindowIntentLeave.shared)
        writer.ownership(owner.accept)
        inbox.entered()
    }

    private func know(_ found: [String]?) {
        links = FolderLink.all()
        if let found { ids = found + links.keys.sorted { (name($0), $0) < (name($1), $1) } }
    }

    /// The name and the place are chosen together, as for any new document.
    @MainActor func create(copy: Bool = false) {
        guard !writer.busy else { return ask { $0.create(copy: copy) } }
        let panel = NSSavePanel()
        panel.title = copy ? localized("Copy vault to folder") : localized("New Vault")
        panel.message = localized("Axonory will create a folder with this name. Saved notes will live there as plain Markdown files.")
        panel.nameFieldLabel = localized("Name:")
        panel.nameFieldStringValue = localized("My Notes")
        panel.prompt = localized("Create")
        panel.directoryURL = VaultFiles.documents
        guard panel.runModal() == .OK, let url = panel.url else { return }
        writer.afterwards { self.select(.create(url, copy: copy)) }
    }

    /// The same files again, for example after the app was removed.
    @MainActor func open() {
        guard !writer.busy else { return ask { $0.open() } }
        let panel = NSOpenPanel()
        panel.message = localized("Choose a vault folder created in Axonory.")
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.allowsMultipleSelection = false
        panel.prompt = localized("Open It")
        guard panel.runModal() == .OK, let url = panel.url else { return }
        writer.afterwards { self.select(.open(url)) }
    }

    @MainActor func choose(export: Bool = false) {
        guard !writer.busy else { return ask { $0.choose(export: export) } }
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.allowsMultipleSelection = false
        panel.canCreateDirectories = export
        if !export {
            panel.message = localized(
                "Import creates a separate copy in Application Support. Edits to the copy do not change the original folder.")
        }
        panel.prompt = export ? localized("Export to Empty Folder") : localized("Import")
        guard panel.runModal() == .OK, let url = panel.url else { return }
        writer.afterwards { [self] in
            guard export else { return select(.folder(url)) }
            guard let own = session.own else { return }
            writer.perform({ try VaultFiles.export(own, to: url) }) {
                if $0.isEmpty {
                    self.writer.succeed(localized("Export complete"))
                } else {
                    self.writer.message = localized("Export completed with warnings. ") + $0
                }
            }
        }
    }
}
