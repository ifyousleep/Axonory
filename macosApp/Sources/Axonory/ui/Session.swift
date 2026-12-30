import SwiftUI
import VaultCore

/// What the parts of the window share, as the shared store keeps it. Kotlin copies a list with every access,
/// so each part is taken over once, when it has changed, and a view is updated only by the parts that it reads.
@MainActor
@Observable final class Session {
    let writer: Writer
    let window: WindowStore
    @ObservationIgnored let desk: WindowDesk
    @ObservationIgnored private var watch: Watch?
    /// The whole state, for what the core works out from it. It changes with every step, and so does a view that reads it.
    private(set) var state: WindowState
    /// The open row has another side: the text behind a card or the card in front of it.
    private(set) var flips = false
    /// Files that were found in the folder and wait for an answer.
    private(set) var offer: FileOffer?

    private(set) var store: Browser?
    private(set) var vault: String?
    private(set) var working = false
    private(set) var place: Place?
    @ObservationIgnored private var chosen: Place?
    private(set) var files = [Item]() { didSet { lines = nil } }
    private(set) var branches = [Exact: [Exact]]()
    private(set) var expanded = Set<Exact>()
    private(set) var board: Backlog?
    private(set) var lists = Lists(nil)
    private let backlogs = BacklogPlaces()
    var backlog: BacklogDisplay? {
        guard case .project(let project) = place?.route, let vault, listed != nil else { return nil }
        return lists.backlog(backlogs.settings(vault: vault, project: project))
    }
    private(set) var altered: Altered?
    @ObservationIgnored private var lines: [FileRow]?
    /// The rows of the open folder.
    var fileRows: [FileRow] {
        let files = files  // read even when the rows are ready, so that a view learns about the next ones
        if let lines { return lines }
        let made = TextsKt.fileRows(items: files)
        lines = made
        return made
    }
    private(set) var reading: Reading?
    /// Why Inbox and projects cannot be read, and the note that stops them when it is known.
    private(set) var failure: (reason: String, path: String?)?
    /// Why the vault refused the last command, when it is known.
    var refusal: String? { state.refusal?.text }
    private(set) var details: Details?
    /// The open note as a page to read. Nil while its text is edited.
    private(set) var page: Details?
    /// The part of the open card or page that a link has asked for, until it is shown.
    private(set) var landing: Landing?
    /// How many cards links have led through.
    private(set) var depth = 0
    /// Where the cards on this way were left. The last one is the open card.
    @ObservationIgnored private var offsets = [ScrollOffset()]
    var offset: ScrollOffset { offsets[depth] }
    /// The text of the card was edited a moment ago, so it is read where the editor was left.
    @ObservationIgnored private(set) var edited = false
    /// Nil until the trash is opened, and when it cannot be read.
    private(set) var trash: [Trashed]?
    /// Notes with unsaved text by their ids, as of the last step, and those of them that the lists know.
    private(set) var drafts = Set<String>()
    private(set) var unsaved = [KnowledgeNote]()
    /// The task or note that has just left this list, and its new project.
    private(set) var moved: (id: String, project: Exact, task: Bool, bare: Bool)?
    /// Projects that were left at their notes and open there again.
    private(set) var atNotes = Set<Exact>()
    private(set) var tag: String?
    private(set) var browsing = false
    /// Why the last command of a card was not confirmed.
    private(set) var trouble: (id: String, text: String)?
    private(set) var wanted: Column?

    init(_ writer: Writer) {
        self.writer = writer
        desk = WindowDesk(writer)
        window = WindowStore(desk: desk, columns: true, pages: true)
        state = window.state
        flips = state.flips
        offer = state.offer
        watch = window.watch(state: { [weak self] in self?.take($0) }, label: { [weak self] in self?.tell($0) })
    }

    func send(_ intent: any WindowIntent) { window.accept(intent: intent) }
    func close() {
        backlogs.show(vault: nil, project: nil)
        watch?.stop()
        window.close()
    }
    func focus(_ column: Column?) { send(WindowIntentFocus(column: column)) }

    private func set<Value: Equatable>(_ path: ReferenceWritableKeyPath<Session, Value>, _ value: Value) {
        if self[keyPath: path] != value { self[keyPath: path] = value }
    }

    private func take(_ next: WindowState) {
        let old = state
        let upcoming = next.place.map(Place.init)
        if case .project(let name) = upcoming?.route, next.board?.project.map(Exact.init) == name {
            backlogs.show(vault: next.vault?.key, project: name)
        } else {
            backlogs.show(vault: nil, project: nil)
        }
        state = next
        if next.vault !== old.vault {
            store = (window.vault as? OpenVault)?.browser
            vault = next.vault?.key
            chosen = nil
        }
        set(\.working, next.working)
        set(\.flips, next.flips)
        if next.offer !== offer { offer = next.offer }
        if next.files !== old.files { files = next.files.items ?? [] }
        if next.branches !== old.branches {
            branches = Dictionary(uniqueKeysWithValues: next.branches.children.map { (Exact($0), $1.map(Exact.init)) })
        }
        set(\.expanded, Set(next.expanded.map(Exact.init)))
        if next.board !== board || next.drafts != drafts { unsaved = next.unsaved }
        set(\.drafts, next.drafts)
        if next.board !== board {
            board = next.board
            lists = Lists(board)
        }
        if next.reading != reading { reading = next.reading }
        if next.failure !== old.failure { failure = next.failure.map { ($0.message, $0.problem?.path) } }
        if next.place != old.place { step(from: old.place, to: next.place) }
        // The card on the way back is shown at once, even before its file is read again.
        let shown = next.place?.card.flatMap { next.details(id: $0) } ?? next.details
        if shown !== details { details = shown }
        if next.page !== page { page = next.page }
        if next.landing !== landing { landing = next.landing }
        if next.trash !== old.trash { trash = next.trash?.items }
        if next.altered !== old.altered { altered = next.altered }
        if next.moved !== old.moved { moved = next.moved.map { ($0.id, Exact($0.project), $0.task, $0.bare) } }
        set(\.atNotes, Set(next.atNotes.map(Exact.init)))
        set(\.tag, next.tag)
        set(\.browsing, next.browsing)
        set(\.place, upcoming)
        if next.trouble !== old.trouble { trouble = next.trouble.map { ($0.id, reason($0)) } }
        if next.wanted != wanted { wanted = next.wanted }
        // The next start returns to this place, too.
        if let vault, next.chosen != old.chosen, let place = next.chosen.map(Place.init), place != chosen {
            chosen = place
            place.store(vault, in: .standard)
        }
    }

    private func step(from old: VaultCore.Place?, to next: VaultCore.Place?) {
        // The cards that links have led through, and the row that is open now.
        func way(_ place: VaultCore.Place?) -> [Pick?] {
            guard let place else { return [] }
            return sequence(first: place) { $0.linked }.map { Place($0).pick }.reversed()
        }
        let before = way(old)
        let cards = way(next)
        // A card keeps its offset while links lead away from it and under its own source. Another card begins at its top.
        let kept = zip(before, cards).prefix { $0 == $1 }.count
        // Capture the actual origin while the previous card is still visible, before SwiftUI replaces the clip view.
        if kept == before.count && (cards.count > before.count || next?.source == true) {
            offset.leave()
        }
        edited = kept == before.count && kept == cards.count && old?.source == true && next?.source != true
        offsets = Array(offsets.prefix(kept))
        while offsets.count < max(cards.count, 1) { offsets.append(ScrollOffset()) }
        if depth != offsets.count - 1 { depth = offsets.count - 1 }
    }

    private func reason(_ blame: Blame) -> String {
        guard place?.route == .inbox else { return localized("Showing values from disk. If a draft exists, save or discard it first.") }
        return blame.refusal.map { $0.text + localized(". Entry remains in Inbox.") }
            ?? localized(
                "Check the title and project. If the entry has a draft, save it in source view. If it changed, the newer version is shown here."
            )
    }

    private func tell(_ label: any WindowLabel) {
        switch label {
        case let read as WindowLabelRead:
            if !read.text, read.result.board != nil, writer.message.isEmpty { writer.message = read.result.message }
        case is WindowLabelRefused:
            writer.message =
                refusal.map { localized("Change not confirmed: %@.", $0) }
                ?? localized("Change not confirmed. Check the current properties and draft.")
        case is WindowLabelUnread: writer.message = localized("Could not refresh list. Reload the vault.")
        case let gone as WindowLabelGone:
            writer.message = gone.removed.message
            writer.announce(writer.message)
        case let unfollowed as WindowLabelUnfollowed:
            writer.message = unfollowed.way.obstacle(name: unfollowed.name)
            writer.announce(writer.message)
        case let unlanded as WindowLabelUnlanded:
            writer.message = TextsKt.noSectionText(heading: unlanded.heading)
            writer.announce(writer.message)
        case let greeted as WindowLabelGreeted:
            writer.message = greeted.greeting + " " + greeted.board.summary
            writer.announce(writer.message)
        default: break  // a row that is gone is seen in the list
        }
    }

    /// The open vault unless it is the demo.
    var own: WorkingBrowser? { store as? WorkingBrowser }
    /// The folder of the open vault. Nil for a private one.
    var location: URL? { own?.folder }

    /// An open note of a working vault without unsaved text or an unresolved conflict.
    var settledNote: Bool { working && !writer.slow && writer.clean && writer.doc != nil && writer.doc?.conflict != true }

    /// The board, if it is about the project in the window. A name that is gone would show the lists of another project.
    var listed: Backlog? {
        guard let name = place?.project else { return board }
        return board.flatMap { $0.project.map(Exact.init) == Exact(name) ? $0 : nil }
    }

    /// The descriptions of the project on the board. There should be one.
    static func about(_ board: Backlog) -> [KnowledgeNote] {
        board.projectNotes.filter { $0.project.map(Exact.init) == board.project.map(Exact.init) }
    }

    /// Where a project opens from the sidebar.
    func home(_ project: Exact) -> Route { atNotes.contains(project) ? .notes(project) : .project(project) }
}
