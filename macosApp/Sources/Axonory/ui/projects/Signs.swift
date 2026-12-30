import SwiftUI
import VaultCore

/// The task in progress: a warm dot on its blue disc, a thought on its way. The word next to it names the status.
struct Impulse: View {
    var size = 16.0
    /// On a selected row everything is primary, so the dot is only a hole in the disc.
    var chosen = false

    var body: some View {
        Canvas { context, area in
            let disc = CGRect(origin: .zero, size: area)
            let dot = disc.insetBy(dx: area.width * 0.3, dy: area.height * 0.3)
            if chosen {
                var ring = Path(ellipseIn: disc)
                ring.addEllipse(in: dot)
                context.fill(ring, with: .foreground, style: FillStyle(eoFill: true))
            } else {
                context.fill(Path(ellipseIn: disc), with: .color(Color(nsColor: Tint.solid(Tint.impulse.plate))))
                context.fill(Path(ellipseIn: dot), with: .color(Color(nsColor: Tint.solid(Tint.impulse.dot))))
            }
        }
        .frame(width: size, height: size)
    }
}

/// The glyph of a status in a row or in a card.
struct StatusGlyph: View {
    let status: TaskStatus?
    var chosen = false

    var body: some View {
        Group {
            if status == .active {
                Impulse(chosen: chosen)
            } else {
                Image(systemName: status?.symbol ?? "circle").font(.system(size: 15))
            }
        }
        .foregroundStyle(chosen ? AnyShapeStyle(.primary) : AnyShapeStyle(status?.tint ?? .secondary))
        .accessibilityHidden(true)
    }
}

struct PriorityBadge: View {
    let priority: Priority
    var chosen = false

    var body: some View {
        Text(verbatim: priority.token).role(.caption).fontWeight(.semibold)
            .foregroundStyle(chosen ? AnyShapeStyle(.primary) : priority.letter)
            .padding(.horizontal, Space.s).padding(.vertical, 1)
            .background(chosen ? AnyShapeStyle(.white.opacity(0.22)) : priority.plate, in: Capsule())
    }
}

/// The same signs in front of the words of a menu, which takes nothing but pictures.
/// A template follows the colour of its line, and everything else keeps the colour that has a meaning.
@MainActor enum Glyph {
    private static var made = [String: NSImage]()

    private static func once(_ key: String, _ make: () -> NSImage) -> NSImage {
        if let known = made[key] { return known }
        let image = make()
        made[key] = image
        return image
    }

    /// Drawn anew every time, so that it follows the appearance and the accent of the user.
    private static func drawn(_ size: NSSize, _ draw: @escaping (NSRect) -> Void) -> NSImage {
        let image = NSImage(size: size, flipped: false) {
            draw($0)
            return true
        }
        image.cacheMode = .never
        return image
    }

    private static func symbol(_ name: String, _ color: NSColor? = nil) -> NSImage {
        var look = NSImage.SymbolConfiguration(pointSize: 13, weight: .regular)
        if let color { look = look.applying(.init(paletteColors: [color])) }
        guard let sign = NSImage(systemSymbolName: name, accessibilityDescription: nil)?.withSymbolConfiguration(look) else {
            return NSImage()
        }
        // A closed pop-up button leaves no room between a symbol and its word.
        let image = drawn(NSSize(width: sign.size.width + 3, height: sign.size.height)) { area in
            sign.draw(in: NSRect(origin: area.origin, size: sign.size))
        }
        image.isTemplate = color == nil
        return image
    }

    private static func write(_ text: String, _ size: Double, _ color: NSColor, in area: NSRect) {
        let line = NSAttributedString(
            string: text, attributes: [.font: NSFont.systemFont(ofSize: size, weight: .semibold), .foregroundColor: color])
        let place = line.size()
        line.draw(at: NSPoint(x: area.midX - place.width / 2, y: area.midY - place.height / 2))
    }

    static func of(_ status: TaskStatus) -> NSImage {
        once("status " + status.token) {
            switch status {
            case .active:
                drawn(NSSize(width: 15, height: 15)) { area in
                    let disc = area.insetBy(dx: 0.5, dy: 0.5)
                    Tint.solid(Tint.impulse.plate).setFill()
                    NSBezierPath(ovalIn: disc).fill()
                    Tint.solid(Tint.impulse.dot).setFill()
                    NSBezierPath(ovalIn: disc.insetBy(dx: disc.width * 0.3, dy: disc.height * 0.3)).fill()
                }
            case .blocked: symbol(status.symbol, Tint.attention.system)
            default: symbol(status.symbol)
            }
        }
    }

    /// Nil stands for a task without a priority.
    static func of(_ priority: Priority?) -> NSImage {
        guard let priority else { return once("priority") { symbol("flag") } }
        return once("priority " + priority.token) {
            drawn(NSSize(width: 27, height: 16)) { area in
                let shape = NSBezierPath(roundedRect: area, xRadius: area.height / 2, yRadius: area.height / 2)
                NSColor.controlBackgroundColor.setFill()  // the marked line of a menu must not shine through
                shape.fill()
                let (letter, plate) = priority.pair
                plate.setFill()
                shape.fill()
                write(priority.token, 10.5, letter, in: area)
            }
        }
    }

    static func of(project: String) -> NSImage {
        let shade = ProjectShadeKt.projectShade(project: project)
        let letter = ProjectShadeKt.projectInitial(project: project)
        return once("project \(shade) \(letter)") {
            let tint = ProjectTint.of(shade)
            return drawn(NSSize(width: 16, height: 16)) { area in
                tint.soft.system.setFill()
                NSBezierPath(roundedRect: area, xRadius: area.width * 0.3, yRadius: area.width * 0.3).fill()
                write(letter, area.width * 0.55, tint.letter.system, in: area)
            }
        }
    }
}

/// A choice in a menu: the sign and the word.
struct Choice: View {
    let title: String
    let sign: NSImage

    var body: some View {
        Label {
            Text(verbatim: title)
        } icon: {
            Image(nsImage: sign)
        }
    }
}

/// The line between the glyphs of the tasks of one group. It repeats the order of the rows and means nothing else,
/// so it is faint, and it stops before a glyph.
struct AxonLine: View {
    let above: Bool
    let below: Bool
    let chosen: Bool
    /// From the content of a row to its edge, where the line of the next row begins.
    static let reach = 4.0
    private static let gap = 11.0

    var body: some View {
        Canvas { context, area in
            let middle = area.height / 2
            func draw(_ from: Double, _ to: Double) {
                let part = CGRect(x: area.width / 2 - 0.75, y: from, width: 1.5, height: to - from)
                context.fill(Path(part), with: .foreground)
            }
            if above { draw(0, middle - Self.gap) }
            if below { draw(middle + Self.gap, area.height) }
        }
        .frame(width: 2).padding(.vertical, -Self.reach)
        .foregroundStyle(chosen ? AnyShapeStyle(.primary) : AnyShapeStyle(Color.accentColor)).opacity(0.3)
        .allowsHitTesting(false).accessibilityHidden(true)
    }
}
