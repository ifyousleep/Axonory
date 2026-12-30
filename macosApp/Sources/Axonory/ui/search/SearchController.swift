import SwiftUI
import VaultCore

typealias SearchHeld = StoreHolder<any SearchIntent, SearchState, any SearchLabel>

/// Global vault search and ⌘K quick switcher state bridged from the shared `SearchStore`.
@MainActor
@Observable final class SearchController {
    private let session: Session
    private let writer: Writer
    @ObservationIgnored private var held: SearchHeld!

    private(set) var hits: [SearchHit] = []
    private(set) var projects: [String] = []
    var selectedId: String?
    /// The query has changed since the selection was made, so the next answer selects its first hit.
    @ObservationIgnored private var outdated = false
    var notice: String?

    init(_ session: Session) {
        (self.session, writer) = (session, session.writer)
        held = SearchHeld(
            SearchStore(window: session.window),
            { [weak self] label in self?.handle(label) },
            onState: { [weak self] next in self?.apply(next) }
        )
        apply(held.state)
    }

    func end() { held.close() }

    private func apply(_ current: SearchState) {
        hits = current.hits
        projects = current.projects
        if !current.fresh {
            outdated = true
        } else if outdated {
            outdated = false
            selectedId = nil
        }
        syncSelection()
    }

    private func syncSelection() {
        let items = hits
        if let selectedId, items.contains(where: { $0.version.noteId == selectedId }) { return }
        selectedId = items.first?.version.noteId
    }

    var state: SearchState { held.state }
    var isOpen: Bool { held.state.open }
    var query: String { held.state.query }
    var filter: SearchFilter { held.state.filter }
    var sort: SearchSort { held.state.sort }
    var total: Int { Int(held.state.total) }
    var partial: Bool { held.state.partial }
    var indexed: Int { Int(held.state.indexed) }
    var count: Int { Int(held.state.count) }
    var loading: Bool { held.state.loading }
    var working: Bool { held.state.working }
    var contextProject: String? { held.state.contextProject }
    var hasFilters: Bool { held.state.hasFilters }

    func open() {
        notice = nil
        held.send(SearchIntentOpen.shared)
    }

    func close() {
        notice = nil
        held.send(SearchIntentClose.shared)
    }

    func toggle() {
        if isOpen { close() } else { open() }
    }

    func type(_ text: String) {
        notice = nil
        held.send(SearchIntentType(text: text))
    }

    func setKind(_ kind: SearchKind?) {
        notice = nil
        held.send(SearchIntentKind(kind: kind))
    }

    func setProject(_ project: String?) {
        notice = nil
        held.send(SearchIntentProject(project: project))
    }

    func setOpenOnly(_ enabled: Bool) {
        notice = nil
        held.send(SearchIntentOpenOnly(enabled: enabled))
    }

    func setSort(_ sort: SearchSort) {
        notice = nil
        held.send(SearchIntentSort(sort: sort))
    }

    func clear() {
        notice = nil
        held.send(SearchIntentClear.shared)
    }

    func moveSelection(_ delta: Int) {
        let items = hits
        guard !items.isEmpty else {
            selectedId = nil
            return
        }
        let currentIndex = items.firstIndex { $0.version.noteId == selectedId } ?? 0
        let nextIndex = min(max(currentIndex + delta, 0), items.count - 1)
        selectedId = items[nextIndex].version.noteId
    }

    func openSelected() {
        let id = selectedId
        whileOpen { $0.send(SearchIntentSubmit(noteId: id)) }
    }

    func select(_ hit: SearchHit) {
        whileOpen { $0.send(SearchIntentSelect(hit: hit)) }
    }

    /// A short step ends first. A search that was closed meanwhile opens nothing.
    private func whileOpen(_ step: @escaping (SearchHeld) -> Void) {
        writer.command("hit") { [weak self] in
            guard let self, isOpen else { return }
            notice = nil
            step(held)
        }
    }

    private func handle(_ label: any SearchLabel) {
        switch label {
        case let stale as SearchLabelStale:
            let message = TextsKt.searchStale(path: stale.path)
            notice = message
            writer.announce(message)
        case is SearchLabelOpened:
            notice = nil
        default: break
        }
    }
}
