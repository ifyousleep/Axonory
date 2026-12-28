import SwiftUI
import VaultCore

/// A text for reading. It is only shown, the file keeps its signs. Android has the same blocks.
struct MarkdownText: View {
    let source: String

    var body: some View {
        VStack(alignment: .leading, spacing: Space.s) {
            ForEach(Array(MarkdownKt.markdown(source: source).enumerated()), id: \.offset) { part($0.element) }
        }
        .textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder private func part(_ block: MarkdownBlock) -> some View {
        switch block.kind {
        case .heading:
            Text(letters(block)).font(block.level < 3 ? .title3.weight(.semibold) : .headline)
                .padding(.top, Space.xs).accessibilityAddTraits(.isHeader)
        case .bullet: item(block) { Text(verbatim: "•") }
        case .number: item(block) { Text(verbatim: block.number).monospacedDigit() }
        case .check:
            item(block) {
                Image(systemName: block.done ? "checkmark.square.fill" : "square")
                    .foregroundStyle(block.done ? AnyShapeStyle(.tint) : AnyShapeStyle(.secondary))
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
            if run.code { intent.insert(.code) }
            if run.link { part.foregroundColor = .accentColor }
            if !intent.isEmpty { part.inlinePresentationIntent = intent }
            result += part
        }
    }
}

#Preview("Markdown") {
    MarkdownText(source: "## Cedar\nAsk about **saplings** and `soil`.\n\n- [x] Sunny place\n- [ ] Dig\n\n> It grows slowly.")
        .padding(Space.l).frame(width: 360)
}
