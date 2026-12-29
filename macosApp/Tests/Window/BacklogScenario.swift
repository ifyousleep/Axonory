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
    host.sceneBridgingOptions = .all
    let stage = NSWindow(contentViewController: host)
    stage.isReleasedWhenClosed = false
    stage.setContentSize(NSSize(width: 780, height: 520))
    stage.makeKeyAndOrderFront(nil)
    defer {
        stage.orderOut(nil)
        stage.contentViewController = nil
        stage.close()
    }

    let settings = editor.session.backlog!.settings
    precondition(!settings.expanded && editor.session.backlog!.rows.count == 3)
    precondition(!editor.session.backlog!.visible.contains(seeds.version.noteId))
    let subtitle = TextsKt.openCount(n: 2)
    spin { stage.subtitle == subtitle }
    settings.select(status: .done)
    settings.select(priority: .medium)
    rest(editor)
    RunLoop.main.run(until: Date().addingTimeInterval(0.2))
    precondition(stage.subtitle == subtitle, "A filter must not change the number of tasks in the project: \(stage.subtitle)")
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

    // A real SwiftUI List resets its native clip when it is replaced. An isolated NSScrollView does not.
    let folder = home.appendingPathComponent("backlog-long")
    try! disk.createDirectory(at: folder, withIntermediateDirectories: true)
    for (project, count) in [("Forest", 90), ("Garden", 45)] {
        try! Data("---\ntype: project\nproject: \(project)\n---\n".utf8).write(to: folder.appendingPathComponent("\(project).md"))
        for index in 0..<count {
            let status = index % 4 == 0 ? "done" : "open"
            let task = "---\ntype: task\nproject: \(project)\nstatus: \(status)\npriority: P1\n---\n# Task \(index)\n"
            try! Data(task.utf8).write(to: folder.appendingPathComponent("\(project)-\(index).md"))
        }
    }
    editor.vaults.select(.folder(folder))
    rest(editor)
    editor.navigator.go(forest)
    rest(editor)
    precondition(editor.session.backlog?.rows.count == 90)
    let long = editor.session.backlog!.settings

    func scrolls(_ view: NSView) -> [NSScrollView] {
        (view as? NSScrollView).map { [$0] } ?? view.subviews.flatMap { scrolls($0) }
    }
    func list() -> NSScrollView? {
        scrolls(stage.contentView!).filter { ($0.documentView?.bounds.height ?? 0) > $0.contentView.bounds.height + 200 }
            .max(by: { ($0.documentView?.bounds.height ?? 0) < ($1.documentView?.bounds.height ?? 0) })
    }
    // Let the new list be rendered and its visible rows attach to its native clip view.
    func settleList() { RunLoop.main.run(until: Date().addingTimeInterval(0.5)) }
    settleList()
    let first = list()!
    first.contentView.scroll(to: NSPoint(x: 0, y: 373))
    first.reflectScrolledClipView(first.contentView)
    spin { long.position.offset == 373 }
    editor.navigator.go(.project(Exact("Garden")))
    rest(editor)
    settleList()
    precondition(editor.session.backlog?.rows.count == 45)
    precondition(editor.session.backlog!.settings !== long && editor.session.backlog!.settings.position.offset == 0)
    precondition(long.position.offset == 373, "Leaving the list must not record its reset")
    editor.navigator.go(forest)
    rest(editor)
    settleList()
    precondition(editor.session.backlog!.settings === long)
    precondition(list()?.contentView.bounds.minY == 373 && long.position.offset == 373, "Restore the actual list offset")
}
