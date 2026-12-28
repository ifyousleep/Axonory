import SwiftUI

/// Byte by byte: Swift treats different Unicode forms of one word as equal.
func same(_ a: String, _ b: String) -> Bool {
    a.utf8.withContiguousStorageIfAvailable { a in
        b.utf8.withContiguousStorageIfAvailable { b in
            a.count == b.count && (a.isEmpty || memcmp(a.baseAddress!, b.baseAddress!, a.count) == 0)
        }
    }.flatMap { $0 } ?? a.utf8.elementsEqual(b.utf8)
}

/// A place in a text, counted from its end. It survives a header that was changed, shown or hidden.
struct Mark: Equatable {
    var start = 0, length = 0
    /// The first visible character. Nil at the very beginning.
    var top: Int?
}

/// How a note is shown, unlike the short text of a thought.
struct Page {
    let size: Double
    let source: Bool
    let mark: Mark?
    let moved: (Mark) -> Void
}

/// The standard text view without substitutions: Markdown keeps its dashes and quotes as typed.
struct PlainText: NSViewRepresentable {
    @Binding var text: String
    let label: String
    var editable = true
    var page: Page?
    /// Asked for every change: the window may have moved on before the view hears of it.
    var accepts: () -> Bool = { true }
    let escape: () -> Void

    /// Lines of a note stay readable in a wide window. A click next to them still reaches the text.
    final class Field: NSTextView {
        static let width = 680.0

        override func setFrameSize(_ size: NSSize) {
            super.setFrameSize(size)
            let width = max(0, min(size.width - 2 * textContainerInset.width, Self.width))
            guard let textContainer, textContainer.size.width != width else { return }
            textContainer.size = NSSize(width: width, height: .greatestFiniteMagnitude)
        }
    }

    @MainActor
    final class Coordinator: NSObject, NSTextViewDelegate {
        var parent: PlainText
        let undo = UndoManager()
        var size = 0.0
        /// The text in the view, ready for quick comparison.
        var shown = ""
        /// More characters than any window shows.
        private static let page = 20_000
        /// The view is still on its way to the remembered place.
        var settling = true
        init(_ parent: PlainText) { self.parent = parent }

        func undoManager(for view: NSTextView) -> UndoManager? { undo }

        func textView(_ view: NSTextView, shouldChangeTextIn range: NSRange, replacementString text: String?) -> Bool { parent.accepts() }

        func textDidChange(_ notification: Notification) {
            guard let view = notification.object as? NSTextView else { return }
            shown = view.string
            shown.makeContiguousUTF8()
            parent.text = shown
            record(view)
        }

        func textViewDidChangeSelection(_ notification: Notification) {
            if let view = notification.object as? NSTextView { record(view) }
        }

        @objc func scrolled(_ notification: Notification) {
            if let view = (notification.object as? NSClipView)?.documentView as? NSTextView { record(view) }
        }

        func textView(_ view: NSTextView, doCommandBy selector: Selector) -> Bool {
            guard selector == #selector(NSResponder.cancelOperation(_:)) else { return false }
            parent.escape()
            return true
        }

        private func record(_ view: NSTextView) {
            guard !settling, !view.visibleRect.isInfinite, !view.visibleRect.isNull, let page = parent.page else { return }
            let end = view.textStorage?.length ?? 0
            let range = view.selectedRange()
            guard range.location != NSNotFound else { return }
            let corner = NSPoint(x: 0, y: view.visibleRect.minY + view.textContainerInset.height)
            page.moved(
                Mark(
                    start: max(0, end - range.location), length: range.length,
                    top: view.visibleRect.minY > 0 ? max(0, end - view.characterIndexForInsertion(at: corner)) : nil))
        }

        func dress(_ view: NSTextView) {
            guard let page = parent.page else { return }
            size = page.size
            let style = NSMutableParagraphStyle()
            style.lineSpacing = page.source ? 4 : 6
            let font = page.source ? NSFont.monospacedSystemFont(ofSize: page.size, weight: .regular) : .systemFont(ofSize: page.size)
            view.defaultParagraphStyle = style
            view.typingAttributes = [.font: font, .paragraphStyle: style, .foregroundColor: NSColor.textColor]
            view.textStorage?.setAttributes(view.typingAttributes, range: NSRange(location: 0, length: view.textStorage?.length ?? 0))
        }

        func restore(_ view: NSTextView) {
            defer { settling = false }
            guard let mark = parent.page?.mark, let layout = view.layoutManager, let container = view.textContainer else { return }
            let text = view.string as NSString
            let end = text.length
            // Another program may have changed the text, and a caret inside of an emoji would break it.
            func whole(_ place: Int) -> Int { place < end ? text.rangeOfComposedCharacterSequence(at: place).location : end }
            let start = whole(max(0, end - mark.start))
            let stop = whole(min(end, start + mark.length))
            view.setSelectedRange(NSRange(location: start, length: max(0, stop - start)))
            guard let top = mark.top.map({ max(0, end - $0) }), top > 0 else { return }
            // Only what lies above and the page itself. A long text goes on with its lines while nobody waits.
            layout.ensureLayout(forCharacterRange: NSRange(location: 0, length: min(end, top + Self.page)))
            let line = layout.boundingRect(
                forGlyphRange: layout.glyphRange(
                    forCharacterRange: NSRange(location: min(top, end), length: 0),
                    actualCharacterRange: nil), in: container)
            view.scroll(NSPoint(x: 0, y: max(0, line.minY - view.textContainerInset.height)))
        }
    }

    private final class WeakView {
        weak var value: NSTextView?
        init(_ value: NSTextView) { self.value = value }
    }

    /// All live PlainText editors (main note view and CapturePanel) so IME commits finish regardless of key window.
    private static var active = [WeakView]()

    /// The text view of the open note.
    private(set) static weak var note: NSTextView?
    static var typing: Bool { note.map { $0.window?.firstResponder === $0 } ?? false }

    /// Input methods keep unfinished text to themselves. Before it is sent, it must reach the binding.
    static func finish() {
        active.removeAll { $0.value == nil }
        let candidates: [NSTextView?] = [NSApp?.keyWindow?.firstResponder as? NSTextView, note] + active.map(\.value)
        var seen = Set<ObjectIdentifier>()
        for view in candidates.compactMap({ $0 }) where seen.insert(ObjectIdentifier(view)).inserted && view.hasMarkedText() {
            view.unmarkText()
        }
    }

    /// The system search bar above the text of the note.
    static func find(_ action: NSTextFinder.Action) {
        let sender = NSMenuItem()
        sender.tag = action.rawValue
        note?.performTextFinderAction(sender)
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeNSView(context: Context) -> NSScrollView {
        let scroll: NSScrollView
        let view: NSTextView
        if page == nil {
            scroll = NSTextView.scrollableTextView()
            view = scroll.documentView as! NSTextView
            view.font = .systemFont(ofSize: TextRole.readingSize)
            view.textContainerInset = NSSize(width: 11, height: 12)
        } else {
            // The older text system knows the exact height of every line, so a long note returns to its place.
            scroll = NSScrollView()
            view = Field(usingTextLayoutManager: false)
            view.textContainerInset = NSSize(width: 24, height: 18)
            view.textContainer?.lineFragmentPadding = 0
            view.textContainer?.widthTracksTextView = false
            view.isVerticallyResizable = true
            view.maxSize = NSSize(width: CGFloat.greatestFiniteMagnitude, height: .greatestFiniteMagnitude)
            view.autoresizingMask = .width
            view.usesFindBar = true
            view.isIncrementalSearchingEnabled = true
            scroll.hasVerticalScroller = true
            scroll.documentView = view
        }
        view.delegate = context.coordinator
        view.isRichText = false
        view.importsGraphics = false
        view.allowsUndo = true
        view.isAutomaticDashSubstitutionEnabled = false
        view.isAutomaticQuoteSubstitutionEnabled = false
        view.isAutomaticTextReplacementEnabled = false
        view.isAutomaticSpellingCorrectionEnabled = false
        view.isAutomaticLinkDetectionEnabled = false
        view.isAutomaticDataDetectionEnabled = false
        view.smartInsertDeleteEnabled = false
        view.inlinePredictionType = .no
        view.textColor = .textColor
        view.drawsBackground = false
        view.setAccessibilityLabel(label)
        scroll.drawsBackground = false
        Self.active.removeAll { $0.value == nil }
        Self.active.append(WeakView(view))
        guard page != nil else { return scroll }
        view.string = text
        context.coordinator.shown = text
        context.coordinator.dress(view)
        view.setSelectedRange(NSRange(location: 0, length: 0))
        scroll.contentView.postsBoundsChangedNotifications = true
        NotificationCenter.default.addObserver(
            context.coordinator, selector: #selector(Coordinator.scrolled),
            name: NSView.boundsDidChangeNotification, object: scroll.contentView)
        Self.note = view
        DispatchQueue.main.async { [weak view, coordinator = context.coordinator] in if let view { coordinator.restore(view) } }
        return scroll
    }

    static func dismantleNSView(_ scroll: NSScrollView, coordinator: Coordinator) {
        NotificationCenter.default.removeObserver(coordinator)
        if let view = scroll.documentView as? NSTextView {
            Self.active.removeAll { $0.value == nil || $0.value === view }
            if Self.note === view { Self.note = nil }
        }
    }

    func updateNSView(_ scroll: NSScrollView, context: Context) {
        context.coordinator.parent = self
        let view = scroll.documentView as! NSTextView
        view.isEditable = editable
        if let page, page.size != context.coordinator.size { context.coordinator.dress(view) }
        guard !same(context.coordinator.shown, text) else { return }
        if view.hasMarkedText() {
            guard text.isEmpty else { return }
            view.inputContext?.discardMarkedText()
            view.unmarkText()
        }
        view.string = text
        context.coordinator.shown = text
        context.coordinator.dress(view)
        context.coordinator.undo.removeAllActions()
    }
}
