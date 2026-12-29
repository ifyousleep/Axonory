import SwiftUI
import VaultCore

/// Temporary: the first part of the keyboard scenario, which goes on after a failed wait and tells what it sees.
@MainActor func probeScenario() throws {
    @MainActor func all<T: NSView>(_ type: T.Type, in view: NSView) -> [T] {
        (view as? T).map { [$0] } ?? view.subviews.flatMap { all(type, in: $0) }
    }
    Trace.on = true
    defer { Trace.on = false }
    editor = start()
    editor.vaults.select(.sample)
    rest(editor)
    editor.navigator.go(
        .project(Exact(editor.session.board!.projects.first!)), .card(editor.session.board!.openTasks.first!.change.expected.noteId))
    rest(editor)
    let host = NSHostingController(rootView: Shell(editor: editor))
    host.sceneBridgingOptions = .all
    let stage = NSWindow(contentViewController: host)
    stage.isReleasedWhenClosed = false
    stage.setContentSize(NSSize(width: 1180, height: 740))
    stage.makeKeyAndOrderFront(nil)
    var last = ""
    @MainActor func look() {
        let views = all(NSTextView.self, in: stage.contentView!).map { Trace.name($0) }.joined(separator: ",")
        let now =
            "place \(String(describing: editor.session.place?.source)) idle \(editor.writer.idle) doc \(editor.writer.doc != nil)"
            + " task \(editor.projects.task != nil) details \(editor.session.details != nil) wanted \(String(describing: editor.session.wanted))"
            + " first \(Trace.name(stage.firstResponder)) note \(Trace.name(PlainText.note)) typing \(PlainText.typing) key \(stage.isKeyWindow)"
            + " texts [\(views)] menus \(all(PopUp.Button.self, in: stage.contentView!).map(\.isEnabled))"
        if now != last { Trace.log(now) }
        last = now
    }
    @MainActor func wait(_ name: String, _ done: () -> Bool) {
        let limit = Date().addingTimeInterval(4)
        while !done() {
            look()
            guard Date() < limit else { return Trace.log("FAILED \(name)") }
            RunLoop.main.run(until: Date().addingTimeInterval(0.005))
        }
        look()
        Trace.log("ok \(name)")
    }
    @MainActor func flip(to index: Int) {
        var control: NSSegmentedControl?
        wait("picker \(index)") {
            control = all(NSSegmentedControl.self, in: stage.contentView!.superview!).first {
                $0.segmentCount == 2 && $0.label(forSegment: 1) == "Editing"
            }
            return control?.isEnabled == true
        }
        control?.selectedSegment = index
        control?.sendAction(control!.action, to: control!.target)
        wait("place \(index)") { editor.writer.idle && editor.session.place?.source == (index == 1) }
    }
    for index in 0..<3 {
        Trace.log("STEP \(index)")
        wait("menus") {
            all(PopUp.Button.self, in: stage.contentView!).count > 1
                && all(PopUp.Button.self, in: stage.contentView!).allSatisfy(\.isEnabled)
        }
        let menu = all(PopUp.Button.self, in: stage.contentView!)[index % 2]
        Trace.log("menu \(stage.makeFirstResponder(menu))")
        flip(to: 1)
        wait("editor types") { PlainText.typing && PlainText.note?.isEditable == true }
        flip(to: 0)
        wait("page types") { PlainText.typing && PlainText.note is PageText.Field }
        if !PlainText.typing {
            Trace.log("by hand \(PlainText.focus())")
            wait("after hand") { false }
        }
    }
    stage.orderOut(nil)
    stage.contentViewController = nil
    stage.close()
}
