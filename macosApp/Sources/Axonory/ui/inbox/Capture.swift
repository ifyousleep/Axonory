import SwiftUI
import VaultCore

private struct CaptureForm: View {
    let editor: Editor

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let refusal = editor.inbox.refusal {
                Notice(title: localized("Entry Not Confirmed"), text: refusal.reason, tone: .danger) {
                    if let path = refusal.path {
                        Button("Open Note") {
                            editor.navigator.go(.folder(Exact(Paths.shared.parent(path: path))), .note(Exact(path)), focus: .detail)
                            showWindow()
                        }
                    } else {
                        Button("Check Inbox") {
                            editor.navigator.go(.inbox, focus: .list)
                            showWindow()
                        }
                    }
                    if refusal.present {
                        Button("Clear") {
                            PlainText.finish()
                            editor.inbox.forget()
                        }
                        .disabled(editor.writer.capturing)
                    }
                }.padding([.horizontal, .top], Space.m)
            }
            PlainText(text: editor.inbox.bind(\.thought), label: localized("Thought"), editable: !editor.writer.capturing) {
                editor.inbox.composing = false
            }
            .overlay(alignment: .topLeading) {
                if editor.inbox.thought.isEmpty {
                    Text("What do you want to remember?").role(.reading).foregroundStyle(.tertiary)
                        .padding(.leading, Space.l).padding(.top, Space.m).allowsHitTesting(false).accessibilityHidden(true)
                }
            }
            HStack(spacing: Space.s) {
                Image(systemName: "square.3.layers.3d").accessibilityHidden(true)
                Text(verbatim: editor.session.working ? editor.session.store?.label ?? "" : localized("Demo does not accept new entries"))
                    .lineLimit(1).truncationMode(.middle)
                Spacer(minLength: 8)
                Text(verbatim: editor.writer.capturing && editor.writer.slow ? localized("Sending…") : "⌘↩").accessibilityHidden(
                    !editor.writer.capturing)
                Button(editor.inbox.repeating ? localized("Retry") : localized("Add to Inbox")) {
                    PlainText.finish()
                    editor.inbox.capture()
                }
                .keyboardShortcut(.return, modifiers: .command).buttonStyle(.borderedProminent)
                .disabled(!editor.inbox.canCapture)
            }
            .role(.caption).foregroundStyle(.secondary).padding(Space.m)
        }
        .frame(minWidth: 380, maxWidth: .infinity, minHeight: editor.inbox.refusal == nil ? 200 : 310, maxHeight: .infinity)
        .background(Color.page)
    }
}

/// One small window above the main one. Closing it only hides the text.
@MainActor
final class CapturePanel: NSObject, NSWindowDelegate {
    private let editor: Editor
    private lazy var panel: NSPanel = {
        let panel = NSPanel(
            contentRect: NSRect(x: 0, y: 0, width: 460, height: 240),
            styleMask: [.titled, .closable, .resizable], backing: .buffered, defer: true)
        panel.title = localized("New Thought")
        panel.isReleasedWhenClosed = false
        panel.hidesOnDeactivate = false
        panel.isExcludedFromWindowsMenu = true
        panel.collectionBehavior = [.fullScreenAuxiliary]
        panel.contentViewController = NSHostingController(rootView: CaptureForm(editor: editor))
        panel.setContentSize(NSSize(width: 460, height: 240))
        panel.standardWindowButton(.zoomButton)?.isEnabled = false
        panel.delegate = self
        return panel
    }()

    init(_ editor: Editor) {
        self.editor = editor
        super.init()
        editor.inbox.composed = { [weak self] open in
            DispatchQueue.main.async { if open { self?.show() } else { self?.hide() } }
        }
        if editor.inbox.composing {
            DispatchQueue.main.async { [weak self] in
                if self?.editor.inbox.composing == true { self?.show() }
            }
        }
    }

    private func show() {
        let window = vaultWindow.flatMap { $0.isVisible && !$0.isMiniaturized ? $0 : nil }
        if panel.parent !== window { panel.parent?.removeChildWindow(panel) }
        if !panel.isVisible {
            if let place = window?.frame {
                let size = panel.frame.size
                panel.setFrameOrigin(NSPoint(x: place.midX - size.width / 2, y: place.maxY - size.height - place.height * 0.18))
            } else {
                panel.center()
            }
        }
        if panel.parent == nil { window?.addChildWindow(panel, ordered: .above) }
        defer { editor.inbox.quiet = false }
        if editor.inbox.quiet { return panel.orderFront(nil) }
        panel.makeKeyAndOrderFront(nil)
        if let text = panel.contentView.flatMap(Self.text) { panel.makeFirstResponder(text) }
    }

    private func hide() {
        guard panel.isVisible || panel.parent != nil else { return }
        let window = panel.parent
        let active = panel.isKeyWindow
        window?.removeChildWindow(panel)
        panel.orderOut(nil)
        if active { window?.makeKey() }
    }

    private static func text(_ view: NSView) -> NSTextView? {
        view as? NSTextView ?? view.subviews.lazy.compactMap(text).first
    }

    func windowDidBecomeKey(_ notification: Notification) { editor.inbox.typing = true }
    func windowDidResignKey(_ notification: Notification) { editor.inbox.typing = false }

    func windowShouldClose(_ sender: NSWindow) -> Bool {
        editor.inbox.composing = false
        return false
    }
}
