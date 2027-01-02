import AppKit
import VaultCore

@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate, NSWindowDelegate {
    let editor: Editor
    let drive: DriveAuth
    private let termination = Termination()
    private var panel: CapturePanel?
    private var keyMonitor: Any?
    private weak var observedWindow: NSWindow?

    override init() {
        let language = Bundle.main.preferredLocalizations.first ?? "en"
        AxonoryTexts.shared.useLanguage(code: language)
        editor = Editor()
        drive = DriveAuth(owner: editor.stage1Owner)
        super.init()
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        panel = CapturePanel(editor)
        keyMonitor = NSEvent.addLocalMonitorForEvents(matching: .keyDown, handler: TextSize.follow)
        DispatchQueue.main.async { [weak self] in self?.attachWindowDelegate() }
    }

    func attachWindowDelegate() {
        guard let window = vaultWindow, observedWindow !== window else { return }
        observedWindow = window
        window.delegate = self
    }

    func windowShouldClose(_ sender: NSWindow) -> Bool {
        PlainText.finish()
        if editor.writer.stuck {
            return false
        }
        editor.inbox.composing = false
        return true
    }

    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        if !flag { showWindow() }
        return true
    }

    func applicationWillTerminate(_ notification: Notification) {
        if let keyMonitor { NSEvent.removeMonitor(keyMonitor) }
        keyMonitor = nil
        editor.close()
    }

    /// Another app may have changed the files in the meantime.
    func applicationDidBecomeActive(_ notification: Notification) {
        attachWindowDelegate()
        editor.navigator.look()
    }

    func applicationShouldTerminate(_ sender: NSApplication) -> NSApplication.TerminateReply {
        termination.request(editor) { sender.reply(toApplicationShouldTerminate: $0) }
    }
}

@MainActor
final class Termination {
    private var pending = false
    /// Build the operation on the main actor. Tests can hold it between the two durable writes.
    var thoughtWrite: @MainActor (InboxController) -> () -> Bool = { $0.thoughtWrite() }

    func request(_ editor: Editor, reply: @escaping @MainActor (Bool) -> Void) -> NSApplication.TerminateReply {
        guard !pending else { return .terminateLater }
        pending = true
        PlainText.finish()
        finish(editor) { allowed in
            if !allowed {
                self.pending = false
                showWindow()
            }
            reply(allowed)
        }
        return .terminateLater
    }

    private func finish(_ editor: Editor, reply: @escaping @MainActor (Bool) -> Void) {
        let writer = editor.writer
        if writer.busy {
            writer.afterWrites { self.finish(editor, reply: reply) }
            return
        }
        PlainText.finish()
        let version = writer.generation
        let text = editor.inbox.thought
        let save = thoughtWrite(editor.inbox)
        writer.leave(also: save) { saved, sent in
            // A late keystroke or an Inbox capture invalidates the snapshot, even during a slow write.
            PlainText.finish()
            guard version == writer.generation, same(text, editor.inbox.thought) else {
                self.finish(editor, reply: reply)
                return
            }
            reply(saved && (sent || editor.inbox.leavesThought()))
        }
    }
}
