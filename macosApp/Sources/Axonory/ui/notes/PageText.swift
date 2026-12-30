import SwiftUI
import VaultCore

/// A note to read. It is one text view, so the selection, the search and VoiceOver go through the whole text,
/// and a long note is laid out only as far as it is seen.
struct PageText: NSViewRepresentable {
    let details: Details
    let label: String
    /// The place is one of the source, so the editor and the page show the same part.
    let page: Page
    let session: Int
    /// Where a card was left on a way of links. A note returns to its place in the text alone.
    var offset: ScrollOffset?
    /// The editor of the card was left a moment ago, so its place in the text is newer.
    var resumes = false
    let landing: Landing?
    let follow: (MarkdownLink) -> Void
    let landed: () -> Void
    let escape: () -> Void

    /// A link by its block and run. No address, so nothing can go on to the system or the network.
    final class Spot: NSObject {
        let link: MarkdownLink
        init(_ link: MarkdownLink) { self.link = link }
    }

    final class Field: PlainText.Field {
        var escape: () -> Void = {}

        override func cancelOperation(_ sender: Any?) { escape() }

        override func keyDown(with event: NSEvent) {
            // A text that cannot be edited does not make commands of all keys.
            if event.charactersIgnoringModifiers == "\u{1B}" { escape() } else { super.keyDown(with: event) }
        }

        /// The clipboard gets words. The signs that are drawn become those of Markdown.
        override var writablePasteboardTypes: [NSPasteboard.PasteboardType] { [.string] }
        override func writeSelection(to board: NSPasteboard, type: NSPasteboard.PasteboardType) -> Bool {
            guard type == .string, let text = textStorage else { return false }
            return board.setString(selectedRanges.map { PageLayout.words(text, $0.rangeValue) }.joined(separator: "\n"), forType: .string)
        }
    }

    @MainActor final class Coordinator: NSObject, NSTextViewDelegate {
        var parent: PageText
        fileprivate var layout: PageLayout?
        fileprivate var size = 0.0
        fileprivate var settling = true
        /// The view has just been made.
        private var entering = true
        private weak var shown: Landing?

        init(_ parent: PageText) { self.parent = parent }

        func textView(_ view: NSTextView, clickedOnLink link: Any, at index: Int) -> Bool {
            if let spot = link as? Spot { parent.follow(spot.link) }
            return true
        }

        @objc func scrolled(_ notification: Notification) {
            guard !settling, let layout, let view = (notification.object as? NSClipView)?.documentView as? NSTextView,
                !view.visibleRect.isInfinite, !view.visibleRect.isNull
            else { return }
            record(view, layout)
        }

        private func record(_ view: NSTextView, _ layout: PageLayout) {
            let top = view.visibleRect.minY > 0 ? layout.source(PlainText.top(view)) : nil
            let mark = top.map { layout.end - $0 }
            // The cursor of the editor stays where it is until the user reads somewhere else.
            if let old = parent.page.mark, old.top == mark { return }
            parent.page.moved(Mark(start: mark ?? layout.end, length: 0, top: mark))
        }

        fileprivate func dress(_ view: NSTextView) {
            size = parent.page.size
            let next = PageLayout(parent.details, size: size)
            layout = next
            view.textStorage?.setAttributedString(next.text)
        }

        fileprivate func restore(_ view: NSTextView) {
            defer {
                settling = false
                entering = false
            }
            guard let layout else { return }
            let clip = view.enclosingScrollView?.contentView
            if entering, !parent.resumes, let offset = parent.offset, let clip {
                enter(view, offset, clip)
                return record(view, layout)  // the editor opens at the same place
            }
            if let top = parent.page.mark?.top { PlainText.scroll(view, to: layout.shown(max(0, layout.end - top))) }
            if entering, let offset = parent.offset, let clip {
                offset.enter()
                offset.attach(clip, moves: false)
            }
        }

        private func enter(_ view: NSTextView, _ offset: ScrollOffset, _ clip: NSClipView) {
            offset.enter()
            if offset.offset > 0, let manager = view.layoutManager, let container = view.textContainer {
                manager.ensureLayout(for: container)  // the end of the text limits the place
                view.sizeToFit()
            }
            offset.attach(clip)
        }

        fileprivate func land(_ view: Field) {
            guard let landing = parent.landing, landing !== shown else { return }
            shown = landing
            DispatchQueue.main.async { [weak self, weak view] in
                guard let self, let view, let layout else { return }
                view.settled()
                if layout.blocks.indices.contains(Int(landing.block)) {
                    PlainText.scroll(view, to: layout.blocks[Int(landing.block)].location)
                }
                parent.landed()
            }
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeNSView(context: Context) -> NSScrollView {
        let view = Field(usingTextLayoutManager: false)
        let coordinator = context.coordinator
        let scroll = PlainText.scrolling(view)
        view.isEditable = false
        view.isSelectable = true
        view.delegate = coordinator
        view.escape = { [weak coordinator] in coordinator?.parent.escape() }
        view.drawsBackground = false
        view.displaysLinkToolTips = false
        view.linkTextAttributes = [.cursor: NSCursor.pointingHand]
        view.setAccessibilityLabel(label)
        coordinator.dress(view)
        view.setSelectedRange(NSRange(location: 0, length: 0))
        NotificationCenter.default.addObserver(
            coordinator, selector: #selector(Coordinator.scrolled), name: NSView.boundsDidChangeNotification, object: scroll.contentView)
        view.session = session
        PlainText.open(view)
        view.settle = { [weak view, weak coordinator] in if let view { coordinator?.restore(view) } }
        DispatchQueue.main.async { [weak view] in view?.settled() }
        return scroll
    }

    static func dismantleNSView(_ scroll: NSScrollView, coordinator: Coordinator) {
        NotificationCenter.default.removeObserver(coordinator)
        coordinator.parent.offset?.leave(scroll.contentView)
        if let view = scroll.documentView as? NSTextView { PlainText.close(view) }
    }

    func updateNSView(_ scroll: NSScrollView, context: Context) {
        let coordinator = context.coordinator
        let view = scroll.documentView as! Field
        let before = coordinator.parent.details
        coordinator.parent = self
        view.session = session
        // Most looks at the files find nothing new, and then the selection stays.
        if coordinator.size != page.size || (before !== details && coordinator.layout?.shows(details) != true) {
            coordinator.settling = true
            coordinator.dress(view)
            coordinator.restore(view)
        }
        coordinator.land(view)
    }
}

/// The blocks of a text as one attributed string, and where each of them stands in it and in the source.
@MainActor
struct PageLayout {
    let text: NSAttributedString
    let blocks: [NSRange]
    /// The length of the source.
    let end: Int
    private let source: String
    private let shownPoints: [Int]
    private let sourcePoints: [Int]
    /// The words behind the links, which change with other files.
    private let links: [(link: MarkdownLink, sign: String?)]

    /// What the clipboard gets for a sign.
    private static let copied = NSAttributedString.Key("axonory.copied")

    init(_ details: Details, size: Double) {
        let parts = MarkdownKt.markdown(source: details.text)
        var writer = PageWriter(size: size, details: details)
        for block in parts { writer.add(block) }
        text = writer.text
        blocks = writer.blocks
        shownPoints = writer.shownPoints
        sourcePoints = writer.sourcePoints
        links = writer.links
        source = details.text
        end = details.text.utf16.count
    }

    /// The text and its signs are the same.
    func shows(_ details: Details) -> Bool {
        same(source, details.text) && links.allSatisfy { details.way(link: $0.link).sign == $0.sign }
    }

    /// The last entry that begins at the place or before it.
    private static func last(_ places: [Int], _ place: Int) -> Int? {
        var (low, high) = (0, places.count)
        while low < high {
            let middle = (low + high) / 2
            if places[middle] <= place { low = middle + 1 } else { high = middle }
        }
        return low > 0 ? low - 1 : nil
    }

    /// Exact place in the source corresponding to a displayed offset.
    func source(_ place: Int) -> Int {
        guard let i = Self.last(shownPoints, place) else { return 0 }
        let next = i + 1 < sourcePoints.count ? sourcePoints[i + 1] : end
        return min(sourcePoints[i] + place - shownPoints[i], max(sourcePoints[i], next))
    }

    /// The way back from a source offset to its displayed offset.
    func shown(_ place: Int) -> Int {
        guard let i = Self.last(sourcePoints, place) else { return 0 }
        let next = i + 1 < shownPoints.count ? shownPoints[i + 1] : text.length
        return min(shownPoints[i] + place - sourcePoints[i], max(shownPoints[i], next))
    }

    static func words(_ text: NSAttributedString, _ range: NSRange) -> String {
        var words = ""
        text.enumerateAttribute(copied, in: range) { sign, part, _ in
            words += sign as? String ?? (text.string as NSString).substring(with: part)
        }
        return words.replacingOccurrences(of: "\u{2028}", with: "\n")
    }

    fileprivate static func sign(_ said: String) -> [NSAttributedString.Key: Any] { [copied: said] }
}

/// The ground under code. The colour of a plain block would fill its margin, too.
private final class Plate: NSTextBlock {
    override func drawBackground(withFrame frame: NSRect, in view: NSView?, characterRange: NSRange, layoutManager: NSLayoutManager) {
        let margin = width(for: .margin, edge: .minY)
        NSColor.quaternarySystemFill.setFill()
        let ground = NSRect(x: frame.minX, y: frame.minY + margin, width: frame.width, height: frame.height - margin)
        NSBezierPath(roundedRect: ground, xRadius: Radius.row, yRadius: Radius.row).fill()
    }
}

/// Puts the blocks one below the other. Android has the same ones.
@MainActor
private struct PageWriter {
    let size: Double
    let details: Details
    let text = NSMutableAttributedString()
    var blocks = [NSRange]()
    var shownPoints = [Int]()
    var sourcePoints = [Int]()
    var links = [(link: MarkdownLink, sign: String?)]()
    private var previous: MarkdownKind?
    /// The same few pictures stand behind every link and in front of every check.
    private var pictures = [String: NSTextAttachment]()

    private let source: NSString
    private let blank: Double

    init(size: Double, details: Details) {
        (self.size, self.details) = (size, details)
        source = details.text as NSString
        blank = LiveLayout.blank(.systemFont(ofSize: size))
    }

    private mutating func pin(_ shown: Int, _ source: Int) {
        if let last = shownPoints.last, last == shown {
            sourcePoints[sourcePoints.count - 1] = source
            return
        }
        if let lastShown = shownPoints.last, let lastSource = sourcePoints.last, source - shown == lastSource - lastShown {
            return
        }
        shownPoints.append(shown)
        sourcePoints.append(source)
    }

    private static let framed: [MarkdownKind] = [.quote, .code, .rule]

    /// The same room as the empty lines have in the editor, so the text stays in its place when the two change.
    private func gap(before block: MarkdownBlock) -> Double {
        guard let previous else { return 0 }
        var lines = 0
        var line = source.lineRange(for: NSRange(location: min(Int(block.start), source.length), length: 0)).location
        while line > 0 {
            let above = source.lineRange(for: NSRange(location: line - 1, length: 0))
            guard source.substring(with: above).allSatisfy(\.isWhitespace) else { break }
            lines += 1
            line = above.location
        }
        if lines > 0 { return Double(lines) * blank }
        // Without an empty line between them only the frames of quotes and code need some room.
        return Self.framed.contains(block.kind) || Self.framed.contains(previous) ? Space.m : 0
    }

    private func font(_ block: MarkdownBlock) -> NSFont {
        guard block.kind == .heading else { return .systemFont(ofSize: size) }
        return Paint.heading(Int(block.level), size)
    }

    mutating func add(_ block: MarkdownBlock) {
        let start = text.length
        pin(start, Int(block.start))
        let style = NSMutableParagraphStyle()
        style.lineSpacing = block.kind == .code ? 3 : 6
        style.paragraphSpacingBefore = gap(before: block)
        let base = font(block)
        let color: NSColor = block.kind == .quote || block.done ? .secondaryLabelColor : .textColor
        let plain: [NSAttributedString.Key: Any] = [.font: base, .foregroundColor: color]
        switch block.kind {
        case .bullet: item("•", "- ", block, style, plain)
        case .number: item(block.number, block.number + " ", block, style, plain)
        case .check:
            item(nil, block.done ? "- [x] " : "- [ ] ", block, style, plain)
        case .quote: style.textBlocks = [frame(bar: true)]
        case .code: style.textBlocks = [frame(bar: false)]
        case .rule:
            let line = NSTextBlock()
            line.setContentWidth(100, type: .percentageValueType)
            line.setWidth(1, type: .absoluteValueType, for: .border, edge: .minY)
            line.setWidth(style.paragraphSpacingBefore, type: .absoluteValueType, for: .margin, edge: .minY)
            line.setBorderColor(.separatorColor)
            style.textBlocks = [line]
            text.append(
                NSAttributedString(string: " ", attributes: PageLayout.sign("---").merging([.font: NSFont.systemFont(ofSize: 4)]) { $1 }))
        default: break
        }
        if !style.textBlocks.isEmpty {
            // Between paragraphs of one frame there is no gap, and above the frame there is a margin.
            if block.kind != .rule {
                style.textBlocks[0].setWidth(style.paragraphSpacingBefore, type: .absoluteValueType, for: .margin, edge: .minY)
            }
            style.paragraphSpacingBefore = 0
        }
        if block.kind == .code {
            let baseOffset = text.length
            let font = NSFont.monospacedSystemFont(ofSize: size - 2, weight: .regular)
            text.append(NSAttributedString(string: block.text, attributes: [.font: font, .foregroundColor: color]))
            for k in 0..<Int(block.mapSize) {
                pin(baseOffset + Int(block.mapShown(index: Int32(k))), Int(block.mapSource(index: Int32(k))))
            }
        } else {
            letters(block, base, color)
        }
        if block.kind != .rule {
            pin(text.length, Int(block.end))
        }
        blocks.append(NSRange(location: start, length: text.length - start))
        text.append(NSAttributedString(string: "\n", attributes: plain))
        text.addAttribute(.paragraphStyle, value: style, range: NSRange(location: start, length: text.length - start))
        previous = block.kind
    }

    private func frame(bar: Bool) -> NSTextBlock {
        let frame = bar ? NSTextBlock() : Plate()
        // Without it the lines get no room at all.
        frame.setContentWidth(100, type: .percentageValueType)
        if bar {
            frame.setWidth(3, type: .absoluteValueType, for: .border, edge: .minX)
            frame.setBorderColor(.separatorColor)
            frame.setWidth(Space.m, type: .absoluteValueType, for: .padding, edge: .minX)
        } else {
            frame.setWidth(Space.m, type: .absoluteValueType, for: .padding)
        }
        return frame
    }

    /// The sign hangs in front of the lines. A check has a picture.
    private mutating func item(
        _ sign: String?, _ said: String, _ block: MarkdownBlock, _ style: NSMutableParagraphStyle, _ plain: [NSAttributedString.Key: Any]
    ) {
        let first = Space.l * Double(block.level)
        let mark = NSMutableAttributedString()
        if let sign {
            mark.append(NSAttributedString(string: sign))
        } else {
            mark.append(
                picture(
                    block.done ? "checkmark.square.fill" : "square", .secondaryLabelColor,
                    said: block.done ? localized("Done") : localized("Open")))
        }
        mark.append(NSAttributedString(string: "\t"))
        mark.addAttributes(
            plain.merging([.foregroundColor: NSColor.secondaryLabelColor]) { $1 }.merging(PageLayout.sign(said)) { $1 },
            range: NSRange(location: 0, length: mark.length))
        let width = max(size * 1.5, ((sign ?? "") as NSString).size(withAttributes: plain).width + Space.s)
        style.firstLineHeadIndent = first
        style.headIndent = first + width
        style.tabStops = [NSTextTab(textAlignment: .natural, location: first + width)]
        text.append(mark)
    }

    private mutating func picture(_ symbol: String, _ color: NSColor, said: String) -> NSAttributedString {
        let key = symbol + said
        if let known = pictures[key] { return NSAttributedString(attachment: known) }
        let look = NSImage.SymbolConfiguration(pointSize: size - 1, weight: .regular)
            .applying(NSImage.SymbolConfiguration(hierarchicalColor: color))
        let picture = NSTextAttachment()
        picture.image = NSImage(systemSymbolName: symbol, accessibilityDescription: said)?.withSymbolConfiguration(look)
        if let height = picture.image?.size.height, let width = picture.image?.size.width {
            let middle = (NSFont.systemFont(ofSize: size).capHeight - height) / 2
            picture.bounds = NSRect(x: 0, y: middle, width: width, height: height)
        }
        pictures[key] = picture
        return NSAttributedString(attachment: picture)
    }

    /// A link that opens nothing has a sign behind it.
    private mutating func letters(_ block: MarkdownBlock, _ base: NSFont, _ color: NSColor) {
        let runs = block.runs
        let mapCount = Int(block.mapSize)
        var mapIdx = 0
        var blockOffset = 0
        for (i, run) in runs.enumerated() {
            let runLen = run.text.utf16.count
            let runShown = text.length
            pin(runShown, Int(block.sourceOf(offset: Int32(blockOffset))))
            while mapIdx < mapCount {
                let ptShown = Int(block.mapShown(index: Int32(mapIdx)))
                if ptShown >= blockOffset + runLen { break }
                if ptShown >= blockOffset {
                    pin(runShown + ptShown - blockOffset, Int(block.mapSource(index: Int32(mapIdx))))
                }
                mapIdx += 1
            }
            blockOffset += runLen
            var font = run.code ? NSFont.monospacedSystemFont(ofSize: base.pointSize * 0.93, weight: .regular) : base
            let manager = NSFontManager.shared
            if run.strong { font = manager.convert(font, toHaveTrait: .boldFontMask) }
            if run.emphasis { font = manager.convert(font, toHaveTrait: .italicFontMask) }
            var look: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: color]
            if run.struck { look[.strikethroughStyle] = NSUnderlineStyle.single.rawValue }
            if run.code { look[.backgroundColor] = NSColor.quaternarySystemFill }
            // The lines of one block stay one paragraph.
            let words = run.text.replacingOccurrences(of: "\n", with: "\u{2028}")
            guard let link = run.link else {
                text.append(NSAttributedString(string: words, attributes: look))
                continue
            }
            let way = details.way(link: link)
            look[.link] = PageText.Spot(link)
            look[.underlineStyle] = NSUnderlineStyle.single.rawValue
            look[.foregroundColor] = way.sign == nil ? NSColor.controlAccentColor : .secondaryLabelColor
            look[.toolTip] = way.sign
            text.append(NSAttributedString(string: words, attributes: look))
            guard i + 1 == runs.count || runs[i + 1].link != link else { continue }
            links.append((link, way.sign))
            guard let sign = way.sign else { continue }
            let mark = NSMutableAttributedString(string: "\u{202F}")
            mark.append(picture(way.state.symbol, NSColor(way.state.color), said: sign))
            mark.addAttributes(
                PageLayout.sign("").merging([.font: base, .toolTip: sign]) { $1 }, range: NSRange(location: 0, length: mark.length))
            text.append(mark)
        }
    }
}

extension LinkState {
    var symbol: String {
        switch self {
        case .missing: "exclamationmark.triangle"
        case .ambiguous: "square.on.square"
        case .attachment: "paperclip"
        default: "arrow.up.right"
        }
    }
    var color: Color { self == .missing || self == .ambiguous ? .attention : .secondary }
}
