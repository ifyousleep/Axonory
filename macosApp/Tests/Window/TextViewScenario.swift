import SwiftUI
import VaultCore

/// The text view gives back exactly what was typed.
@MainActor func textViewScenario() throws {
    // The text view gives back exactly what was typed or pasted, unfinished input included.
    _ = NSApplication.shared
    var typed = ""
    let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 300, height: 200), styleMask: [], backing: .buffered, defer: true)
    window.contentView = NSHostingView(rootView: PlainText(text: Binding(get: { typed }, set: { typed = $0 }), label: "Мысль") {})
    window.contentView!.layoutSubtreeIfNeeded()
    @MainActor func field(_ view: NSView) -> NSTextView? { view as? NSTextView ?? view.subviews.lazy.compactMap(field).first }
    let view = field(window.contentView!)!
    let anywhere = NSRange(location: NSNotFound, length: 0)
    view.insertText("--- \"и\u{306}\" 🌱\r\n", replacementRange: anywhere)
    precondition(typed.utf8.elementsEqual("--- \"и\u{306}\" 🌱\r\n".utf8))
    view.setMarkedText("nihao", selectedRange: NSRange(location: 5, length: 0), replacementRange: anywhere)
    view.unmarkText()
    precondition(typed.hasSuffix("nihao"))

    // Real keys with every system substitution switched on: the plain control changes them, the note does not.
    @MainActor func press(_ text: String, _ view: NSTextView) {
        window.makeFirstResponder(view)
        for sign in text {
            view.keyDown(
                with: NSEvent.keyEvent(
                    with: .keyDown, location: .zero, modifierFlags: [], timestamp: ProcessInfo.processInfo.systemUptime,
                    windowNumber: window.windowNumber, context: nil, characters: String(sign), charactersIgnoringModifiers: String(sign),
                    isARepeat: false, keyCode: 0)!)
            RunLoop.main.run(until: Date().addingTimeInterval(0.01))
        }
        RunLoop.main.run(until: Date().addingTimeInterval(0.3))
    }
    UserDefaults.standard.register(defaults: [
        "NSAutomaticDashSubstitutionEnabled": true, "NSAutomaticQuoteSubstitutionEnabled": true,
        "NSAutomaticPeriodSubstitutionEnabled": true, "NSAutomaticTextReplacementEnabled": true,
        "NSAutomaticSpellingCorrectionEnabled": true,
    ])
    let keys = "a -- b \"c\" d  e --- f "
    let control = NSTextView(frame: window.contentView!.bounds)
    control.isAutomaticDashSubstitutionEnabled = true
    control.isAutomaticQuoteSubstitutionEnabled = true
    window.contentView = control
    press(keys, control)
    precondition(control.string != keys, "The control must show that substitutions work here")
    var note2 = ""
    window.contentView = NSHostingView(
        rootView: PlainText(
            text: Binding(get: { note2 }, set: { note2 = $0 }), label: "Текст",
            page: Page(size: 15, source: false, mark: nil) { _ in }
        ) {})
    window.contentView!.layoutSubtreeIfNeeded()
    RunLoop.main.run(until: Date().addingTimeInterval(0.05))
    press(keys, field(window.contentView!)!)
    precondition(note2 == keys, note2.debugDescription)

    // A note returns to its place in the text, also when the header above it appears.
    var marks: Mark?
    @MainActor func open(_ text: String, source: Bool) -> NSTextView {
        let page = Page(size: 15, source: source, mark: marks) { marks = $0 }
        window.contentView = NSHostingView(rootView: PlainText(text: .constant(text), label: "Текст", page: page) {})
        window.contentView!.layoutSubtreeIfNeeded()
        RunLoop.main.run(until: Date().addingTimeInterval(0.1))
        return field(window.contentView!)!
    }
    let long = (1...400).map { "строка \($0) 🌱\n" }.joined()
    let head = "---\ntitle: \"длинный\"\n---\n"
    let spot = (long as NSString).range(of: "строка 200")
    var shownText = open(long, source: false)
    shownText.setSelectedRange(spot)
    shownText.scrollRangeToVisible(spot)
    let seen = shownText.visibleRect.minY
    precondition(seen > 0 && marks?.length == spot.length)
    let seenMark = marks
    shownText = open(head + long, source: true)
    precondition((shownText.string as NSString).substring(with: shownText.selectedRange()) == "строка 200")
    precondition(
        shownText.visibleRect.intersects(
            shownText.layoutManager!.boundingRect(forGlyphRange: shownText.selectedRange(), in: shownText.textContainer!)))
    marks = Mark(start: long.utf16.count)
    precondition(open(head + long, source: true).visibleRect.minY == 0)  // the beginning stays the beginning
    marks = seenMark
    shownText = open(long, source: false)
    precondition(shownText.selectedRange() == spot && abs(shownText.visibleRect.minY - seen) < 40, "\(shownText.visibleRect.minY) \(seen)")
}
