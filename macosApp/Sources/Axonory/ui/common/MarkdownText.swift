import SwiftUI
import VaultCore

/// A text for reading on a card. It is only shown, the file keeps its signs. Android has the same blocks,
/// and PageText shows them for a whole note.
struct MarkdownText: View, Equatable {
    /// Names a block for a ScrollViewReader.
    struct Block: Hashable { let index: Int }

    /// The text and where its links lead. It is replaced as a whole.
    let details: Details
    let follow: (MarkdownLink) -> Void
    /// Which `details` these are. `==` runs outside the main actor and may not touch the object itself.
    private nonisolated let identity: ObjectIdentifier

    init(details: Details, follow: @escaping (MarkdownLink) -> Void) {
        self.details = details
        self.follow = follow
        identity = ObjectIdentifier(details)
    }

    nonisolated static func == (a: MarkdownText, b: MarkdownText) -> Bool { a.identity == b.identity }

    var body: some View {
        let blocks = MarkdownKt.markdown(source: details.text)
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(blocks.enumerated()), id: \.offset) { index, block in
                let previous = index > 0 ? blocks[index - 1] : nil
                spoken(part(block, index), block).padding(.top, Self.gapBefore(previous, block)).id(Block(index: index))
            }
        }
        .textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading)
        // Every address is taken here, so nothing goes on to the system or the network.
        .environment(
            \.openURL,
            OpenURLAction { url in
                let place = url.pathComponents.compactMap(Int.init)
                if place.count == 2, blocks.indices.contains(place[0]), blocks[place[0]].runs.indices.contains(place[1]),
                    let link = blocks[place[0]].runs[place[1]].link
                {
                    follow(link)
                }
                return .handled
            })
    }

    private static func isListItem(_ kind: MarkdownKind) -> Bool {
        kind == .bullet || kind == .number || kind == .check
    }

    private static func gapBefore(_ previous: MarkdownBlock?, _ current: MarkdownBlock) -> Double {
        guard let previous else { return 0 }
        if current.kind == .heading { return Space.m }
        if previous.kind == .heading { return Space.xs }
        if isListItem(previous.kind) && isListItem(current.kind) { return Space.xs }
        return Space.m
    }

    /// Links inside a text are lost to VoiceOver when it is selectable or a part of a row, and a sign has no words there.
    /// So a block with links says them itself and offers every link as an action.
    @ViewBuilder private func spoken(_ view: some View, _ block: MarkdownBlock) -> some View {
        let runs = block.runs
        let shown = runs.indices.filter { runs[$0].link != nil }
        if shown.isEmpty {
            view
        } else {
            let words = runs.indices.map { runs[$0].text + (sign(runs, $0).map { " (\($0))" } ?? "") }.joined()
            view.accessibilityElement(children: .combine)
                .accessibilityLabel(Text(verbatim: said(block) + words)).accessibilityValue(Text(verbatim: ""))
                .accessibilityActions {
                    ForEach(shown, id: \.self) { i in Button(runs[i].text) { if let link = runs[i].link { follow(link) } } }
                }
        }
    }

    /// What the sign of a list row says in front of its text.
    private func said(_ block: MarkdownBlock) -> String {
        switch block.kind {
        case .check: (block.done ? localized("Done") : localized("Open")) + ", "
        case .number: block.number + " "
        default: ""
        }
    }

    /// The words of the sign behind a run. A link may go on in the next one, for example in bold.
    private func sign(_ runs: [MarkdownRun], _ i: Int) -> String? {
        guard let link = runs[i].link, i + 1 == runs.count || runs[i + 1].link != link else { return nil }
        return details.way(link: link).sign
    }

    @ViewBuilder private func part(_ block: MarkdownBlock, _ index: Int) -> some View {
        switch block.kind {
        case .heading:
            letters(block, index).role(block.level < 3 ? .heading : .subheading)
                .accessibilityAddTraits(.isHeader)
        case .bullet: item(block, index) { Text(verbatim: "•") }
        case .number: item(block, index) { Text(verbatim: block.number).monospacedDigit() }
        case .check:
            item(block, index) {
                Image(systemName: block.done ? "checkmark.square.fill" : "square")
                    .font(.system(size: 13))
                    .accessibilityLabel(block.done ? localized("Done") : localized("Open"))
            }
        case .quote:
            letters(block, index).role(.reading).foregroundStyle(.secondary).padding(.leading, Space.m)
                .overlay(alignment: .leading) { Capsule().fill(Color.line).frame(width: 3) }
        case .code:
            ScrollView(.horizontal) { Text(verbatim: block.text).role(.path).fixedSize().padding(Space.m) }
                .background(.quaternary.opacity(0.5), in: RoundedRectangle(cornerRadius: Radius.row))
        case .rule: Divider()
        default: letters(block, index).role(.reading)
        }
    }

    private func item(_ block: MarkdownBlock, _ index: Int, @ViewBuilder sign: () -> some View) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: Space.s) {
            sign().role(.reading).foregroundStyle(.secondary).frame(minWidth: 18)
            letters(block, index).role(.reading).foregroundStyle(block.done ? .secondary : .primary)
        }
        .padding(.leading, Space.l * Double(block.level)).accessibilityElement(children: .combine)
    }

    /// A link that opens nothing has a sign behind it.
    private func letters(_ block: MarkdownBlock, _ index: Int) -> Text {
        let runs = block.runs
        return runs.enumerated().reduce(Text(verbatim: "")) { result, item in
            let (i, run) = item
            var part = AttributedString(run.text)
            var intent = InlinePresentationIntent()
            if run.strong { intent.insert(.stronglyEmphasized) }
            if run.emphasis { intent.insert(.emphasized) }
            if run.struck { intent.insert(.strikethrough) }
            if run.code {
                intent.insert(.code)
                part.backgroundColor = Color.primary.opacity(0.08)
            }
            if !intent.isEmpty { part.inlinePresentationIntent = intent }
            guard let link = run.link else { return result + Text(part) }
            let way = details.way(link: link)
            part.link = URL(string: "axonory-link:///\(index)/\(i)")
            part.underlineStyle = .single
            part.foregroundColor = way.sign == nil ? .accentColor : .secondary
            guard sign(runs, i) != nil else { return result + Text(part) }
            return result + Text(part) + Text(verbatim: "\u{202F}")
                + Text(Image(systemName: way.state.symbol)).font(.caption).foregroundColor(way.state.color)
        }
    }
}

extension LinkState {
    var symbol: String {
        switch self {
        case .missing: "exclamationmark.triangle"
        case .ambiguous: "square.on.square"
        case .attachment: "paperclip"
        default: "arrow.up.right"
        }
    }
    var color: Color { self == .missing || self == .ambiguous ? .attention : .secondary }
}

#Preview("Markdown") {
    MarkdownText(
        details: Details(
            id: "", text: "## Cedar\nAsk about **saplings**, [[Soil]] and `soil`.\n\n- [x] Sunny place\n- [ ] Dig\n\n> It grows slowly.",
            obstacle: nil, ways: LinkWays()),
        follow: { _ in }
    )
    .padding(Space.l).frame(width: 360)
}
