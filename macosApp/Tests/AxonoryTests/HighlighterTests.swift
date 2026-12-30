import Foundation
import Testing

@testable import Axonory

/// Moving the cursor in a long note only repaints the signs that enter or leave the cursor's scope.
@Test func cursorMoveDiffsMinimallyOnLongNote() {
    let part = "## Шаг\n\nСажаем **кедр** и поливаем.\n\n"
    let text = String(repeating: part, count: 2_000)
    let markup = Highlighter.read(text, source: false)
    let firstBold = (text as NSString).range(of: "кедр")
    let farCursor = NSRange(location: (text as NSString).length - part.utf16.count, length: 0)

    let atStart = Highlighter.stretches(markup, at: NSRange(location: 0, length: 0))
    let atBold = Highlighter.stretches(markup, at: firstBold)
    let atFar = Highlighter.stretches(markup, at: farCursor)

    let revealChanges = Highlighter.changes(from: atStart, to: atBold, edited: 0..<0, shift: 0)
    #expect(!revealChanges.isEmpty)
    #expect(revealChanges.count <= 4)

    let jumpChanges = Highlighter.changes(from: atBold, to: atFar, edited: 0..<0, shift: 0)
    #expect(!jumpChanges.isEmpty)
    #expect(jumpChanges.count <= 8)
}

/// A single-character insertion in a long note only emits stretches touching the edited range.
@Test func singleCharacterEditDiffsMinimallyOnLongNote() {
    let part = "## Шаг\n\nСажаем **кедр** и поливаем.\n\n"
    let original = String(repeating: part, count: 2_000)
    let insertAt = (part as NSString).length * 500 + 3
    let ns = NSMutableString(string: original)
    ns.insert("а", at: insertAt)
    let updated = ns as String

    let caretBefore = NSRange(location: insertAt, length: 0)
    let caretAfter = NSRange(location: insertAt + 1, length: 0)
    let oldStretches = Highlighter.stretches(Highlighter.read(original, source: false), at: caretBefore)
    let newStretches = Highlighter.stretches(Highlighter.read(updated, source: false), at: caretAfter)

    let changes = Highlighter.changes(from: oldStretches, to: newStretches, edited: insertAt..<(insertAt + 1), shift: 1)
    #expect(!changes.isEmpty)
    #expect(changes.count <= 4)
    for stretch in changes {
        #expect(stretch.start >= insertAt - part.utf16.count && stretch.end <= insertAt + part.utf16.count)
    }
}
