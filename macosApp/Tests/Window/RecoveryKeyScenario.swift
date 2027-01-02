import SwiftUI

/// The sheet with a new recovery key copies it after a press, and only then.
@MainActor func recoveryKeyScenario() throws {
    let key = "0123-4567-89AB-CDEF-GHJK-MNPQ-RST"  // synthetic
    let board = NSPasteboard.withUniqueName()
    defer { board.releaseGlobally() }
    var agreed = false
    let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 420, height: 260), styleMask: [], backing: .buffered, defer: true)
    window.contentView = NSHostingView(rootView: NewKeySheet(key: key, board: board) { agreed = true })
    window.contentView!.layoutSubtreeIfNeeded()
    let hand = Hand(window)
    spin { hand.shows(key) }
    precondition(board.string(forType: .string) == nil && !hand.shows(localized("Key copied")))
    hand.press(localized("Copy the recovery key"))
    spin { hand.shows(localized("Key copied")) }
    precondition(board.string(forType: .string) == key && board.types!.contains(.concealed))
    precondition(!agreed, "Copying is not the answer to the question")
    window.contentView = nil
}
