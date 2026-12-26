import AppKit
import VaultCore

@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate {
    let editor = Editor()
    private var panel: CapturePanel?
    private var keyMonitor: Any?

    func applicationDidFinishLaunching(_ notification: Notification) {
        let language = Locale.preferredLanguages.first ?? "en"
        AxonoryTexts.shared.useLanguage(code: language)
        panel = CapturePanel(editor)
        keyMonitor = NSEvent.addLocalMonitorForEvents(matching: .keyDown, handler: TextSize.follow)
    }

    func applicationWillTerminate(_ notification: Notification) {
        if let keyMonitor { NSEvent.removeMonitor(keyMonitor) }
        keyMonitor = nil
        editor.close()
    }

    /// Another app may have changed the files in the meantime.
    func applicationDidBecomeActive(_ notification: Notification) { editor.navigator.look() }

    func applicationShouldTerminate(_ sender: NSApplication) -> NSApplication.TerminateReply {
        guard editor.inbox.flush() || editor.inbox.leavesThought() else {
            // Closing the window quits the app. Staying means that the window comes back under the panel.
            if let window = vaultWindow, !window.isMiniaturized { window.makeKeyAndOrderFront(nil) }
            return .terminateCancel
        }
        if editor.writer.leave() { return .terminateNow }
        showWindow()  // the text exists nowhere else
        return .terminateCancel
    }
}
