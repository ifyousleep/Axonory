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

    /// Something looks different inside of the mark.
    mutating func add(_ kind: MarkdownMarkKind, level: Int) {
        switch kind {
        case .heading: self.level = level
        case .strong: strong = true
        case .emphasis: emphasis = true
        case .struck: struck = true
        case .link: link = true
        case .code: code = .words
        case .codeBlock: code = .block
        case .sign: sign = true
        default: quiet = true
        }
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

    /// All of the text in stretches without gaps. The header of a whole file is plain.
    static func stretches(_ text: String, source: Bool) -> [Stretch] {
        let letters = text as NSString
        var found = [Stretch]()
        guard letters.length <= limit else { return [Stretch(start: 0, end: letters.length, look: Look())] }
        var open = [(end: Int, kind: MarkdownMarkKind, level: Int)]()
        var at = 0
        func add(until end: Int) {
            guard end > at else { return }
            var look = Look()
            for mark in open { look.add(mark.kind, level: mark.level) }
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
        let body = source ? Int(HeaderKt.bodyStart(text: text)) : 0
        if body > 1 {
            found.append(Stretch(start: 0, end: body, look: Look(quiet: true)))
            at = body
        }
        for mark in MarkdownMarksKt.markdownMarks(source: text, start: Int32(body)) {
            go(to: Int(mark.start))
            open.append((Int(mark.end), mark.kind, Int(mark.level)))
            guard mark.kind == .check, mark.done else { continue }
            let rest = NSRange(location: Int(mark.end), length: letters.length - Int(mark.end))
            let line = letters.range(of: "\n", range: rest).location
            open.append((line == NSNotFound ? letters.length : line, .quote, 0))
        }
        go(to: letters.length)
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
        if look.code != .none, !source {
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
    /// The letters that were typed since then, and by how much they have moved those behind them.
    private var edited: Range<Int>?
    private var shift = 0
    /// Every text has its number. What was found for an older one is of no use.
    private var turn = 0
    private var reading = false

    var plain: [NSAttributedString.Key: Any] { paint.plain }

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
    func dress(_ view: NSTextView, size: Double, source: Bool) {
        guard let storage = view.textStorage else { return }
        paint = Paint(size: size, source: source)
        self.source = source
        turn += 1
        storage.beginEditing()
        storage.setAttributes(paint.plain, range: NSRange(location: 0, length: storage.length))
        put(Highlighter.stretches(storage.string, source: source), storage) { $0.filter { $0.look != Look() } }
        storage.endEditing()
        view.typingAttributes = paint.plain
    }

    /// The text has changed. An input method marks its unfinished letters itself, so they wait.
    func follow(_ view: NSTextView, _ text: String) {
        guard edited != nil, !view.hasMarkedText(), let storage = view.textStorage else { return }
        if storage.length <= Self.quick || storage.length > Highlighter.limit {
            draw(Highlighter.stretches(text, source: source), storage)
        } else if !reading {
            reading = true
            let (turn, source) = (turn, source)
            Task.detached(priority: .userInitiated) { [weak self, weak view] in
                let found = Highlighter.stretches(text, source: source)
                await self?.found(found, turn, view)
            }
        }
    }

    private func found(_ next: [Stretch], _ turn: Int, _ view: NSTextView?) {
        reading = false
        guard let view, let storage = view.textStorage else { return }
        if turn == self.turn, !view.hasMarkedText() { draw(next, storage) } else { follow(view, view.string) }
    }

    private func draw(_ next: [Stretch], _ storage: NSTextStorage) {
        let edited = edited ?? 0..<0
        storage.beginEditing()
        put(next, storage) { Highlighter.changes(from: shown, to: $0, edited: edited, shift: shift) }
        storage.endEditing()
    }

    private func put(_ next: [Stretch], _ storage: NSTextStorage, _ part: ([Stretch]) -> [Stretch]) {
        for stretch in part(next) {
            storage.setAttributes(
                paint.attributes(stretch.look), range: NSRange(location: stretch.start, length: stretch.end - stretch.start))
        }
        (shown, edited, shift) = (next, nil, 0)
    }
}
