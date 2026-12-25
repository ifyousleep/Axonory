import SwiftUI

extension Color {
    /// Warnings and P1. The same pair as on Android, and a stronger one for increased contrast.
    static let warning = Color(nsColor: NSColor(name: nil) {
        let strong = NSWorkspace.shared.accessibilityDisplayShouldIncreaseContrast
        return $0.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua
            ? NSColor(srgbRed: 1, green: (strong ? 0xD9 : 0xB7) / 255, blue: (strong ? 0xC7 : 0x94) / 255, alpha: 1)
            : NSColor(srgbRed: (strong ? 0x6E : 0x99) / 255, green: (strong ? 0x2A : 0x40) / 255, blue: (strong ? 0x10 : 0x1E) / 255, alpha: 1)
    })
}
