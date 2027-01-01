import SwiftUI
import VaultCore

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
    /// Tells the text of one opened note from that of the next.
    var session = 0
    /// Only the open note holds it. Its coordinator has this view, and together they would never go.
    weak var kept: Kept?
    /// Asked for every change: the window may have moved on before the view hears of it.
    var accepts: () -> Bool = { true }
    /// Asked before an undo, which does not ask as a key does.
    var reverts: () -> Bool = { true }
    var browse: ((String) -> Void)?
    let escape: () -> Void

    /// Lines of a note stay readable in a wide window. A click next to them still reaches the text.
    class Field: NSTextView {
        static let width = 680.0
        /// The room beside the letters, which a view draws in. It is a part of the text container, or it would be cut off.
        var margin = 0.0 {
            didSet {
                textContainer?.lineFragmentPadding = margin
                textContainerInset.width -= margin - oldValue
            }
        }
        /// The input method has let its letters go.
        var unmarked: (() -> Void)?
        /// Scrolls to the remembered place. Before the first drawing, so that the beginning does not flash up.
        var settle: (() -> Void)?
        /// The note that the view was made for.
        var session = 0
        /// The keyboard has gone from here.
        var left: (() -> Void)?
        /// The keyboard is in the text. The window names its responder only after it was asked.
        private(set) var focused = false
        /// The keyboard has come or gone.
        var turned: (() -> Void)?
        /// A click on the check at this place of the text.
        var ticked: ((Int) -> Void)?

        override func becomeFirstResponder() -> Bool {
            let came = super.becomeFirstResponder()
            if came {
                focused = true
                turned?()
            }
            return came
        }

        override func resignFirstResponder() -> Bool {
            let gone = super.resignFirstResponder()
            if gone {
                focused = false
                turned?()
                left?()
            }
            return gone
        }

        private var pressedLink: (address: String, down: NSEvent)?

        private func web(_ event: NSEvent) -> String? {
            guard !hasMarkedText(), let coordinator = delegate as? Coordinator, coordinator.parent.browse != nil,
                coordinator.parent.page?.source == false,
                let layoutManager, let textContainer, layoutManager.numberOfGlyphs > 0
            else { return nil }
            let point = convert(event.locationInWindow, from: nil)
            let place = NSPoint(x: point.x - textContainerOrigin.x, y: point.y - textContainerOrigin.y)
            let glyph = layoutManager.glyphIndex(for: place, in: textContainer)
            guard glyph < layoutManager.numberOfGlyphs,
                layoutManager.boundingRect(forGlyphRange: NSRange(location: glyph, length: 1), in: textContainer).contains(place)
            else { return nil }
            return coordinator.painter.web(at: layoutManager.characterIndexForGlyph(at: glyph), selection: selectedRange())
        }

        override func mouseDragged(with event: NSEvent) {
            guard let press = pressedLink else { return super.mouseDragged(with: event) }
            pressedLink = nil
            // NSTextView tracks selection from mouseDown. Give it the original press and the first drag.
            NSApp.postEvent(event, atStart: true)
            super.mouseDown(with: press.down)
        }

        override func mouseUp(with event: NSEvent) {
            guard let press = pressedLink else { return super.mouseUp(with: event) }
            pressedLink = nil
            if web(event) == press.address { (delegate as? Coordinator)?.parent.browse?(press.address) }
        }

        override func mouseDown(with event: NSEvent) {
            pressedLink = nil
            guard event.clickCount == 1, event.modifierFlags.intersection([.shift, .command, .option, .control]).isEmpty else {
                return super.mouseDown(with: event)
            }
            if let address = web(event) {
                pressedLink = (address, event)
                return
            }
            if isEditable, let ticked, let check = check(at: convert(event.locationInWindow, from: nil)) { return ticked(check) }
            super.mouseDown(with: event)
        }

        /// The check that is drawn at this point of the view.
        func check(at point: NSPoint) -> Int? {
            guard let layout = layoutManager as? LiveLayout, let textContainer else { return nil }
            let place = NSPoint(x: point.x - textContainerOrigin.x, y: point.y - textContainerOrigin.y)
            return layout.check(at: place, in: textContainer)
        }

        override func unmarkText() {
            super.unmarkText()
            unmarked?()
        }

        override func viewWillDraw() {
            settled()
            super.viewWillDraw()
        }

        func settled() {
            let settle = settle
            self.settle = nil
            settle?()
        }

        override func setFrameSize(_ size: NSSize) {
            super.setFrameSize(size)
            let width = max(0, min(size.width - 2 * textContainerInset.width, Self.width + 2 * margin))
            guard let textContainer, textContainer.size.width != width else { return }
            textContainer.size = NSSize(width: width, height: .greatestFiniteMagnitude)
        }
    }

    /// The edits of one text. A refused undo stays in the history.
    final class History: UndoManager {
        var reverts: () -> Bool = { true }
        override func undo() { if reverts() { super.undo() } else { NSSound.beep() } }
        override func redo() { if reverts() { super.redo() } else { NSSound.beep() } }
    }

    @MainActor
    final class Coordinator: NSObject, NSTextViewDelegate {
        var parent: PlainText
        let undo = History()
        let painter = Painter()
        var size = 0.0
        /// The text in the view, ready for quick comparison.
        var shown = ""
        /// The view is still on its way to the remembered place.
        var settling = true
        init(_ parent: PlainText) {
            self.parent = parent
            super.init()
            undo.reverts = { [weak self] in self?.parent.reverts() ?? true }
        }

        func undoManager(for view: NSTextView) -> UndoManager? { undo }

        func textView(_ view: NSTextView, shouldChangeTextIn range: NSRange, replacementString text: String?) -> Bool {
            let accepts = parent.accepts()
            if !accepts { NSSound.beep() }  // the letter is not lost without a word
            return accepts
        }

        func textDidChange(_ notification: Notification) {
            guard let view = notification.object as? NSTextView else { return }
            shown = view.string
            shown.makeContiguousUTF8()
            parent.text = shown
            if parent.page != nil { painter.follow(view, shown) }
            record(view)
        }

        func textViewDidChangeSelection(_ notification: Notification) {
            guard let view = notification.object as? NSTextView else { return }
            if parent.page != nil { painter.select(view) }
            record(view)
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
            page.moved(
                Mark(
                    start: max(0, end - range.location), length: range.length,
                    top: view.visibleRect.minY > 0 ? max(0, end - PlainText.top(view)) : nil))
        }

        func dress(_ view: NSTextView) {
            guard let page = parent.page else { return }
            size = page.size
            painter.dress(view, size: page.size, source: page.source)
            view.defaultParagraphStyle = painter.plain[.paragraphStyle] as? NSParagraphStyle
        }

        /// One step for undo. The same words stay selected.
        func toggle(_ view: NSTextView, _ kind: MarkdownMarkKind) {
            guard let page = parent.page, view.isEditable, !view.hasMarkedText() else { return }
            let range = view.selectedRange()
            let text = view.string
            let edit = MarkdownEditKt.markdownToggle(
                source: text, kind: kind, start: Int32(range.location), end: Int32(range.upperBound),
                body: page.source ? HeaderKt.bodyStart(text: text) : 0)
            guard let edit else { return NSSound.beep() }
            guard apply(view, edit) else { return }
            view.scrollRangeToVisible(view.selectedRange())
        }

        /// Ticks the task in the line of the cursor, or makes the line a task.
        func check(_ view: NSTextView) {
            guard let page = parent.page, view.isEditable, !view.hasMarkedText() else { return }
            let range = view.selectedRange()
            let text = view.string
            let edit = MarkdownCheckKt.markdownCheck(
                source: text, start: Int32(range.location), end: Int32(range.upperBound),
                body: page.source ? HeaderKt.bodyStart(text: text) : 0)
            guard let edit else { return NSSound.beep() }
            guard apply(view, edit) else { return }
            view.scrollRangeToVisible(view.selectedRange())
        }

        /// Ticks or unticks the existing checkbox at `place`. Leaves text and selection alone if none is there.
        func tick(_ view: NSTextView, at place: Int) {
            guard let page = parent.page, !page.source, view.isEditable, !view.hasMarkedText() else { return }
            let range = view.selectedRange()
            let edit = MarkdownCheckKt.markdownTick(source: view.string, place: Int32(place), body: 0)
            guard let edit else { return }
            _ = apply(view, edit, select: range)
        }

        private func apply(_ view: NSTextView, _ edit: MarkdownEdit, select: NSRange? = nil) -> Bool {
            let place = NSRange(Int(edit.start)..<Int(edit.end))
            if place.length > 0 || !edit.text.isEmpty {
                view.breakUndoCoalescing()
                guard view.shouldChangeText(in: place, replacementString: edit.text) else { return false }
                view.textStorage?.replaceCharacters(in: place, with: edit.text)
                view.didChangeText()
                view.breakUndoCoalescing()
            }
            let next = select ?? NSRange(Int(edit.from)..<Int(edit.to))
            if view.selectedRange() != next { view.setSelectedRange(next) }
            return true
        }

        fileprivate func redate(_ view: NSTextView, as saved: String) {
            guard !view.hasMarkedText() else { return }
            let change = TextChange(from: shown, to: saved)
            let range = view.selectedRange()
            view.breakUndoCoalescing()
            view.textStorage?.replaceCharacters(in: NSRange(location: Int(change.start), length: Int(change.removed)), with: change.added)
            shown = saved
            if parent.page != nil { painter.follow(view, shown) }
            let start = Int(change.moved(place: Int32(range.location)))
            view.setSelectedRange(NSRange(location: start, length: Int(change.moved(place: Int32(range.upperBound))) - start))
            // Earlier edits know their places only as long as nothing before them has moved.
            if change.added.utf16.count != Int(change.removed) { undo.removeAllActions() }
        }

        func restore(_ view: NSTextView) {
            defer { settling = false }
            guard let mark = parent.page?.mark else { return }
            let text = view.string as NSString
            let end = text.length
            // Another program may have changed the text, and a caret inside of an emoji would break it.
            func whole(_ place: Int) -> Int { place < end ? text.rangeOfComposedCharacterSequence(at: place).location : end }
            let start = whole(max(0, end - mark.start))
            let stop = whole(min(end, start + mark.length))
            view.setSelectedRange(NSRange(location: start, length: max(0, stop - start)))
            let top = mark.top.map { max(0, end - $0) } ?? 0
            if top > 0 { PlainText.scroll(view, to: top) } else { view.scroll(.zero) }
        }
    }

    /// The editor of a note while its page is read. It comes back with the cursor and the undo history.
    @MainActor final class Kept {
        fileprivate var coordinator: Coordinator?
        fileprivate var scroll: NSScrollView?
    }

    private final class WeakView {
        weak var value: NSTextView?
        init(_ value: NSTextView) { self.value = value }
    }

    /// All live PlainText editors (main note view and CapturePanel) so IME commits finish regardless of key window.
    private static var active = [WeakView]()

    /// The views of notes that are alive, the newest one last. A window that was put away may still hold one.
    private static var notes = [WeakView]()

    /// The text view of the open note, in the editor or as a page.
    static var note: NSTextView? {
        let views = notes.compactMap(\.value)
        return views.last { $0.window?.isVisible == true } ?? views.last
    }
    /// The view of exactly this text in this window, once it is there.
    static func field(in window: NSWindow, session: Int, page: Bool) -> Field? {
        notes.compactMap { $0.value as? Field }
            .last { $0.window === window && $0.session == session && ($0 is PageText.Field) == page }
    }
    static func open(_ view: NSTextView) {
        close(view)
        notes.append(WeakView(view))
    }
    static func close(_ view: NSTextView) { notes.removeAll { $0.value == nil || $0.value === view } }

    static var typing: Bool { note.map { $0.window?.firstResponder === $0 } ?? false }

    /// More characters than any window shows.
    private static let screen = 20_000

    /// The line with this place becomes the first one.
    static func scroll(_ view: NSTextView, to place: Int) {
        guard let layout = view.layoutManager, let container = view.textContainer else { return }
        let end = view.textStorage?.length ?? 0
        // Only what lies above and the page itself. A long text goes on with its lines while nobody waits.
        layout.ensureLayout(forCharacterRange: NSRange(location: 0, length: min(end, place + screen)))
        let line = layout.boundingRect(
            forGlyphRange: layout.glyphRange(
                forCharacterRange: NSRange(location: min(place, end), length: 0),
                actualCharacterRange: nil), in: container)
        view.scroll(NSPoint(x: 0, y: max(0, line.minY)))
    }

    /// The first place on the screen, the same that scroll was asked for.
    static func top(_ view: NSTextView) -> Int {
        view.characterIndexForInsertion(at: NSPoint(x: 0, y: view.visibleRect.minY + view.textContainerInset.height + 1))
    }

    /// The older text system knows the exact height of every line, so a long note returns to its place.
    static func scrolling(_ view: Field) -> NSScrollView {
        let scroll = NSScrollView()
        view.textContainerInset = NSSize(width: 24, height: 18)
        view.textContainer?.lineFragmentPadding = 0
        view.textContainer?.widthTracksTextView = false
        view.isVerticallyResizable = true
        view.maxSize = NSSize(width: CGFloat.greatestFiniteMagnitude, height: .greatestFiniteMagnitude)
        view.autoresizingMask = .width
        view.usesFindBar = true
        view.isIncrementalSearchingEnabled = true
        scroll.hasVerticalScroller = true
        scroll.drawsBackground = false
        scroll.documentView = view
        scroll.contentView.postsBoundsChangedNotifications = true
        return scroll
    }

    /// Input methods keep unfinished text to themselves. Before it is sent, it must reach the binding.
    static func finish() {
        active.removeAll { $0.value == nil }
        let candidates: [NSTextView?] = [NSApp?.keyWindow?.firstResponder as? NSTextView, note] + active.map(\.value)
        var seen = Set<ObjectIdentifier>()
        for view in candidates.compactMap({ $0 }) where seen.insert(ObjectIdentifier(view)).inserted && view.hasMarkedText() {
            view.unmarkText()
        }
    }

    /// A save has dated the source of the open note. Only the date changes on the screen, the cursor and the undo history stay.
    static func redate(_ text: String, as saved: String) {
        guard !same(text, saved), let note, let coordinator = note.delegate as? Coordinator, same(coordinator.shown, text) else { return }
        coordinator.redate(note, as: saved)
    }

    /// The system search bar above the text of the note.
    static func find(_ action: NSTextFinder.Action) {
        let sender = NSMenuItem()
        sender.tag = action.rawValue
        note?.performTextFinderAction(sender)
    }

    /// Bold or italic letters in the note, when the keyboard is in its text.
    static func toggle(_ kind: MarkdownMarkKind) {
        finish()
        guard typing, let note else { return }
        (note.delegate as? Coordinator)?.toggle(note, kind)
    }

    /// Ticks the task in the line of the cursor, or makes the line a task.
    static func check() {
        finish()
        guard typing, let note else { return }
        (note.delegate as? Coordinator)?.check(note)
    }

    func makeCoordinator() -> Coordinator {
        let coordinator = kept?.coordinator ?? Coordinator(self)
        kept?.coordinator = coordinator
        return coordinator
    }

    /// The note is on the screen, for the first time or again.
    private func enter(_ scroll: NSScrollView, _ view: Field, _ coordinator: Coordinator) {
        coordinator.settling = true
        NotificationCenter.default.addObserver(
            coordinator, selector: #selector(Coordinator.scrolled),
            name: NSView.boundsDidChangeNotification, object: scroll.contentView)
        view.session = session
        Self.open(view)
        view.settle = { [weak view, weak coordinator] in if let view { coordinator?.restore(view) } }
        DispatchQueue.main.async { [weak view] in view?.settled() }
    }

    func makeNSView(context: Context) -> NSScrollView {
        if let scroll = kept?.scroll, let view = scroll.documentView as? Field {
            context.coordinator.parent = self
            enter(scroll, view, context.coordinator)
            Self.active.append(WeakView(view))
            return scroll
        }
        let scroll: NSScrollView
        let view: NSTextView
        if page == nil {
            scroll = NSTextView.scrollableTextView()
            view = scroll.documentView as! NSTextView
            view.font = .systemFont(ofSize: TextRole.readingSize)
            view.textContainerInset = NSSize(width: 11, height: 12)
        } else {
            let field = Field(usingTextLayoutManager: false)
            field.textContainer?.replaceLayoutManager(LiveLayout())
            scroll = Self.scrolling(field)
            field.margin = LiveLayout.margin
            view = field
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
        guard page != nil, let field = view as? Field else { return scroll }
        view.string = text
        let coordinator = context.coordinator
        coordinator.shown = text
        coordinator.dress(view)
        view.textStorage?.delegate = coordinator.painter
        field.unmarked = { [weak view, weak coordinator] in
            guard let view, let painter = coordinator?.painter else { return }
            painter.follow(view, view.string)
            painter.select(view)
        }
        field.turned = { [weak view, weak coordinator] in if let view { coordinator?.painter.select(view) } }
        field.ticked = { [weak view, weak coordinator] in if let view { coordinator?.tick(view, at: $0) } }
        view.setSelectedRange(NSRange(location: 0, length: 0))
        kept?.scroll = scroll
        enter(scroll, field, context.coordinator)
        return scroll
    }

    static func dismantleNSView(_ scroll: NSScrollView, coordinator: Coordinator) {
        // Only this one: the text view itself has its delegate among the observers, and it may come back.
        NotificationCenter.default.removeObserver(coordinator, name: NSView.boundsDidChangeNotification, object: scroll.contentView)
        if let view = scroll.documentView as? NSTextView {
            Self.active.removeAll { $0.value == nil || $0.value === view }
            Self.close(view)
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
