import AppKit
import VaultCore

/// How letters of the source look. The signs step back, and the words look as on the page.
struct Look: Hashable, Sendable {
    enum Code { case none, words, block }
    /// The rank of a heading, or 0.
    var level = 0
    var strong = false, emphasis = false, struck = false, link = false
    var code = Code.none
    /// A quote, a task that is done, the sign of an item.
    var quiet = false
    /// Only what the page leaves out.
    var sign = false
    /// The brackets of a check. They are as wide with a tick as without it.
    var check = false
    /// What the letters are while the cursor is elsewhere.
    var live = Live.none
    /// The ground of a block of code, and the bar beside a quote.
    var plate = false, bar = false

    /// Something looks different inside of the part.
    mutating func add(_ part: Part) {
        switch part {
        case .mark(let kind, let level): add(kind, level: level)
        case .live(let live): self.live = live
        case .plate: plate = true
        case .bar: bar = true
        case .quiet: quiet = true
        }
    }

    private mutating func add(_ kind: MarkdownMarkKind, level: Int) {
        switch kind {
        case .heading: self.level = level
        case .strong: strong = true
        case .emphasis: emphasis = true
        case .struck: struck = true
        case .link: link = true
        case .code: code = .words
        case .codeBlock: code = .block
        case .sign: sign = true
        case .check: (quiet, check) = (true, true)
        case .quote: quiet = true
        default: quiet = true
        }
    }
}

/// The source keeps its letters. These have no width, or something is drawn in their place.
enum Live: Int, Sendable { case none, hidden, clear, dot, open, done, rule }

enum Part {
    case mark(MarkdownMarkKind, level: Int)
    case live(Live)
    case plate, bar, quiet
}

/// A mark of the core, read once for all places of the cursor.
struct Sign: Sendable {
    /// One of a few fixed objects of the core, the same for every thread.
    nonisolated(unsafe) let kind: MarkdownMarkKind
    let start: Int, end: Int, level: Int
    let done: Bool
    /// What the sign belongs to. Nil when it always stays.
    let owner: ClosedRange<Int>?

    func hidden(_ touched: NSRange?) -> Bool {
        guard let owner else { return false }
        guard let touched else { return true }
        return touched.upperBound < owner.lowerBound || touched.location > owner.upperBound
    }
}

/// What is known about a text, wherever the cursor is.
struct Markup: Sendable {
    let length: Int
    /// Where the header of a whole file ends.
    var body = 0
    /// A whole file keeps plain Markdown without bars, grounds or dimmed completed lines.
    var source = false
    var signs = [Sign]()
    var links = [(label: Range<Int>, whole: ClosedRange<Int>, address: String)]()
    /// The ends of the lines of tasks that are done, by the ends of their brackets.
    var tails = [Int: Int]()

    /// The signs that the cursor brings back.
    func shown(at touched: NSRange?) -> [Int] {
        guard touched != nil else { return [] }
        return signs.indices.filter { signs[$0].owner != nil && !signs[$0].hidden(touched) }
    }
}

/// Letters that look the same, counted as the text view counts them.
struct Stretch: Equatable, Sendable {
    var start: Int, end: Int
    let look: Look
}

/// Finds the looks of a text with the reader that also makes the page, so both agree about what is bold or a link.
enum Highlighter {
    /// A longer text stays plain, as it also has no page.
    static let limit = Int(ReaderKt.PAGE_LIMIT)
    /// The length of [ ].
    private static let box = 3

    /// The signs of a whole file always stay, and its header has none.
    static func read(_ text: String, source: Bool) -> Markup {
        let letters = text as NSString
        var found = Markup(length: letters.length)
        found.source = source
        guard letters.length <= limit else { return found }
        found.body = source ? Int(HeaderKt.bodyStart(text: text)) : 0
        let marks = MarkdownMarksKt.markdownMarks(source: text, start: Int32(found.body))
        found.signs.reserveCapacity(marks.count)
        for mark in marks {
            let sign = Sign(
                kind: mark.kind, start: Int(mark.start), end: Int(mark.end), level: Int(mark.level), done: mark.done,
                owner: mark.hides && !source ? Int(mark.from)...Int(mark.to) : nil)
            found.signs.append(sign)
            if !source, let address = mark.web?.webUrl,
                mark.webStart >= 0, mark.webStart <= mark.start, mark.start <= mark.labelStart,
                mark.labelStart < mark.labelEnd, mark.labelEnd <= mark.end, mark.end <= mark.webEnd, mark.webEnd <= letters.length
            {
                found.links.append((Int(mark.labelStart)..<Int(mark.labelEnd), Int(mark.webStart)...Int(mark.webEnd), address))
            }
            guard !source, sign.kind == .check, sign.done else { continue }
            let line = letters.range(of: "\n", range: NSRange(location: sign.end, length: letters.length - sign.end)).location
            found.tails[sign.end] = line == NSNotFound ? letters.length : line
        }
        return found
    }

    /// All of the text in stretches without gaps, while the selection is at `touched`. Nil when nobody types.
    static func stretches(_ markup: Markup, at touched: NSRange?) -> [Stretch] {
        var found = [Stretch]()
        var open = [(end: Int, part: Part)]()
        var at = 0
        func add(until end: Int) {
            guard end > at else { return }
            var look = Look()
            for part in open { look.add(part.part) }
            if let last = found.last, last.look == look {
                found[found.count - 1].end = end
            } else {
                found.append(Stretch(start: at, end: end, look: look))
            }
            at = end
        }
        func go(to place: Int) {
            while let end = open.map(\.end).min(), end <= place {
                add(until: end)
                open.removeAll { $0.end <= end }
            }
            add(until: place)
        }
        if markup.body > 1 {
            found.append(Stretch(start: 0, end: markup.body, look: Look(quiet: true)))
            at = markup.body
        }
        var code = 0
        for sign in markup.signs {
            go(to: sign.start)
            open.append((sign.end, .mark(sign.kind, level: sign.level)))
            if sign.kind == .codeBlock { code = sign.end }
            let fence = sign.kind == .sign && sign.end <= code
            if fence, let owner = sign.owner, owner.lowerBound == sign.start { open.append((owner.upperBound, .plate)) }
            if !markup.source, sign.kind == .quote { open.append((sign.end, .bar)) }
            if sign.hidden(touched), let owner = sign.owner {
                let live: Live =
                    switch sign.kind {
                    case .bullet: owner.upperBound == sign.end ? .dot : .hidden
                    case .check: sign.done ? .done : .open
                    case .rule: .rule
                    // The line of a fence stays as high as it is.
                    default: fence ? .clear : .hidden
                    }
                // The room between a dash and its box is a part of the sign.
                open.append((sign.kind == .bullet && live == .hidden ? owner.upperBound - box : sign.end, .live(live)))
            }
            if let line = markup.tails[sign.end], sign.kind == .check { open.append((line, .quiet)) }
        }
        go(to: markup.length)
        return found
    }

    /// Where the new looks differ from the old ones. The letters inside of `edited` are new, and those behind it have moved by `shift`.
    static func changes(from old: [Stretch], to new: [Stretch], edited: Range<Int>, shift: Int) -> [Stretch] {
        var found = [Stretch]()
        var i = 0
        for next in new {
            var at = next.start
            while at < next.end {
                if edited.contains(at) {
                    let end = min(next.end, edited.upperBound)
                    found.append(Stretch(start: at, end: end, look: next.look))
                    at = end
                    continue
                }
                let before = at < edited.lowerBound
                let moved = before ? 0 : shift
                while i < old.count, old[i].end + moved <= at { i += 1 }
                var end = before ? min(next.end, edited.lowerBound) : next.end
                if i < old.count { end = min(end, old[i].end + moved) }
                if i == old.count || old[i].look != next.look { found.append(Stretch(start: at, end: end, look: next.look)) }
                at = end
            }
        }
        return found
    }
}

/// The fonts and colours of the looks for one size of the text.
@MainActor
struct Paint {
    let plain: [NSAttributedString.Key: Any]
    private let size: Double
    private let source: Bool
    private var known = [Look: [NSAttributedString.Key: Any]]()

    init(size: Double, source: Bool) {
        (self.size, self.source) = (size, source)
        let style = NSMutableParagraphStyle()
        style.lineSpacing = source ? 4 : 6
        let font = source ? NSFont.monospacedSystemFont(ofSize: size, weight: .regular) : .systemFont(ofSize: size)
        plain = [.font: font, .paragraphStyle: style, .foregroundColor: NSColor.textColor]
    }

    static func heading(_ level: Int, _ size: Double) -> NSFont {
        let scale: Double =
            switch level {
            case 1: 1.6
            case 2: 1.3
            case 3: 1.15
            default: 1
            }
        return .systemFont(ofSize: (size * scale).rounded(), weight: .semibold)
    }

    /// The whole file keeps one width and one size for all letters.
    private func font(_ look: Look) -> NSFont {
        var font = plain[.font] as! NSFont
        if look.level > 0 { font = source ? .monospacedSystemFont(ofSize: size, weight: .semibold) : Self.heading(look.level, size) }
        if look.code != .none || look.check, !source {
            let size = look.code == .block ? size - 2 : font.pointSize * 0.93
            font = .monospacedSystemFont(ofSize: size, weight: .regular)
        }
        guard !look.sign else { return font }
        let manager = NSFontManager.shared
        if look.strong { font = manager.convert(font, toHaveTrait: .boldFontMask) }
        if look.emphasis { font = manager.convert(font, toHaveTrait: .italicFontMask) }
        return font
    }

    mutating func attributes(_ look: Look) -> [NSAttributedString.Key: Any] {
        if let known = known[look] { return known }
        var all = plain
        all[.font] = font(look)
        if look.sign || look.quiet { all[.foregroundColor] = NSColor.secondaryLabelColor }
        if look.code == .words { all[.backgroundColor] = NSColor.quaternarySystemFill }
        if !look.sign {
            if look.link {
                all[.foregroundColor] = NSColor.controlAccentColor
                all[.underlineStyle] = NSUnderlineStyle.single.rawValue
            }
            if look.struck { all[.strikethroughStyle] = NSUnderlineStyle.single.rawValue }
        }
        if look.live != .none {
            all[.live] = look.live.rawValue
            all[.foregroundColor] = NSColor.clear
            // The box is narrower than the brackets that it stands for.
            if look.live == .open || look.live == .done { all[.kern] = -size / 6 }
        }
        if look.plate { all[.plate] = true }
        if look.bar { all[.bar] = true }
        known[look] = all
        return all
    }
}

/// Keeps the looks of one text view in step with its text. Typing touches only the letters that look different then,
/// so the undo history, the cursor and the scrolling do not notice it.
@MainActor
final class Painter: NSObject, @preconcurrency NSTextStorageDelegate {
    /// Up to here the looks are found between two keys. A longer text gets them a moment later.
    static let quick = 20_000

    private var paint = Paint(size: 0, source: false)
    private var source = false
    private var shown = [Stretch]()
    /// What the shown looks were made of, and for which selection.
    private var known = Markup(length: 0)
    private var touched: NSRange?
    /// The letters that were typed since then, and by how much they have moved those behind them.
    private var edited: Range<Int>?
    private var shift = 0
    /// Every text has its number. What was found for an older one is of no use.
    private var turn = 0
    private var reading = false

    var plain: [NSAttributedString.Key: Any] { paint.plain }

    func web(at index: Int, selection: NSRange) -> String? {
        guard edited == nil, !source else { return nil }
        return known.links.first { link in
            guard link.label.contains(index) else { return false }
            guard let range = selection.length > 0 ? selection : touched else { return true }
            return !link.whole.overlaps(range.location...range.upperBound)
        }?.address
    }

    /// The place of the keyboard in the text. Without it all signs are out of the way, unless searching.
    static func touched(_ view: NSTextView) -> NSRange? {
        let active = (view as? PlainText.Field)?.focused == true || view.enclosingScrollView?.isFindBarVisible == true
        guard active else { return nil }
        let range = view.selectedRange()
        return range.location == NSNotFound ? nil : range
    }

    /// New letters take the look of those beside them, and undo brings old looks back. Neither may hide anything.
    func textStorage(
        _ storage: NSTextStorage, willProcessEditing mask: NSTextStorageEditActions, range: NSRange, changeInLength delta: Int
    ) {
        guard mask.contains(.editedCharacters), range.length > 0 else { return }
        var hidden = [NSRange]()
        storage.enumerateAttribute(.live, in: range) { live, part, _ in if live != nil { hidden.append(part) } }
        for part in hidden { storage.setAttributes(paint.plain, range: part) }
    }

    func textStorage(
        _ storage: NSTextStorage, didProcessEditing mask: NSTextStorageEditActions, range: NSRange, changeInLength delta: Int
    ) {
        guard mask.contains(.editedCharacters) else { return }
        turn += 1
        shift += delta
        guard let old = edited else {
            edited = range.location..<range.upperBound
            return
        }
        let end = old.upperBound > range.upperBound - delta ? old.upperBound + delta : range.upperBound
        edited = min(old.lowerBound, range.location)..<max(end, range.upperBound)
    }

    /// Everything anew: another text or another size.
    func dress(_ view: NSTextView, size: Double, source: Bool, at place: NSRange? = nil) {
        guard let storage = view.textStorage else { return }
        paint = Paint(size: size, source: source)
        self.source = source
        turn += 1
        storage.beginEditing()
        storage.setAttributes(paint.plain, range: NSRange(location: 0, length: storage.length))
        known = Highlighter.read(storage.string, source: source)
        touched = place ?? Self.touched(view)
        put(Highlighter.stretches(known, at: touched), storage) { $0.filter { $0.look != Look() } }
        storage.endEditing()
        view.needsDisplay = true
        view.typingAttributes = paint.plain
    }

    /// The text has changed. An input method marks its unfinished letters itself, so they wait.
    func follow(_ view: NSTextView, _ text: String) {
        guard edited != nil, !view.hasMarkedText(), let storage = view.textStorage else { return }
        if storage.length <= Self.quick || storage.length > Highlighter.limit {
            draw(Highlighter.read(text, source: source), view, storage)
        } else if !reading {
            reading = true
            let (turn, source) = (turn, source)
            Task.detached(priority: .userInitiated) { [weak self, weak view] in
                let found = Highlighter.read(text, source: source)
                await self?.found(found, turn, view)
            }
        }
    }

    /// The cursor has moved, or the keyboard has come or gone. The signs beside it come back, and the others step aside.
    func select(_ view: NSTextView) {
        // The looks of a text that is being typed follow with the text.
        guard !source, edited == nil, !view.hasMarkedText(), let storage = view.textStorage, storage.length == known.length else { return }
        let next = Self.touched(view)
        guard known.shown(at: next) != known.shown(at: touched) else {
            touched = next
            return
        }
        steady(view) { draw(known, view, storage) }
    }

    private func found(_ next: Markup, _ turn: Int, _ view: NSTextView?) {
        reading = false
        guard let view, let storage = view.textStorage else { return }
        if turn == self.turn, !view.hasMarkedText() { draw(next, view, storage) } else { follow(view, view.string) }
    }

    private func draw(_ next: Markup, _ view: NSTextView, _ storage: NSTextStorage) {
        let edited = edited ?? 0..<0
        known = next
        touched = Self.touched(view)
        storage.beginEditing()
        put(Highlighter.stretches(next, at: touched), storage) { Highlighter.changes(from: shown, to: $0, edited: edited, shift: shift) }
        storage.endEditing()
        // The bars and grounds reach beyond the letters.
        view.needsDisplay = true
    }

    /// Lines above may become longer or shorter. The line of the cursor stays where it is.
    private func steady(_ view: NSTextView, _ change: () -> Void) {
        func line() -> Double? {
            guard Self.touched(view) != nil, let layout = view.layoutManager, layout.numberOfGlyphs > 0 else { return nil }
            let glyph = min(layout.glyphIndexForCharacter(at: view.selectedRange().location), layout.numberOfGlyphs - 1)
            return layout.lineFragmentRect(forGlyphAt: glyph, effectiveRange: nil).minY
        }
        let before = line()
        change()
        guard let before, let after = line(), after != before else { return }
        let top = Double(view.visibleRect.minY)
        let y = max(0, top + after - before)
        guard y != top else { return }
        view.scroll(NSPoint(x: view.visibleRect.minX, y: y))
    }

    private func put(_ next: [Stretch], _ storage: NSTextStorage, _ part: ([Stretch]) -> [Stretch]) {
        for stretch in part(next) {
            storage.setAttributes(
                paint.attributes(stretch.look), range: NSRange(location: stretch.start, length: stretch.end - stretch.start))
        }
        (shown, edited, shift) = (next, nil, 0)
    }
}
