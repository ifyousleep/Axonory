import SwiftUI

/// The standard text view without substitutions: Markdown keeps its dashes and quotes as typed.
struct PlainText: NSViewRepresentable {
    @Binding var text: String
    let label: String
    var editable = true
    let escape: () -> Void

    final class Coordinator: NSObject, NSTextViewDelegate {
        var parent: PlainText
        init(_ parent: PlainText) { self.parent = parent }

        func textDidChange(_ notification: Notification) {
            guard let view = notification.object as? NSTextView else { return }
            parent.text = view.string
        }

        func textView(_ view: NSTextView, doCommandBy selector: Selector) -> Bool {
            guard selector == #selector(NSResponder.cancelOperation(_:)) else { return false }
            parent.escape()
            return true
        }
    }

    /// Input methods keep unfinished text to themselves. Before it is sent, it must reach the binding.
    static func finish() {
        guard let view = NSApp.keyWindow?.firstResponder as? NSTextView, view.hasMarkedText() else { return }
        view.unmarkText()
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeNSView(context: Context) -> NSScrollView {
        let scroll = NSTextView.scrollableTextView()
        let view = scroll.documentView as! NSTextView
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
        view.font = .systemFont(ofSize: 15)
        view.textColor = .textColor
        view.drawsBackground = false
        view.textContainerInset = NSSize(width: 11, height: 12)
        view.setAccessibilityLabel(label)
        scroll.drawsBackground = false
        return scroll
    }

    func updateNSView(_ scroll: NSScrollView, context: Context) {
        context.coordinator.parent = self
        let view = scroll.documentView as! NSTextView
        view.isEditable = editable
        // Byte by byte: Swift treats different Unicode forms of one word as equal.
        guard !view.hasMarkedText(), !view.string.utf8.elementsEqual(text.utf8) else { return }
        view.string = text
        view.undoManager?.removeAllActions(withTarget: view.textStorage as Any)
    }
}
