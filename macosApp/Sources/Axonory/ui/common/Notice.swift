import SwiftUI

/// A message that stays above the content it is about.
struct Notice<Actions: View>: View {
    let title: String
    var text = ""
    var tone = Tone.attention
    /// The sign of what the message is about, when it has one of its own.
    var symbol: String?
    @ViewBuilder let actions: Actions

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: Space.s) {
            Image(systemName: symbol ?? tone.symbol).foregroundStyle(tone.color).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: Space.s) {
                Text(verbatim: title).fontWeight(.semibold).foregroundStyle(tone.color)
                    .fixedSize(horizontal: false, vertical: true).textSelection(.enabled)
                if !text.isEmpty { Text(verbatim: text).fixedSize(horizontal: false, vertical: true).textSelection(.enabled) }
                Flow { actions }
            }
            Spacer(minLength: 0)
        }
        .padding(Space.m).background(tone.soft, in: RoundedRectangle(cornerRadius: Radius.card))
        .accessibilityElement(children: .contain)
    }
}

#Preview("Tones") {
    VStack(spacing: Space.m) {
        Notice(title: "Export complete", tone: .done) {}
        Notice(title: "File modified on disk", text: "Your text remains in the editor.") {
            Button("Save Copy") {}
            Button("Use Disk") {}
        }
        Notice(title: "Write failed", text: "Check folder access and retry.", tone: .danger) {
            Button("Retry") {}
        }
    }
    .padding(Space.l)
    .frame(width: 420)
}
