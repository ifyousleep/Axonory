import SwiftUI
import VaultCore

/// A text for reading. It is only shown, the file keeps its signs. Android has the same blocks.
struct MarkdownText: View, Equatable {
    let source: String

    var body: some View {
        let blocks = MarkdownKt.markdown(source: source)
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(blocks.enumerated()), id: \.offset) { index, block in
                let previous = index > 0 ? blocks[index - 1] : nil
                part(block).padding(.top, Self.gapBefore(previous, block))
            }
        }
        .textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading)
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

    @ViewBuilder private func part(_ block: MarkdownBlock) -> some View {
        switch block.kind {
        case .heading:
            Text(letters(block)).role(block.level < 3 ? .heading : .subheading)
                .accessibilityAddTraits(.isHeader)
        case .bullet: item(block) { Text(verbatim: "•") }
        case .number: item(block) { Text(verbatim: block.number).monospacedDigit() }
        case .check:
            item(block) {
                Image(systemName: block.done ? "checkmark.square.fill" : "square")
                    .font(.system(size: 13))
                    .accessibilityLabel(block.done ? localized("Done") : localized("Open"))
            }
        case .quote:
            Text(letters(block)).role(.reading).foregroundStyle(.secondary).padding(.leading, Space.m)
                .overlay(alignment: .leading) { Capsule().fill(Color.line).frame(width: 3) }
        case .code:
            ScrollView(.horizontal) { Text(verbatim: block.text).role(.path).fixedSize().padding(Space.m) }
                .background(.quaternary.opacity(0.5), in: RoundedRectangle(cornerRadius: Radius.row))
        case .rule: Divider()
        default: Text(letters(block)).role(.reading)
        }
    }

    private func item(_ block: MarkdownBlock, @ViewBuilder sign: () -> some View) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: Space.s) {
            sign().role(.reading).foregroundStyle(.secondary).frame(minWidth: 18)
            Text(letters(block)).role(.reading).foregroundStyle(block.done ? .secondary : .primary)
        }
        .padding(.leading, Space.l * Double(block.level)).accessibilityElement(children: .combine)
    }

    private func letters(_ block: MarkdownBlock) -> AttributedString {
        block.runs.reduce(into: AttributedString()) { result, run in
            var part = AttributedString(run.text)
            var intent = InlinePresentationIntent()
            if run.strong { intent.insert(.stronglyEmphasized) }
            if run.emphasis { intent.insert(.emphasized) }
            if run.struck { intent.insert(.strikethrough) }
            if run.code {
                intent.insert(.code)
                part.backgroundColor = Color.primary.opacity(0.08)
            }
            if run.link != nil {
                part.backgroundColor = Color.accentColor.opacity(0.12)
            }
            if !intent.isEmpty { part.inlinePresentationIntent = intent }
            result += part
        }
    }
}

#Preview("Markdown") {
    MarkdownText(source: "## Cedar\nAsk about **saplings** and `soil`.\n\n- [x] Sunny place\n- [ ] Dig\n\n> It grows slowly.")
        .padding(Space.l).frame(width: 360)
}
