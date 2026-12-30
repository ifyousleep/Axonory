import SwiftUI
import VaultCore

@MainActor
func searchScenario() throws {
    func waitSearch() {
        rest(editor)
        spin { !editor.search.loading }
    }

    editor.vaults.select(.sample)
    rest(editor)
    let forest = Route.project(Exact("Forest"))
    editor.navigator.go(forest)
    rest(editor)

    editor.search.open()
    waitSearch()
    precondition(editor.search.isOpen, "Search should be open")
    precondition(!editor.search.hits.isEmpty, "Empty query should show quick jump items")
    precondition(editor.search.contextProject == "Forest", "Context project should be remembered")

    // Search by title, case-insensitive.
    editor.search.type("CEDAR")
    waitSearch()
    precondition(editor.search.hits.contains { $0.title == "Plant cedar" }, "Search should find Plant cedar")

    // Kind and sort filters.
    editor.search.setKind(.project)
    waitSearch()
    precondition(editor.search.hits.allSatisfy { $0.kind == .project }, "Kind filter must keep only projects")

    editor.search.setSort(.title)
    waitSearch()
    precondition(editor.search.sort == .title, "Sort should update")

    editor.search.clear()
    waitSearch()
    precondition(editor.search.query.isEmpty && !editor.search.hasFilters, "Clear should reset query and filters")

    // The filters keep their two lines however long the name of the project is.
    func height(_ width: Double?) -> Double {
        let host = NSHostingController(rootView: SearchFilters(search: editor.search) {})
        return host.sizeThatFits(in: CGSize(width: width ?? 10_000, height: 10_000)).height
    }
    let lines = height(nil)
    precondition(height(600) == lines, "The filters must fit into the window of the search")
    editor.search.setProject(String(repeating: "A long name of a project ", count: 8))
    editor.search.setOpenOnly(true)
    waitSearch()
    precondition(height(600) == lines, "A long name of a project must be shortened")
    editor.search.clear()
    waitSearch()

    // Move selection with keyboard helpers.
    let firstId = editor.search.selectedId
    if editor.search.hits.count > 1 {
        editor.search.moveSelection(1)
        precondition(editor.search.selectedId != firstId, "moveSelection should advance selection")
        editor.search.moveSelection(-1)
        precondition(editor.search.selectedId == firstId, "moveSelection should step back")
    }
    editor.search.close()
    precondition(!editor.search.isOpen, "Close should dismiss quick switcher")

    // Enter right after typing opens a hit of the new query, never one of the previous answer.
    editor.search.open()
    waitSearch()
    editor.search.type("apples")
    waitSearch()
    precondition(editor.search.hits.map(\.title) == ["Harvest apples"], "The previous answer should hold another task")
    editor.search.type("cedar")
    editor.search.openSelected()
    spin { !editor.search.isOpen }
    rest(editor)
    precondition(editor.projects.task?.title == "Plant cedar", "Enter must open the first hit of the new query")
    editor.navigator.go(forest)
    rest(editor)

    // Re-open inside same vault preserves query.
    editor.search.open()
    waitSearch()
    editor.search.type("cedar")
    waitSearch()
    editor.search.close()
    editor.search.open()
    waitSearch()
    precondition(editor.search.query == "cedar", "Query should be remembered in same vault")

    // Stale item check: deleting the note refreshes results and sets notice.
    if let target = editor.search.hits.first(where: { $0.title == "Plant cedar" }),
        let vault = (editor.session.store as? WorkingBrowser)?.vault
    {
        _ = vault.delete(version: target.version)
        editor.search.select(target)
        waitSearch()
        precondition(editor.search.isOpen, "Stale hit should keep switcher open")
        precondition(editor.search.notice != nil, "Stale hit should display notice")
    }

    editor.search.close()
}
