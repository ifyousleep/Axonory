import SwiftUI
import VaultCore

/// Gives the keyboard to the text of the open note. Another mode or another note has a text view of its own, which SwiftUI mounts
/// a moment after the request. Until then the old view would take the keyboard along, and SwiftUI hands it to the list.
@MainActor final class TextFocus {
    /// What the window is going to show.
    struct Aim: Equatable {
        let place: Place?
        /// The session of the text and whether it is a page to read.
        let session: Int
        let page: Bool
    }

    /// Every shell that is alive. A window that was put away may still have one, with a text of its own.
    private static let shells = NSHashTable<TextFocus>.weakObjects()

    /// Lies behind the content and knows the window of this shell.
    private weak var anchor: NSView? { didSet { Self.shells.add(self) } }
    private var seen: Bool { anchor?.window?.isVisible == true }

    /// Another shell is on the screen instead of this one, and requests are meant for that one.
    var yields: Bool { !seen && Self.shells.allObjects.contains { $0.seen } }

    /// The keyboard is in a text of this window, whatever SwiftUI knows about it.
    var holds: Bool { anchor?.window?.firstResponder is PlainText.Field }

    /// SwiftUI can still report the list after its table has left the window.
    var listFocused: Bool { anchor?.window?.firstResponder is NSTableView }

    /// The keyboard was taken to another control. It stays there.
    private var moved = false

    /// Ends when the view has kept the keyboard through the change, or when nobody waits for it any more.
    /// To take the keyboard once is not enough: SwiftUI may go on with the change and hand it to the list.
    func give(_ first: Aim, now: () -> Aim?) async {
        var aim = first
        var kept = 0
        moved = false
        for _ in 0..<10 {
            var view: PlainText.Field?
            if let window = anchor?.window, let field = PlainText.field(in: window, session: aim.session, page: aim.page) {
                kept = window.firstResponder === field ? kept + 1 : 0
                if kept == 2 { return }
                watch(field)
                if kept == 0 { window.makeFirstResponder(field) }
                view = field
            } else {
                kept = 0
            }
            try? await Task.sleep(for: .milliseconds(50))
            view?.left = nil
            // A newer request, the user or another place.
            guard !Task.isCancelled, !moved, let next = now(), next.place == aim.place else { return }
            if next != aim { (aim, kept) = (next, 0) }
        }
    }

    private func watch(_ view: PlainText.Field) {
        let begun = ProcessInfo.processInfo.systemUptime
        view.left = { [weak self, weak view] in
            // A click or Tab after the request, not the event that has asked for the change.
            let event = NSApp.currentEvent.flatMap { $0.timestamp > begun ? $0 : nil }
            let chosen = event.map { $0.type == .leftMouseDown || $0.type == .keyDown && $0.keyCode == 48 } ?? false
            DispatchQueue.main.async { [weak self, weak view] in
                guard let self, let view, let next = view.window?.firstResponder, next !== view else { return }
                // While views are replaced, SwiftUI itself leaves the keyboard to the window or to a list.
                let text = next is NSText && !(next is PlainText.Field)
                let control = text || next is NSControl && !(next is NSTableView)
                if chosen || control { self.moved = true }
            }
        }
    }

    struct Anchor: NSViewRepresentable {
        let focus: TextFocus

        func makeNSView(context: Context) -> NSView {
            let view = NSView()
            focus.anchor = view
            return view
        }
        func updateNSView(_ view: NSView, context: Context) { focus.anchor = view }
    }
}
