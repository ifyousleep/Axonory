import AppKit

/// Brings the main window forward when a command of the panel leads there.
@MainActor func showWindow() {
    guard let window = vaultWindow else { return }
    if window.isMiniaturized { window.deminiaturize(nil) }
    window.makeKeyAndOrderFront(nil)
}

@MainActor var vaultWindow: NSWindow? {
    NSApp?.windows.first { $0.identifier?.rawValue.hasPrefix(Axonory.window) == true }
}
