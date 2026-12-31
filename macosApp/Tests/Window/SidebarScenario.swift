import SwiftUI
import VaultCore

/// Read the project rows as VoiceOver does, including when another project is selected.
@MainActor func sidebarScenario() {
    editor.vaults.select(.sample)
    rest(editor)
    let vault = editor.session.vault!
    editor.navigator.go(.project(Exact("Forest")))
    rest(editor)

    let host = NSHostingController(rootView: Sidebar(editor: editor, details: .constant(false)).listStyle(.sidebar))
    let window = NSWindow(contentViewController: host)
    window.isReleasedWhenClosed = false
    window.setContentSize(NSSize(width: 200, height: 420))
    let hand = Hand(window)
    window.makeKeyAndOrderFront(nil)
    defer {
        window.orderOut(nil)
        window.contentViewController = nil
        window.close()
    }

    func counts(_ forest: Int32, _ garden: Int32, line: UInt = #line) {
        rest(editor)
        spin(line: line) {
            hand.hasValue(TextsKt.openCount(n: forest), for: "Forest")
                && hand.hasValue(TextsKt.openCount(n: garden), for: "Garden")
        }
    }

    counts(2, 1)
    editor.projects.toggle(find("Forest/Plan.md"))
    counts(1, 1)
    let maple = find("Forest/Watering.md")
    precondition(editor.projects.assign(maple.version.noteId, to: Exact("Garden")))
    counts(0, 2)
    editor.vaults.select(.sample)
    counts(2, 1)
    editor.vaults.select(.working(vault))
    counts(0, 2)
    editor.trash.ask(editor.session.board!.note(id: maple.version.noteId)!.version)
    rest(editor)
    editor.trash.send(TrashIntentDelete.shared)
    counts(0, 1)
}
