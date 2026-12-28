import SwiftUI
import VaultCore

/// Exercise the same list, selection binding and store as a three-column window.
@MainActor func backlogScenario() {
    editor.vaults.select(.sample)
    rest(editor)
    let forest = Route.project(Exact("Forest"))
    let vault = editor.session.vault!
    editor.navigator.go(forest)
    rest(editor)
    let cedar = find("Forest/Plan.md")
    let seeds = find("Forest/Seeds.md")
    let selected = Pick.card(cedar.version.noteId)
    editor.navigator.go(forest, selected)
    rest(editor)

    let host = NSHostingController(rootView: Shell(editor: editor))
    let stage = NSWindow(contentViewController: host)
    stage.setContentSize(NSSize(width: 780, height: 520))
    stage.makeKeyAndOrderFront(nil)
    defer { stage.orderOut(nil) }

    let settings = editor.session.backlog!.settings
    precondition(!settings.expanded && editor.session.backlog!.rows.count == 3)
    precondition(!editor.session.backlog!.visible.contains(seeds.version.noteId))
    settings.select(status: .done)
    settings.select(priority: .medium)
    rest(editor)
    precondition(settings.expanded && editor.session.backlog!.visible == [seeds.version.noteId])
    precondition(editor.session.place?.pick == selected && editor.projects.task?.version.noteId == cedar.version.noteId)
    settings.select(priority: PriorityFilter.none)
    rest(editor)
    precondition(editor.session.backlog!.sections.isEmpty && editor.session.backlog!.rows.showFilters)
    precondition(editor.session.place?.pick == selected)
    settings.reset()
    settings.select(status: .done)
    rest(editor)

    // A quick action removes the only match. Undo returns it without replacing the open card.
    editor.projects.toggle(seeds)
    rest(editor)
    precondition(editor.session.backlog!.rows.count == 0 && editor.session.altered?.note.version.noteId == seeds.version.noteId)
    editor.projects.undo()
    rest(editor)
    precondition(editor.session.backlog!.visible == [seeds.version.noteId] && editor.session.place?.pick == selected)

    editor.navigator.go(.project(Exact("Garden")))
    rest(editor)
    precondition(!editor.session.backlog!.settings.filter.active)
    editor.navigator.go(forest)
    rest(editor)
    precondition(editor.session.backlog!.settings === settings && settings.filter.status == .done)
    editor.vaults.select(.sample)
    rest(editor)
    editor.navigator.go(forest)
    rest(editor)
    precondition(editor.session.backlog!.settings !== settings && !editor.session.backlog!.settings.expanded)
    editor.vaults.select(.working(vault))
    rest(editor)
    editor.navigator.go(forest)
    rest(editor)
    precondition(editor.session.backlog!.settings === settings)

    // Restore the offset on the new native list, including a partially visible row.
    func scroll() -> NSScrollView {
        let view = NSScrollView(frame: NSRect(x: 0, y: 0, width: 260, height: 180))
        view.documentView = NSView(frame: NSRect(x: 0, y: 0, width: 260, height: 2400))
        return view
    }
    let first = scroll()
    let second = scroll()
    stage.contentView!.addSubview(first)
    settings.position.attach(first.contentView)
    first.contentView.scroll(to: NSPoint(x: 0, y: 373))
    spin { settings.position.offset == 373 }
    stage.contentView!.addSubview(second)
    settings.position.attach(second.contentView)
    precondition(second.contentView.bounds.minY == 373)
}
