import SwiftUI
import VaultCore

/// The roles that the system has no colour for. Everything else is a system colour: the accent of the user,
/// labels, separators and selection. The map lies in docs/design/design-system.
struct Tint {
    let light: Int, dark: Int
    /// For increased contrast.
    let strongLight: Int, strongDark: Int

    static let attention = Tint(light: 0x8A5300, dark: 0xF5BF6B, strongLight: 0x6B4000, strongDark: 0xFFDDA8)
    static let attentionSoft = Tint(light: 0xFFEED0, dark: 0x42300E, strongLight: 0xFFEED0, strongDark: 0x42300E)
    /// The one thing that comes first. The letter only ever stands on its own plate.
    static let first = Tint(light: 0x452A00, dark: 0x42300E, strongLight: 0x000000, strongDark: 0x000000)
    static let firstPlate = Tint(light: 0xFFBE55, dark: 0xF5BF6B, strongLight: 0xFFBE55, strongDark: 0xFFDDA8)
    /// A thought on its way. Both colours belong to the mark and are the same everywhere.
    static let impulse = (dot: 0xFFB98A, plate: 0x2447C4)
    static let danger = Tint(light: 0xB3261E, dark: 0xFFB4AB, strongLight: 0x7A1A14, strongDark: 0xFFDAD6)
    static let dangerSoft = Tint(light: 0xFBE3E1, dark: 0x5A1B18, strongLight: 0xFBE3E1, strongDark: 0x5A1B18)

    static func solid(_ hex: Int) -> NSColor {
        NSColor(srgbRed: Double(hex >> 16 & 0xFF) / 255, green: Double(hex >> 8 & 0xFF) / 255, blue: Double(hex & 0xFF) / 255, alpha: 1)
    }

    var color: Color { Color(nsColor: system) }

    var system: NSColor {
        NSColor(name: nil) {
            let strong = NSWorkspace.shared.accessibilityDisplayShouldIncreaseContrast
            return $0.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua
                ? Self.solid(strong ? strongDark : dark) : Self.solid(strong ? strongLight : light)
        }
    }
}

/// The plate of a project. Android has the same four in the same order, and the core tells which one a name gets.
struct ProjectTint {
    let soft: Tint, letter: Tint
    let softColor: Color, letterColor: Color

    private init(_ softLight: Int, _ light: Int, _ softDark: Int, _ dark: Int) {
        let soft = Tint(light: softLight, dark: softDark, strongLight: softLight, strongDark: softDark)
        let letter = Tint(light: light, dark: dark, strongLight: 0x000000, strongDark: 0xFFFFFF)
        self.soft = soft
        self.letter = letter
        self.softColor = soft.color
        self.letterColor = letter.color
    }

    static let teal = ProjectTint(0xCFF2ED, 0x083933, 0x1B4D47, 0xC5F0EA)
    static let plum = ProjectTint(0xF3DEF5, 0x5A1F63, 0x4A2A50, 0xF3DEF5)
    static let sky = ProjectTint(0xD3EEFA, 0x0B4560, 0x12405A, 0xCFEBFA)
    static let rose = ProjectTint(0xFFDDE3, 0x7A1733, 0x5C2434, 0xFFDDE3)
    static let all = [teal, plum, sky, rose]

    static func of(_ shade: ProjectShade) -> ProjectTint {
        switch shade {
        case .teal: .teal
        case .plum: .plum
        case .sky: .sky
        default: .rose
        }
    }
}

extension Color {
    /// P1, a blocked task, a conflict: something to look at that has not failed.
    static let attention = Tint.attention.color
    static let attentionSoft = Tint.attentionSoft.color
    /// A known failure or a deletion for good.
    static let danger = Tint.danger.color
    static let dangerSoft = Tint.dangerSoft.color
    static let card = Color(nsColor: .controlBackgroundColor)
    static let line = Color(nsColor: .separatorColor)
    static let page = Color(nsColor: .textBackgroundColor)
}

/// How serious a message is. Without a known cause it asks for attention. What has succeeded is never shown as a warning.
enum Tone {
    case done, attention, danger

    var color: Color {
        switch self {
        case .done: .primary
        case .attention: .attention
        case .danger: .danger
        }
    }
    var soft: AnyShapeStyle {
        switch self {
        case .done: AnyShapeStyle(.quaternary)
        case .attention: AnyShapeStyle(Color.attentionSoft)
        case .danger: AnyShapeStyle(Color.dangerSoft)
        }
    }
    var symbol: String { self == .done ? "checkmark.circle" : "exclamationmark.triangle" }
}
