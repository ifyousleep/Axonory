import SwiftUI
import VaultCore

/// The source shows its markup, whatever is typed, and bold and italic are one step for undo.
@MainActor func markupScenario() throws {
    var text = ""
    var marks: Mark?
    var size = 15.0
    let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 760, height: 400), styleMask: [], backing: .buffered, defer: true)
    defer { window.orderOut(nil) }
    @MainActor func field(_ view: NSView) -> NSTextView? { view as? NSTextView ?? view.subviews.lazy.compactMap(field).first }
    @MainActor func shown(_ source: Bool) -> PlainText {
        PlainText(
            text: Binding(get: { text }, set: { text = $0 }), label: "Текст",
            page: Page(size: size, source: source, mark: marks) { marks = $0 }
        ) {}
    }
    @MainActor func open(_ value: String, source: Bool = false) -> NSTextView {
        (text, marks) = (value, nil)
        window.contentView = NSHostingView(rootView: shown(source))
        window.contentView!.layoutSubtreeIfNeeded()
        let view = field(window.contentView!)!
        window.makeFirstResponder(view)
        RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        return view
    }
    @MainActor func place(_ words: String, _ view: NSTextView) -> NSRange {
        let range = (view.string as NSString).range(of: words)
        precondition(range.location != NSNotFound, words)
        return range
    }
    @MainActor func look(_ words: String, _ view: NSTextView) -> [NSAttributedString.Key: Any] {
        view.textStorage!.attributes(at: place(words, view).location, effectiveRange: nil)
    }
    @MainActor func font(_ words: String, _ view: NSTextView) -> NSFont { look(words, view)[.font] as! NSFont }
    @MainActor func color(_ words: String, _ view: NSTextView) -> NSColor { look(words, view)[.foregroundColor] as! NSColor }
    @MainActor func bold(_ words: String, _ view: NSTextView) -> Bool { font(words, view).fontDescriptor.symbolicTraits.contains(.bold) }
    /// What was typed step by step looks like the same text that was opened. Emoji have a font of their own.
    @MainActor func agree(_ view: NSTextView, _ after: String, source: Bool = false) {
        let fresh = NSTextView(usingTextLayoutManager: false)
        fresh.string = view.string
        Painter().dress(fresh, size: size, source: source)
        precondition(view.textStorage!.isEqual(to: fresh.textStorage!), after)
    }
    @MainActor func press(_ kind: MarkdownMarkKind) {
        RunLoop.main.run(until: Date().addingTimeInterval(0.01))
        PlainText.toggle(kind)
        RunLoop.main.run(until: Date().addingTimeInterval(0.01))
    }
    let anywhere = NSRange(location: NSNotFound, length: 0)

    // Everything that the page knows, on the letters of the source.
    var view = open(
        "# Лес 🌲\n\nСажаем **кедр** и *сосну*, ~~ель~~ `код` [[Почва|там]].\n\n- [x] готово\n- [ ] копать\n\n> цитата\n\n```\nlet a = 1\n```\n"
    )
    precondition(font("Лес", view).pointSize == 24 && font("# ", view).pointSize == 24 && color("# ", view) == .secondaryLabelColor)
    precondition(bold("кедр", view) && !bold("**", view) && !bold("Сажаем", view) && color("**", view) == .secondaryLabelColor)
    precondition(font("сосну", view).fontDescriptor.symbolicTraits.contains(.italic) && look("ель", view)[.strikethroughStyle] != nil)
    precondition(font("код", view).isFixedPitch && look("код", view)[.backgroundColor] != nil && font("let a", view).isFixedPitch)
    precondition(
        color("там", view) == .controlAccentColor && look("там", view)[.link] == nil && color("[[Почва", view) == .secondaryLabelColor)
    precondition(color("готово", view) == .secondaryLabelColor && color("копать", view) == .textColor)
    precondition(color("цитата", view) == .secondaryLabelColor && !view.writablePasteboardTypes.contains(.rtf))
    agree(view, "opened")

    // Keys, a fence that changes everything below it, input methods and undo.
    view.setSelectedRange(NSRange(location: place("Сажаем", view).location, length: 0))
    for key in ["`", "`", "`", "\n"] {
        view.insertText(key, replacementRange: anywhere)
        agree(view, key)
    }
    precondition(font("кедр", view).isFixedPitch && !bold("кедр", view))
    view.undoManager!.undo()
    agree(view, "undo")
    precondition(bold("кедр", view) && view.string.contains("\n\nСажаем"), "One undo for one run of keys")
    view.undoManager!.redo()
    agree(view, "redo")
    view.undoManager!.undo()
    view.setSelectedRange(place("кедр", view))
    view.setMarkedText("ni", selectedRange: NSRange(location: 2, length: 0), replacementRange: anywhere)
    view.setMarkedText("nihao", selectedRange: NSRange(location: 5, length: 0), replacementRange: anywhere)
    view.unmarkText()
    precondition(text.contains("**nihao**") && bold("nihao", view))
    agree(view, "unmarked")
    view.selectAll(nil)
    view.insertText("", replacementRange: anywhere)
    view.insertText("просто", replacementRange: anywhere)
    precondition(!bold("просто", view) && font("просто", view).pointSize == 15)
    agree(view, "replaced")

    // The line after a heading is as high as its letters will be, before the first of them and at the end of the text.
    view = open("# Лес")
    view.setSelectedRange(NSRange(location: 5, length: 0))
    view.insertText("\n", replacementRange: anywhere)
    precondition((view.typingAttributes[.font] as! NSFont).pointSize == 15, "\(view.typingAttributes)")

    // Another size in the middle of unfinished letters, which stand for a longer text.
    view = open("Сажаем **кедр** и **сосну**")
    view.selectAll(nil)
    view.setMarkedText("n", selectedRange: NSRange(location: 1, length: 0), replacementRange: anywhere)
    size = 16
    (window.contentView as! NSHostingView<PlainText>).rootView = shown(false)
    RunLoop.main.run(until: Date().addingTimeInterval(0.05))
    view.unmarkText()
    precondition(view.string == "n" && text == "n" && font("n", view).pointSize == 16, text)
    size = 15

    // Whatever is typed, in whatever place.
    var random = Lots(seed: 20_261_229)
    let pieces = ["\n", "# ", "- [x] ", "> ", "```\n", "`", "**", "*", "~~", "[[", "]]", "\r\n", " ", "слово", "🌲", "и\u{306}", ""]
    view = open("Лес\n")
    for step in 0..<1500 {
        let letters = view.string as NSString
        // A person cannot get between the halves of an emoji.
        let ends = [0, 1].map { _ in
            let place = Int.random(in: 0...letters.length, using: &random)
            return place < letters.length ? letters.rangeOfComposedCharacterSequence(at: place).location : place
        }
        let start = ends.min()!
        let range = NSRange(location: start, length: ends.max()! - start < 12 ? ends.max()! - start : 0)
        view.insertText(pieces.randomElement(using: &random)!, replacementRange: range)
        // Every key of a person is an event of its own, and undo counts by them.
        RunLoop.main.run(until: Date().addingTimeInterval(0.001))
        if step % 7 == 0 { view.undoManager!.undo() }
        agree(view, "step \(step): \(view.string.debugDescription)")
    }

    // The commands of the menu.
    view = open("Сажаем кедр и сосну\n")
    view.setSelectedRange(place("кедр", view))
    press(.strong)
    precondition(text == "Сажаем **кедр** и сосну\n" && view.selectedRange() == place("кедр", view) && bold("кедр", view))
    press(.emphasis)
    precondition(text == "Сажаем ***кедр*** и сосну\n", text)
    agree(view, "toggled")
    view.undoManager!.undo()
    precondition(text == "Сажаем **кедр** и сосну\n", text)
    view.undoManager!.undo()
    precondition(text == "Сажаем кедр и сосну\n" && !bold("кедр", view), text)
    // The signs wait for letters, and the same key leads out of them.
    view.setSelectedRange(NSRange(location: 0, length: 0))
    press(.strong)
    view.insertText("Лес", replacementRange: anywhere)
    press(.strong)
    view.insertText(" ", replacementRange: anywhere)
    precondition(text == "**Лес** Сажаем кедр и сосну\n" && bold("Лес", view) && !bold("Сажаем", view), text)

    // The whole file has one width. Its header is quiet, and no command changes it.
    let header = "---\ntitle: \"**а**\"\n---\n"
    view = open(header + "# Лес\n", source: true)
    precondition(font("Лес", view).isFixedPitch && font("Лес", view).pointSize == 15 && bold("Лес", view) && !bold("а**", view))
    precondition(color("title", view) == .secondaryLabelColor)
    view.setSelectedRange(place("title", view))
    press(.strong)
    precondition(text == header + "# Лес\n")
    agree(view, "whole file", source: true)

    // Multi-line inline code and Markdown links stay intact under Bold/Italic.
    view = open("`первое слово\nвторое`")
    view.setSelectedRange(place("второе", view))
    press(.strong)
    precondition(text == "**`первое слово\nвторое`**", text)
    view.undoManager!.undo()
    precondition(text == "`первое слово\nвторое`", text)
    view = open("[первая\nчасть](https://example.com)")
    view.setSelectedRange(place("часть", view))
    press(.emphasis)
    precondition(text == "*[первая\nчасть](https://example.com)*", text)
    agree(view, "multiline link")

    // Another size, and a long text that is read behind the scenes while the user goes on typing.
    let part = "## Шаг\n\nСажаем **кедр** и поливаем.\n\n"
    view = open(String(repeating: part, count: 2_000))
    size = 20
    (window.contentView as! NSHostingView<PlainText>).rootView = shown(false)
    RunLoop.main.run(until: Date().addingTimeInterval(0.05))
    precondition(font("Шаг", view).pointSize == 26 && font("Сажаем", view).pointSize == 20)
    var slowest = 0.0
    view.setSelectedRange(NSRange(location: 0, length: 0))
    for key in ["*", "*", "а", "*", "*", "\n"] {
        let start = Date()
        view.insertText(key, replacementRange: anywhere)
        slowest = max(slowest, Date().timeIntervalSince(start))
        RunLoop.main.run(until: Date().addingTimeInterval(0.01))
    }
    spin { bold("а**", view) }
    agree(view, "long")
    precondition(slowest < 0.1, "\(slowest)")
    // Longer than any page: plain.
    view = open(String(repeating: part, count: 300_000 / part.utf16.count + 1))
    precondition(!bold("кедр", view) && font("Шаг", view).pointSize == 20)
}

/// The same steps in every run.
private struct Lots: RandomNumberGenerator {
    var seed: UInt64
    mutating func next() -> UInt64 {
        seed = seed &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407
        return seed ^ (seed >> 29)
    }
}
