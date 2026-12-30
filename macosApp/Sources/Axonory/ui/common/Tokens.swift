import SwiftUI

/// Distances. A value of its own needs a reason next to it.
enum Space {
    /// Above and below the text of a list row. The row heights in Middle are measured with it.
    static let row = 5.0
    static let xs = 4.0
    static let s = 8.0
    static let m = 12.0
    static let l = 16.0
    static let xl = 24.0
    static let xxl = 32.0
}

enum Radius {
    /// A row under a dragged one.
    static let row = 6.0
    static let card = 16.0
}

/// The wide letters for the names of what is open. It is the file of Android: Roboto Flex in one style,
/// read from the bundle, so an installed font of the same name does not get in the way.
private enum Heading {
    /// Nothing changes a descriptor once it is made.
    nonisolated(unsafe) private static let face: CTFontDescriptor? = Bundle.main.url(forResource: "heading", withExtension: "ttf").flatMap {
        (CTFontManagerCreateFontDescriptorsFromURL($0 as CFURL) as? [CTFontDescriptor])?.first
    }

    static func font(_ size: Double) -> Font {
        face.map { Font(CTFontCreateWithFontDescriptor($0, size, nil)) } ?? .system(size: size, weight: .semibold)
    }
}

/// What a text is for. The sizes are those of the system wherever it has one.
enum TextRole {
    /// The name of a whole screen.
    case screen
    /// The name of a task or an entry.
    case title
    /// The name of a project or a note above its content.
    case name
    /// A part of a screen.
    case section
    case heading
    case subheading
    case row
    case reading
    case caption
    case path

    /// The text of a note or a thought, the same as in the editor.
    static let readingSize = 15.0

    var font: Font {
        switch self {
        case .screen: Heading.font(26)
        case .title: Heading.font(22)
        case .name: Heading.font(15)
        case .section: .headline
        case .heading: .title3.weight(.semibold)
        case .subheading: .system(size: Self.readingSize, weight: .semibold)
        case .row: .body.weight(.medium)
        case .reading: .system(size: Self.readingSize)
        case .caption: .callout
        case .path: .callout.monospaced()
        }
    }
}

extension View {
    func role(_ role: TextRole) -> some View { font(role.font).lineSpacing(role == .reading ? 5 : 0) }

    /// A card with content of its own.
    func panel() -> some View {
        padding(Space.l).background(Color.card, in: RoundedRectangle(cornerRadius: Radius.card))
            .overlay { RoundedRectangle(cornerRadius: Radius.card).strokeBorder(Color.line) }
    }

    /// The rows of a form as one block.
    func grouped() -> some View { background(.quaternary.opacity(0.5), in: RoundedRectangle(cornerRadius: Radius.card)) }
}
