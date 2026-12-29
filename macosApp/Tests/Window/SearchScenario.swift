import Foundation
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
