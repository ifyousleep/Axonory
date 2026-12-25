import SwiftUI
import VaultCore

/// A message that stays above the content it is about.
struct Notice<Actions: View>: View {
    let title: String
    let text: String
    @ViewBuilder let actions: Actions

    private static var fill: Color {
        Color(nsColor: NSColor(name: nil) {
            $0.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua
                ? NSColor(srgbRed: 0x48 / 255, green: 0x29 / 255, blue: 0x1F / 255, alpha: 1)
                : NSColor(srgbRed: 1, green: 0xEB / 255, blue: 0xDF / 255, alpha: 1)
        })
    }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Image(systemName: "exclamationmark.triangle").foregroundStyle(Color.warning).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 6) {
                Text(title).fontWeight(.semibold).foregroundStyle(Color.warning)
                Text(verbatim: text).fixedSize(horizontal: false, vertical: true).textSelection(.enabled)
                Flow { actions }
            }
            Spacer(minLength: 0)
        }
        .padding(12).background(Self.fill, in: RoundedRectangle(cornerRadius: 10))
        .accessibilityElement(children: .contain)
    }
}

/// Brings the main window forward when a command of the panel leads there.
func showWindow() {
    guard let window = vaultWindow else { return }
    if window.isMiniaturized { window.deminiaturize(nil) }
    window.makeKeyAndOrderFront(nil)
}

var vaultWindow: NSWindow? {
    NSApp.windows.first { $0.identifier?.rawValue.hasPrefix(Axonory.window) == true }
}

private struct CaptureForm: View {
    let editor: Editor

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let refusal = editor.inbox.refusal {
                Notice(title: "Запись не подтверждена", text: refusal.reason) {
                    if let path = refusal.path {
                        Button("Открыть заметку") {
                            editor.navigator.go(.folder(Exact(Paths.shared.parent(path: path))), .note(Exact(path)), focus: .detail)
                            showWindow()
                        }
                    } else {
                        Button("Проверить Inbox") {
                            editor.navigator.go(.inbox, focus: .list)
                            showWindow()
                        }
                    }
                    if refusal.present {
                        Button("Очистить") {
                            PlainText.finish()
                            editor.inbox.forget()
                        }
                    }
                }.padding([.horizontal, .top], 14)
            }
            PlainText(text: editor.inbox.bind(\.thought), label: "Мысль", editable: !editor.writer.capturing) { editor.inbox.composing = false }
                .overlay(alignment: .topLeading) {
                    if editor.inbox.thought.isEmpty {
                        Text("Что хотите запомнить?").font(.system(size: 15)).foregroundStyle(.tertiary)
                            .padding(.leading, 16).padding(.top, 12).allowsHitTesting(false).accessibilityHidden(true)
                    }
                }
            HStack(spacing: 8) {
                Image(systemName: "square.3.layers.3d").accessibilityHidden(true)
                Text(editor.session.working ? editor.session.store?.label ?? "" : "Демо не принимает записи")
                    .lineLimit(1).truncationMode(.middle)
                Spacer(minLength: 8)
                Text(editor.writer.capturing && editor.writer.slow ? "Отправка…" : "⌘↩").accessibilityHidden(!editor.writer.capturing)
                Button(editor.inbox.repeating ? "Повторить" : "В Inbox") {
                    PlainText.finish()
                    editor.inbox.capture()
                }
                    .keyboardShortcut(.return, modifiers: .command).buttonStyle(.borderedProminent)
                    .disabled(!editor.inbox.canCapture)
            }
            .font(.callout).foregroundStyle(.secondary).padding(14)
        }
        .frame(minWidth: 380, maxWidth: .infinity, minHeight: editor.inbox.refusal == nil ? 200 : 310, maxHeight: .infinity)
        .background(Color(nsColor: .textBackgroundColor))
    }
}

/// One small window above the main one. Closing it only hides the text.
final class CapturePanel: NSObject, NSWindowDelegate {
    private let editor: Editor
    private lazy var panel: NSPanel = {
        let panel = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 460, height: 240),
                            styleMask: [.titled, .closable, .resizable], backing: .buffered, defer: true)
        panel.title = "Новая мысль"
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
        let window = panel.parent, active = panel.isKeyWindow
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

final class AppDelegate: NSObject, NSApplicationDelegate {
    let editor = Editor()
    private var panel: CapturePanel?

    func applicationDidFinishLaunching(_ notification: Notification) {
        panel = CapturePanel(editor)
        NSEvent.addLocalMonitorForEvents(matching: .keyDown, handler: TextSize.follow)
    }

    /// Another app may have changed the files in the meantime.
    func applicationDidBecomeActive(_ notification: Notification) { editor.checker.start(returned: true) }

    func applicationShouldTerminate(_ sender: NSApplication) -> NSApplication.TerminateReply {
        guard editor.inbox.leavesThought() else {
            // Closing the window quits the app. Staying means that the window comes back under the panel.
            if let window = vaultWindow, !window.isMiniaturized { window.makeKeyAndOrderFront(nil) }
            return .terminateCancel
        }
        if editor.writer.leave() { return .terminateNow }
        showWindow() // the text exists nowhere else
        return .terminateCancel
    }
}
