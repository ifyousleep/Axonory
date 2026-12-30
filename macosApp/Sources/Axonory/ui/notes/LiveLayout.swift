import AppKit

extension NSAttributedString.Key {
    /// A sign that is out of the way, as the raw value of `Live`.
    static let live = NSAttributedString.Key("axonory.live")
    static let plate = NSAttributedString.Key("axonory.plate")
    static let bar = NSAttributedString.Key("axonory.bar")
}

/// Shows the source with its signs out of the way. The text itself keeps every letter, so the cursor, undo and the clipboard
/// know nothing of it. What stands for a sign is drawn as on the page.
final class LiveLayout: NSLayoutManager, NSLayoutManagerDelegate {
    /// How far the ground of code and the bar of a quote stand beside the letters.
    static let margin = 10.0

    override init() {
        super.init()
        delegate = self
    }

    required init?(coder: NSCoder) { nil }

    /// How high an empty line is: as high as its letters would be, without the room between two lines of a text.
    static func blank(_ font: NSFont) -> Double { Double(NSLayoutManager().defaultLineHeight(for: font)) }

    /// An empty line only parts two paragraphs. The page puts the same room between them.
    func layoutManager(_ manager: NSLayoutManager, lineSpacingAfterGlyphAt glyph: Int, withProposedLineFragmentRect rect: NSRect) -> CGFloat
    {
        guard let textStorage, textStorage.length > 0 else { return 0 }
        let place = min(characterIndexForGlyph(at: glyph), textStorage.length - 1)
        let style = textStorage.attribute(.paragraphStyle, at: place, effectiveRange: nil) as? NSParagraphStyle
        let letters = textStorage.mutableString
        let empty = letters.character(at: place) == 10 && (place == 0 || letters.character(at: place - 1) == 10)
        return empty ? 0 : style?.lineSpacing ?? 0
    }

    /// Hidden letters take no room. A null glyph would not do: at the beginning of a line it belongs to the line before.
    func layoutManager(
        _ manager: NSLayoutManager, shouldGenerateGlyphs glyphs: UnsafePointer<CGGlyph>,
        properties: UnsafePointer<NSLayoutManager.GlyphProperty>, characterIndexes: UnsafePointer<Int>, font: NSFont,
        forGlyphRange range: NSRange
    ) -> Int {
        guard let textStorage else { return 0 }
        var next = [NSLayoutManager.GlyphProperty]()
        var run = NSRange(location: 0, length: 0)
        var hidden = false
        var found = false
        for i in 0..<range.length {
            let place = characterIndexes[i]
            if !NSLocationInRange(place, run) {
                hidden = textStorage.attribute(.live, at: place, effectiveRange: &run) as? Int == Live.hidden.rawValue
            }
            if hidden, !found {
                found = true
                next = Array(UnsafeBufferPointer(start: properties, count: range.length))
            }
            if hidden { next[i] = .controlCharacter }
        }
        guard found else { return 0 }
        setGlyphs(glyphs, properties: next, characterIndexes: characterIndexes, font: font, forGlyphRange: range)
        return range.length
    }

    func layoutManager(
        _ manager: NSLayoutManager, shouldUse action: NSLayoutManager.ControlCharacterAction, forControlCharacterAt place: Int
    ) -> NSLayoutManager.ControlCharacterAction {
        textStorage?.attribute(.live, at: place, effectiveRange: nil) as? Int == Live.hidden.rawValue ? .zeroAdvancement : action
    }

    override func drawBackground(forGlyphRange glyphs: NSRange, at origin: NSPoint) {
        if let textStorage, let container = textContainers.first {
            let shown = characterRange(forGlyphRange: glyphs, actualGlyphRange: nil)
            textStorage.enumerateAttribute(.plate, in: shown) { value, part, _ in
                if value != nil { plate(part, shown, container, origin) }
            }
            textStorage.enumerateAttribute(.bar, in: shown) { value, part, _ in
                guard value != nil else { return }
                let lines = lines(part)
                NSColor.separatorColor.setFill()
                NSRect(x: origin.x, y: origin.y + lines.minY, width: 3, height: lines.height).fill()
            }
        }
        super.drawBackground(forGlyphRange: glyphs, at: origin)
        guard let textStorage, let container = textContainers.first else { return }
        let shown = characterRange(forGlyphRange: glyphs, actualGlyphRange: nil)
        textStorage.enumerateAttribute(.live, in: shown) { value, part, _ in
            guard let live = (value as? Int).flatMap(Live.init) else { return }
            draw(live, part, container, origin)
        }
    }

    /// From the top of the first line to the bottom of the last one.
    private func lines(_ part: NSRange) -> NSRect {
        let glyphs = glyphRange(forCharacterRange: part, actualCharacterRange: nil)
        let first = lineFragmentRect(forGlyphAt: glyphs.location, effectiveRange: nil)
        guard glyphs.length > 1 else { return first }
        return first.union(lineFragmentRect(forGlyphAt: glyphs.upperBound - 1, effectiveRange: nil))
    }

    /// A block that goes on outside of the drawn part has its corners there, too.
    private func plate(_ part: NSRange, _ shown: NSRange, _ container: NSTextContainer, _ origin: NSPoint) {
        guard let textStorage else { return }
        var lines = lines(part)
        let room = 4 * Radius.row
        if part.location == shown.location, part.location > 0,
            textStorage.attribute(.plate, at: part.location - 1, effectiveRange: nil) != nil
        {
            lines = NSRect(x: lines.minX, y: lines.minY - room, width: lines.width, height: lines.height + room)
        }
        if part.upperBound == shown.upperBound, part.upperBound < textStorage.length,
            textStorage.attribute(.plate, at: part.upperBound, effectiveRange: nil) != nil
        {
            lines.size.height += room
        }
        let ground = NSRect(x: origin.x, y: origin.y + lines.minY, width: container.size.width, height: lines.height)
        NSColor.quaternarySystemFill.setFill()
        NSBezierPath(roundedRect: ground, xRadius: Radius.row, yRadius: Radius.row).fill()
    }

    /// The letters that a picture stands for, and the middle of the line that they are in.
    private func place(_ part: NSRange, _ container: NSTextContainer) -> (rect: NSRect, middle: Double, size: Double)? {
        guard let font = textStorage?.attribute(.font, at: part.location, effectiveRange: nil) as? NSFont else { return nil }
        let glyphs = glyphRange(forCharacterRange: part, actualCharacterRange: nil)
        guard glyphs.length > 0 else { return nil }
        let line = lineFragmentRect(forGlyphAt: glyphs.location, effectiveRange: nil)
        let base = line.minY + location(forGlyphAt: glyphs.location).y
        return (boundingRect(forGlyphRange: glyphs, in: container), Double(base - font.capHeight / 2), Double(font.pointSize))
    }

    private func draw(_ live: Live, _ part: NSRange, _ container: NSTextContainer, _ origin: NSPoint) {
        guard live == .dot || live == .open || live == .done || live == .rule, let place = place(part, container) else { return }
        let middle = NSPoint(x: origin.x + place.rect.midX, y: origin.y + place.middle)
        switch live {
        case .dot:
            let radius = place.size * 0.17
            NSColor.secondaryLabelColor.setFill()
            NSBezierPath(ovalIn: NSRect(x: middle.x - radius, y: middle.y - radius, width: 2 * radius, height: 2 * radius)).fill()
        case .rule:
            NSColor.separatorColor.setFill()
            let width = container.size.width - 2 * Self.margin
            NSRect(x: origin.x + Self.margin, y: middle.y.rounded(), width: width, height: 1).fill()
        default:
            let look = NSImage.SymbolConfiguration(pointSize: place.size, weight: .regular)
                .applying(NSImage.SymbolConfiguration(hierarchicalColor: .secondaryLabelColor))
            let picture = NSImage(systemSymbolName: live == .done ? "checkmark.square.fill" : "square", accessibilityDescription: nil)
            guard let picture = picture?.withSymbolConfiguration(look) else { return }
            let size = picture.size
            picture.draw(
                in: NSRect(x: middle.x - size.width / 2, y: middle.y - size.height / 2, width: size.width, height: size.height),
                from: .zero, operation: .sourceOver, fraction: 1, respectFlipped: true, hints: nil)
        }
    }

    /// The check under the point, with some room around it. The rest of its line belongs to the cursor.
    func check(at point: NSPoint, in container: NSTextContainer) -> Int? {
        guard let textStorage, textStorage.length > 0, numberOfGlyphs > 0 else { return nil }
        let glyph = glyphIndex(for: point, in: container)
        let place = min(characterIndexForGlyph(at: glyph), textStorage.length - 1)
        let line = (textStorage.string as NSString).lineRange(for: NSRange(location: place, length: 0))
        var found: Int?
        textStorage.enumerateAttribute(.live, in: line) { value, part, stop in
            guard value as? Int == Live.open.rawValue || value as? Int == Live.done.rawValue else { return }
            let glyphs = glyphRange(forCharacterRange: part, actualCharacterRange: nil)
            if boundingRect(forGlyphRange: glyphs, in: container).insetBy(dx: -4, dy: 0).contains(point) { found = part.location }
            stop.pointee = true
        }
        return found
    }
}
