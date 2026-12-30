import SwiftUI
import VaultCore

/// Short steps leave the window as it is: nothing turns grey and back, no command is lost, and the text stays in its place.
@MainActor func smoothScenario() throws {
    editor = start()
    let folder = home.appendingPathComponent("smooth")
    try disk.createDirectory(at: folder, withIntermediateDirectories: true)
    try Data("---\ntype: project\nproject: Roof\n---\n".utf8).write(to: folder.appendingPathComponent("Roof.md"))
    let body = "# Head\n\nFirst words.\n\n- [ ] loose\n- [x] ready\n\n## Middle\n\nSecond words.\nSame words.\n\n\nThird words.\n"
    for index in 0..<3 {
        try Data("---\ntype: task\nproject: Roof\nstatus: open\npriority: P1\ntitle: Task \(index)\n---\n\(body)".utf8)
            .write(to: folder.appendingPathComponent("task\(index).md"))
    }
    editor.vaults.select(.folder(folder))
    rest(editor)
    spin { editor.session.board != nil }
    let roof = Route.project(Exact("Roof"))
    editor.navigator.go(roof)
    rest(editor)
    let ids = editor.session.board!.openTasks.map { $0.change.expected.noteId }
    precondition(ids.count == 3)
    editor.navigator.go(roof, .card(ids[0]))
    rest(editor)

    let host = NSHostingController(rootView: Shell(editor: editor))
    host.sceneBridgingOptions = .all
    let stage = NSWindow(contentViewController: host)
    stage.isReleasedWhenClosed = false
    stage.setContentSize(NSSize(width: 1180, height: 740))
    stage.makeKeyAndOrderFront(nil)
    defer {
        stage.orderOut(nil)
        stage.contentViewController = nil
        stage.close()
    }
    func controls(_ view: NSView) -> [NSControl] {
        view.subviews.flatMap { ($0 is PopUp.Button || $0 is Segments.Control ? [$0 as! NSControl] : []) + controls($0) }
    }
    func shown() -> [NSControl] { controls(stage.contentView!) }
    spin { shown().count > 3 && shown().allSatisfy(\.isEnabled) }

    // The disk may be slow on this Mac. Only a step that the window has not called slow must leave no trace.
    func calm(_ name: String, _ step: () -> Void) {
        var grey = false
        var late = false
        step()
        let end = Date().addingTimeInterval(0.25)
        while editor.busy || Date() < end {
            late = late || editor.writer.slow
            grey = grey || !shown().allSatisfy(\.isEnabled)
            RunLoop.main.run(until: Date().addingTimeInterval(0.002))
        }
        rest(editor)
        precondition(!grey || late, "\(name) has turned the controls grey")
        spin { shown().allSatisfy(\.isEnabled) }
    }
    calm("The next task") { editor.navigator.go(roof, .card(ids[1])) }
    calm("Editing") { editor.navigator.flip() }
    calm("Reading") { editor.navigator.flip() }
    calm("A status") { editor.projects.set(editor.projects.task!, status: .active) }
    precondition(editor.projects.task?.status == .active)
    calm("The notes") { editor.navigator.go(.notes(Exact("Roof"))) }
    calm("The backlog") { editor.navigator.go(roof, .card(ids[1])) }

    // What is pressed during a short step comes right after it, and it comes once.
    editor.navigator.go(roof, .card(ids[2]))
    precondition(editor.busy)
    editor.navigator.flip(to: true)
    editor.navigator.flip(to: true)
    rest(editor)
    spin { editor.session.place?.source == true }
    rest(editor)
    precondition(editor.session.place?.pick == .card(ids[2]) && editor.session.place?.source == true)
    let last = editor.session.board!.note(id: ids[2])!
    editor.navigator.flip(to: false)
    precondition(editor.busy)
    editor.projects.set(last, status: .blocked)
    rest(editor)
    spin { editor.projects.task?.status == .blocked }
    rest(editor)

    // An edit of a note that has changed meanwhile was meant for another revision.
    editor.writer.perform({}, apply: { editor.projects.set(editor.projects.task!, priority: .low) })
    editor.projects.set(last, status: .done)
    rest(editor)
    spin { editor.projects.task?.priority == .low }
    rest(editor)
    precondition(editor.projects.task?.status == .blocked, "An old revision must not be changed")

    // Two quick edits of one task are both made, and so is one that an arrow follows at once.
    editor.writer.perform({}, apply: {})
    let twice = editor.projects.task!
    editor.projects.act(on: twice) { editor.projects.set(twice, status: .active) }
    editor.projects.act(on: twice) { editor.projects.set(twice, priority: .high) }
    spin { editor.projects.task?.status == .active && editor.projects.task?.priority == .high }
    rest(editor)
    editor.navigator.go(roof, .card(ids[1]))
    editor.projects.set(editor.session.board!.note(id: ids[0])!, status: .blocked)
    editor.navigator.go(roof, .card(ids[2]))
    precondition(editor.busy)
    spin { editor.session.board?.note(id: ids[0])?.status == .blocked && editor.session.place?.pick == .card(ids[2]) }
    rest(editor)

    // A form is sent after a step of something else, and only once.
    editor.forms.propose(.task, title: "Fresh")
    spin { editor.forms.form != nil }
    let form = editor.forms.form!
    editor.writer.perform({}, apply: {})
    editor.forms.submit(form)
    editor.forms.submit(form)
    spin { editor.forms.form == nil }
    rest(editor)
    let titles = editor.session.board!.openTasks.compactMap { editor.session.board!.note(id: $0.change.expected.noteId)?.displayTitle }
    precondition(titles.filter { $0 == "Fresh" }.count == 1)

    // A question waits for the end of a step and comes once.
    var asked = 0
    editor.writer.perform({}, apply: {})
    editor.writer.afterwards(.question) { asked += 1 }
    editor.writer.afterwards(.question) { asked += 1 }
    rest(editor)
    precondition(asked == 1)

    // A save belongs to the note that was open when it was pressed.
    core = (editor.session.store as! WorkingBrowser).vault
    editor.navigator.go(roof, .card(ids[1]))
    rest(editor)
    let other = editor.session.board!.note(id: ids[0])!
    try leaveDraft(other.path) { $0 + "\nmore" }
    let before = editor.writer.doc
    editor.navigator.open(text: other)
    precondition(editor.busy && before == nil)
    editor.notes.save()
    rest(editor)
    RunLoop.main.run(until: Date().addingTimeInterval(0.05))
    rest(editor)
    precondition(editor.writer.doc?.id.path == other.path && editor.writer.draft.hasSuffix("more"))
    precondition(!editor.writer.clean, "The draft of the next note must not be saved by a command for the last one")
    editor.notes.discard()
    rest(editor)

    // A row that could not be opened does not stay marked.
    func tables(_ view: NSView) -> [NSTableView] { ((view as? NSTableView).map { [$0] } ?? []) + view.subviews.flatMap(tables) }
    editor.navigator.go(roof, .card(ids[1]))
    rest(editor)
    editor.navigator.flip(to: true)
    rest(editor)
    let list = tables(stage.contentView!).max { $0.numberOfRows < $1.numberOfRows }!
    spin { list.selectedRowIndexes.count == 1 }
    let marked = list.selectedRow
    let index = app.appendingPathComponent("Working/" + editor.session.vault!)
    try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
    editor.notes.edit(editor.writer.draft + "\nkept", session: editor.notes.opened)
    let refusals = editor.writer.refusals
    let next = (0..<list.numberOfRows).first { $0 != marked && list.delegate?.tableView?(list, shouldSelectRow: $0) != false }!
    list.selectRowIndexes([next], byExtendingSelection: false)
    precondition(list.selectedRow == next)
    spin { editor.writer.refusals > refusals }
    rest(editor)
    precondition(editor.session.place?.pick == .card(ids[1]))
    spin { list.selectedRow == marked }
    try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
    editor.notes.retryDraft()
    rest(editor)
    editor.notes.discard()
    rest(editor)

    // A step that takes long is shown as before.
    editor.writer.perform({ Thread.sleep(forTimeInterval: 0.6) }, apply: {})
    spin { editor.writer.slow && shown().allSatisfy { !$0.isEnabled } }
    rest(editor)
    spin { shown().allSatisfy(\.isEnabled) }

    // Every line of the text is where it was, whether it is read or edited.
    func places() -> [Double] {
        let view = PlainText.note as! PlainText.Field
        let layout = view.layoutManager!
        layout.ensureLayout(for: view.textContainer!)
        return ["Head", "First", "loose", "ready", "Middle", "Second", "Same", "Third"].map {
            let place = (view.string as NSString).range(of: $0)
            precondition(place.location != NSNotFound, $0)
            let glyph = layout.glyphIndexForCharacter(at: place.location)
            return Double(layout.lineFragmentRect(forGlyphAt: glyph, effectiveRange: nil).minY + layout.location(forGlyphAt: glyph).y)
        }
    }
    editor.navigator.go(roof, .card(ids[1]))
    rest(editor)
    editor.navigator.flip(to: false)
    rest(editor)
    spin { PlainText.note is PageText.Field }
    let read = places()
    editor.navigator.flip(to: true)
    rest(editor)
    spin { PlainText.note.map { !($0 is PageText.Field) } == true }
    let edited = places()
    precondition(zip(read, edited).allSatisfy { abs($0 - $1) < 1.5 }, "The text jumps: \(read) \(edited)")
}
