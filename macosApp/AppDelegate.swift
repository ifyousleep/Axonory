import AppKit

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
