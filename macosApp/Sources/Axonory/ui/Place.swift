import Foundation

/// Text compared byte by byte. Swift treats й and и + ◌̆ as equal, the vault keeps both names apart.
struct Exact: Hashable, Codable {
    let text: String
    init(_ text: String) { self.text = text }
    static func == (a: Exact, b: Exact) -> Bool { a.text.utf8.elementsEqual(b.text.utf8) }
    func hash(into hasher: inout Hasher) { for byte in text.utf8 { hasher.combine(byte) } }
    init(from decoder: Decoder) throws { text = try decoder.singleValueContainer().decode(String.self) }
    func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        try container.encode(text)
    }
}

/// What the sidebar selects. The middle column lists its contents.
enum Route: Hashable, Codable {
    case inbox, problems, trash
    case project(Exact)
    case folder(Exact)
    /// The notes of a project next to its tasks, and the notes that name no project.
    case notes(Exact)
    case loose
}

/// What the middle column selects. Notes are addressed by path, cards and thoughts by UUID.
enum Pick: Hashable, Codable {
    case note(Exact)
    case card(String)
    case folder(Exact)
}

/// The window returns here after a restart. Text comes back from the draft, never from here.
struct Place: Equatable, Codable {
    var route: Route
    var pick: Pick?
    /// The text of the file behind a card instead of the card.
    var source = false

    static let demo = "demo"

    var project: String? {
        switch route {
        case .project(let name), .notes(let name): name.text
        default: nil
        }
    }

    /// Rows of notes open their text at once, they have no card.
    var opensText: Bool { if case .notes = route { true } else { route == .loose } }
    var whole: Place {
        var next = self
        if opensText { next.source = pick != nil }
        return next
    }

    init(route: Route, pick: Pick? = nil, source: Bool = false) { (self.route, self.pick, self.source) = (route, pick, source) }

    init(from decoder: Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        route = try values.decode(Route.self, forKey: .route)
        pick = try values.decodeIfPresent(Pick.self, forKey: .pick)
        source = try values.decodeIfPresent(Bool.self, forKey: .source) ?? false  // older versions had no source
    }

    static func load(_ vault: String, from defaults: UserDefaults) -> Place? {
        defaults.data(forKey: "place." + vault).flatMap { try? JSONDecoder().decode(Place.self, from: $0) }
    }

    func store(_ vault: String, in defaults: UserDefaults) {
        if let data = try? JSONEncoder().encode(self) { defaults.set(data, forKey: "place." + vault) }
    }
}

/// From the root down to the folder that holds the path, the root itself left out.
func ancestors(_ path: String) -> [String] {
    var parts = path.split(separator: "/", omittingEmptySubsequences: false)
    var result = [String]()
    while parts.count > 1 {
        parts.removeLast()
        result.insert(parts.joined(separator: "/"), at: 0)
    }
    return result
}

/// The sidebar steps aside once when the window becomes too narrow and returns with the space.
/// In between the user's own choice stands.
struct SidebarRule {
    static let threshold = 900.0
    private(set) var narrow = false
    private var hidden = false

    /// Returns the visibility to apply, or nil to leave it alone.
    mutating func resized(to width: Double, visible: Bool) -> Bool? {
        guard width > 0, (width < Self.threshold) != narrow else { return nil }
        narrow.toggle()
        if narrow {
            hidden = visible
            return visible ? false : nil
        }
        defer { hidden = false }
        return hidden && !visible ? true : nil
    }
}
