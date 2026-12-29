import SwiftUI
import VaultCore

typealias SearchHeld = StoreHolder<any SearchIntent, SearchState, any SearchLabel>

/// Global vault search and ⌘K quick switcher state bridged from the shared `SearchStore`.
@MainActor
@Observable final class SearchController {
    private let session: Session
    private let writer: Writer
    @ObservationIgnored private var held: SearchHeld!
    @ObservationIgnored private var lastHits: [SearchHit] = []
    @ObservationIgnored private var cachedProjects: [String] = []
    @ObservationIgnored private var cachedState: SearchState?

    var selectedId: String?
    var notice: String?

    init(_ session: Session) {
        (self.session, writer) = (session, session.writer)
        held = SearchHeld(SearchStore(window: session.window)) { [weak self] label in
            self?.handle(label)
        }
        syncSelection()
    }

    func end() { held.close() }

    private func refreshCache() {
        let current = held.state
        if let cachedState, cachedState === current { return }
        cachedState = current
        lastHits = current.hits
        cachedProjects = current.projects
        syncSelection()
    }

    private func syncSelection() {
        let items = lastHits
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

    var hits: [SearchHit] {
        refreshCache()
        return lastHits
    }

    var projects: [String] {
        refreshCache()
        return cachedProjects
    }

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
        refreshCache()
    }

    func setKind(_ kind: SearchKind?) {
        notice = nil
        held.send(SearchIntentKind(kind: kind))
        refreshCache()
    }

    func setProject(_ project: String?) {
        notice = nil
        held.send(SearchIntentProject(project: project))
        refreshCache()
    }

    func setOpenOnly(_ enabled: Bool) {
        notice = nil
        held.send(SearchIntentOpenOnly(enabled: enabled))
        refreshCache()
    }

    func setSort(_ sort: SearchSort) {
        notice = nil
        held.send(SearchIntentSort(sort: sort))
        refreshCache()
    }

    func clear() {
        notice = nil
        held.send(SearchIntentClear.shared)
        refreshCache()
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
        let items = hits
        guard let target = items.first(where: { $0.version.noteId == selectedId }) ?? items.first else { return }
        select(target)
    }

    func select(_ hit: SearchHit) {
        guard !writer.busy else { return }
        notice = nil
        held.send(SearchIntentSelect(hit: hit))
    }

    private func handle(_ label: any SearchLabel) {
        switch label {
        case let stale as SearchLabelStale:
            let message = TextsKt.searchStale(path: stale.path)
            notice = message
            refreshCache()
            writer.announce(message)
        case is SearchLabelOpened:
            notice = nil
        default: break
        }
    }
}
