import SwiftUI
import VaultCore

/// The source shows its markup, whatever is typed, and bold and italic are one step for undo.
@MainActor func markupScenario() throws {
    var text = ""
    var marks: Mark?
    var sent = [String]()
    var size = 15.0
    let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 760, height: 400), styleMask: [], backing: .buffered, defer: true)
    defer { window.orderOut(nil) }
    @MainActor func field(_ view: NSView) -> NSTextView? { view as? NSTextView ?? view.subviews.lazy.compactMap(field).first }
    @MainActor func shown(_ source: Bool) -> PlainText {
        PlainText(
            text: Binding(get: { text }, set: { text = $0 }), label: "Текст",
            page: Page(size: size, source: source, mark: marks) { marks = $0 }, browse: { sent.append($0) }, escape: {}
        )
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
        Painter().dress(fresh, size: size, source: source, at: Painter.touched(view))
        precondition(view.textStorage!.isEqual(to: fresh.textStorage!), after)
    }
    @MainActor func press(_ kind: MarkdownMarkKind) {
        RunLoop.main.run(until: Date().addingTimeInterval(0.01))
        PlainText.toggle(kind)
        RunLoop.main.run(until: Date().addingTimeInterval(0.01))
    }
    @MainActor func live(_ words: String, _ view: NSTextView) -> Live? { (look(words, view)[.live] as? Int).flatMap(Live.init) }
    /// The room that the words take in their line, up to the letter behind them.
    @MainActor func width(_ words: String, _ view: NSTextView) -> Double {
        let layout = view.layoutManager!
        layout.ensureLayout(for: view.textContainer!)
        let range = place(words, view)
        let ends = [range.location, range.upperBound].map { layout.location(forGlyphAt: layout.glyphIndexForCharacter(at: $0)).x }
        return ends[1] - ends[0]
    }
    @MainActor func put(_ words: String, _ view: NSTextView) {
        view.setSelectedRange(NSRange(location: place(words, view).location, length: 0))
    }
    let anywhere = NSRange(location: NSNotFound, length: 0)

    // Everything that the page knows, on the letters of the source.
    var view = open(
        "# Лес 🌲\n\nСажаем **кедр** и *сосну*, ~~ель~~ `код` [[Почва|там]].\n\n- [x] готово\n- [ ] копать\n\n> цитата\n\n```\nlet a = 1\n```\n"
    )
    precondition(font("Лес", view).pointSize == 24 && font("# ", view).pointSize == 24 && color("# ", view) == .secondaryLabelColor)
    precondition(bold("кедр", view) && !bold("**", view) && !bold("Сажаем", view) && live("**", view) == .hidden)
    precondition(font("сосну", view).fontDescriptor.symbolicTraits.contains(.italic) && look("ель", view)[.strikethroughStyle] != nil)
    precondition(font("код", view).isFixedPitch && look("код", view)[.backgroundColor] != nil && font("let a", view).isFixedPitch)
    precondition(
        color("там", view) == .controlAccentColor && look("там", view)[.link] == nil && live("[[Почва", view) == .hidden)
    precondition(color("готово", view) == .secondaryLabelColor && color("копать", view) == .textColor)
    precondition(color("цитата", view) == .secondaryLabelColor && !view.writablePasteboardTypes.contains(.rtf))
    agree(view, "opened")

    // The signs come back where the cursor is, and nothing of it reaches the text, undo or the clipboard.
    let opened = view.string
    precondition(live("# ", view) == nil && live("- [x]", view) == .hidden && live("[x]", view) == .done && live("[ ]", view) == .open)
    precondition(live("> ", view) == .hidden && live("```", view) == .clear && look("цитата", view)[.bar] != nil)
    precondition(look("let a", view)[.plate] != nil && look("цитата", view)[.plate] == nil)
    let (hidden, bare) = (width("**", view), width("**кедр**", view))
    precondition(abs(hidden) < 1 && abs(bare - width("кедр", view)) < 1, "\(hidden) \(bare)")
    let row = view.layoutManager!.lineFragmentRect(forGlyphAt: 0, effectiveRange: nil).height
    put("едр", view)
    precondition(live("**", view) == nil && color("**", view) == .secondaryLabelColor && width("**кедр**", view) > bare + 8)
    precondition(live("# ", view) == .hidden && live("*сосну", view) == .hidden)
    precondition(view.layoutManager!.lineFragmentRect(forGlyphAt: 0, effectiveRange: nil).height == row, "A heading keeps its height")
    agree(view, "in bold")
    put("] копать", view)
    precondition(live("- [ ]", view) == nil && live("[ ]", view) == nil && live("[x]", view) == .done && live("**", view) == .hidden)
    put("let a", view)
    precondition(live("```", view) == nil)
    view.selectAll(nil)
    precondition(["# ", "**", "[[", "[x]", "> ", "```"].allSatisfy { live($0, view) == nil })
    let clipboard = NSPasteboard.withUniqueName()
    precondition(view.writeSelection(to: clipboard, types: view.writablePasteboardTypes) && clipboard.string(forType: .string) == opened)
    clipboard.releaseGlobally()
    window.makeFirstResponder(nil)
    precondition(["# ", "**", "[[", "> "].allSatisfy { live($0, view) == .hidden })
    precondition(view.string == opened && text == opened && !view.undoManager!.canUndo)
    window.makeFirstResponder(view)
    precondition(live("# ", view) == nil)

    // A click on a check is one step for undo, and the cursor stays. A click beside it is a click in the text.
    @MainActor func middle(_ words: String, _ view: NSTextView) -> NSPoint {
        let layout = view.layoutManager!
        let rect = layout.boundingRect(
            forGlyphRange: layout.glyphRange(forCharacterRange: place(words, view), actualCharacterRange: nil), in: view.textContainer!)
        return NSPoint(x: rect.midX + view.textContainerOrigin.x, y: rect.midY + view.textContainerOrigin.y)
    }
    @MainActor func click(_ point: NSPoint, _ view: NSTextView) {
        let event = NSEvent.mouseEvent(
            with: .leftMouseDown, location: view.convert(point, to: nil), modifierFlags: [], timestamp: 0,
            windowNumber: window.windowNumber, context: nil, eventNumber: 0, clickCount: 1, pressure: 1)!
        view.mouseDown(with: event)
        RunLoop.main.run(until: Date().addingTimeInterval(0.01))
    }
    put("едр", view)
    let caret = view.selectedRange()
    let page = view as! PlainText.Field
    precondition(page.check(at: middle("копать", view)) == nil && page.check(at: middle("цитата", view)) == nil)
    click(middle("[ ]", view), view)
    precondition(text == opened.replacingOccurrences(of: "[ ]", with: "[x]") && view.selectedRange() == caret, text)
    agree(view, "ticked")
    click(middle("[x] готово".replacingOccurrences(of: " готово", with: ""), view), view)
    precondition(text.contains("- [ ] готово") && text.contains("- [x] копать"), text)
    view.undoManager!.undo()
    view.undoManager!.undo()
    precondition(text == opened, text)
    agree(view, "ticks undone")
    put("Сажаем", view)
    PlainText.check()
    precondition(text.contains("\n- [ ] Сажаем") && live("[ ] Сажаем", view) == .open, text)
    PlainText.check()
    precondition(text.contains("\n- [x] Сажаем"), text)
    view.undoManager!.undo()
    view.undoManager!.undo()
    precondition(text == opened, text)

    // Clicking a stale drawn checkbox offset does nothing (never creates a new task).
    let stale = "- [ ] а\n- б\n- x[ ] в\nпросто"
    view = open(stale)
    put("просто", view)
    let staleCaret = view.selectedRange()
    let staleField = view as! PlainText.Field
    for bad in [place("- б", view).location, place("x[ ]", view).location + 1, place("просто", view).location] {
        staleField.ticked?(bad)
    }
    precondition(text == stale && view.selectedRange() == staleCaret, text)
    // Check command refuses multiline code, multiline links, and CRLF closing fences.
    for (blocked, target) in [
        ("`первое\nвторое`", "второе"),
        ("[первая\nчасть](https://example.com)", "часть"),
        ("```\r\na\r\n```\r\n", "\r\n"),
    ] {
        view = open(blocked)
        let at = target == "\r\n" ? (blocked as NSString).length - 1 : place(target, view).location
        view.setSelectedRange(NSRange(location: at, length: 0))
        PlainText.check()
        precondition(text == blocked, blocked)
    }
    // Whole file keeps quotes, code blocks and completed tasks plain (no bar, plate, or dimmed text).
    view = open("---\ntitle: \"**а**\"\n---\n> цитата\n\n```\nlet a = 1\n```\n\n- [x] готово\n", source: true)
    precondition(look("цитата", view)[.bar] == nil, "No quote bar in whole file")
    precondition(look("let a", view)[.plate] == nil, "No code plate in whole file")
    precondition(color("готово", view) == .textColor, "Done task is not dimmed in whole file")
    agree(view, "whole file plain", source: true)

    // Lines above the cursor become shorter, and its own line stays in sight where it was.
    let wide = "**" + String(repeating: "кедр ", count: 18) + "[сосна](" + String(repeating: "а", count: 60) + ".md) и ель**\n\n"
    view = open(wide + String(repeating: "Шаг\n\n", count: 60) + "Конец")
    put("сосна", view)
    view.layoutManager!.ensureLayout(for: view.textContainer!)
    view.scroll(NSPoint(x: 0, y: 30))
    @MainActor func line(_ words: String, _ view: NSTextView) -> Double { middle(words, view).y - view.visibleRect.minY }
    let (tall, before) = (middle("Конец", view).y, line("Шаг", view))
    put("Шаг", view)
    precondition(middle("Конец", view).y < tall, "The signs above have gone")
    precondition(abs(line("Шаг", view) - before) < 1, "\(line("Шаг", view)) \(before)")
    // At the very top (minY == 0), expanding a hidden link target above the cursor still keeps its line in place.
    view = open("[[" + String(repeating: "а", count: 140) + "|хвост]]\n\n" + String(repeating: "Шаг\n\n", count: 40))
    put("Шаг", view)
    view.layoutManager!.ensureLayout(for: view.textContainer!)
    view.scroll(.zero)
    let beforeExpand = line("хвост", view)
    precondition(view.visibleRect.minY == 0)
    put("хвост", view)
    precondition(view.visibleRect.minY > 0, "Expected scroll down when signs expand above cursor at top")
    precondition(abs(line("хвост", view) - beforeExpand) < 1, "\(line("хвост", view)) \(beforeExpand)")

    // A text of nothing but signs, and a last line that shows no letter.
    for odd in ["> ", "а\n> ", "```", "# а\n```\n```", "- [ ] ", "---", "а\n---", "**а**\n> \n> "] {
        view = open(odd)
        window.makeFirstResponder(nil)
        view.layoutManager!.ensureLayout(for: view.textContainer!)
        view.display()
        window.makeFirstResponder(view)
        view.setSelectedRange(NSRange(location: (odd as NSString).length, length: 0))
        view.insertText("б", replacementRange: anywhere)
        precondition(text == odd + "б" && look("б", view)[.live] == nil, odd)
        agree(view, odd)
    }

    view = open(opened)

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
    precondition(live("# ", view) == nil, "The whole file is plain Markdown")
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
    view.setSelectedRange(NSRange(location: 0, length: 0))
    for key in ["*", "*", "а", "*", "*"] {
        view.insertText(key, replacementRange: anywhere)
    }
    // Past Painter.quick, highlighting runs off the main thread so keystrokes do not stall.
    precondition(!bold("а**", view), "Long note must highlight off the main thread")
    RunLoop.main.run(until: Date().addingTimeInterval(0.01))
    view.insertText("\n", replacementRange: anywhere)
    RunLoop.main.run(until: Date().addingTimeInterval(0.01))
    spin { bold("а**", view) }
    agree(view, "long")
    // The cursor goes from word to word of a long text, toggling live signs where it lands.
    precondition(live("**кедр", view) == .hidden)
    for step in 1...20 {
        view.setSelectedRange(NSRange(location: step * part.utf16.count * 90 + 20, length: 0))
    }
    agree(view, "long, elsewhere")
    put("кедр", view)
    precondition(live("**кедр", view) == nil)
    // Brackets on separate lines are not labels. All offsets are UTF-16, even across CRLF and emoji.
    let multi = "Before [\r\none🌲\r\ntwo\r\n](https://example.org/docs) after"
    for input in [multi, multi.replacingOccurrences(of: "\r\n", with: "\n")] {
        let labels = Highlighter.read(input, source: false).links
        precondition(labels.map { (input as NSString).substring(with: NSRange($0.label)) } == ["one🌲", "two"])
        precondition(labels.allSatisfy { $0.address == "https://example.org/docs" && $0.whole == labels.first?.whole })
    }

    // A real press and release on a collapsed label leaves the unsaved buffer and selection alone.
    let url = "https://github.com/example/docs?q=1#test"
    view = open("private words\n\n[Guide](\(url)) and [bad](file:///tmp/x)")
    view.insertText("new ", replacementRange: NSRange(location: 0, length: 0))
    put("private", view)
    RunLoop.main.run(until: Date().addingTimeInterval(0.1))
    let draft = view.string
    let webSelection = view.selectedRange()
    let point = middle("Guide", view)
    let up = NSEvent.mouseEvent(
        with: .leftMouseUp, location: view.convert(point, to: nil), modifierFlags: [], timestamp: 0,
        windowNumber: window.windowNumber, context: nil, eventNumber: 1, clickCount: 1, pressure: 0)!
    click(point, view)
    precondition(sent.isEmpty)
    view.mouseUp(with: up)
    precondition(sent == [url] && view.string == draft && view.selectedRange() == webSelection)

    view.isEditable = false
    click(point, view)
    view.mouseUp(with: up)
    precondition(sent == [url, url] && view.string == draft && view.selectedRange() == webSelection)

    // A drag that starts on the label selects text instead of following the link.
    let drag = NSEvent.mouseEvent(
        with: .leftMouseDragged, location: view.convert(middle("and", view), to: nil), modifierFlags: [], timestamp: 0,
        windowNumber: window.windowNumber, context: nil, eventNumber: 3, clickCount: 1, pressure: 1)!
    let release = NSEvent.mouseEvent(
        with: .leftMouseUp, location: drag.locationInWindow, modifierFlags: [], timestamp: 0,
        windowNumber: window.windowNumber, context: nil, eventNumber: 4, clickCount: 1, pressure: 0)!
    click(point, view)
    NSApp.postEvent(release, atStart: true)
    view.mouseDragged(with: drag)
    precondition(sent.count == 2 && view.selectedRange().length > 0 && view.string == draft)
    put("private", view)

    // Modified clicks belong to NSTextView, which consumes mouseUp while extending the selection.
    let shift = NSEvent.mouseEvent(
        with: .leftMouseDown, location: view.convert(point, to: nil), modifierFlags: [.shift], timestamp: 0,
        windowNumber: window.windowNumber, context: nil, eventNumber: 2, clickCount: 1, pressure: 1)!
    NSApp.postEvent(up, atStart: true)
    view.mouseDown(with: shift)
    precondition(sent.count == 2 && view.selectedRange().length > 0 && view.string == draft)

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
