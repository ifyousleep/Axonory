import SwiftUI

/// A message that stays above the content it is about.
struct Notice<Actions: View>: View {
    let title: String
    let text: String
    var tone = Tone.attention
    @ViewBuilder let actions: Actions

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: Space.s) {
            Image(systemName: "exclamationmark.triangle").foregroundStyle(tone.color).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: Space.s) {
                Text(verbatim: title).fontWeight(.semibold).foregroundStyle(tone.color)
                Text(verbatim: text).fixedSize(horizontal: false, vertical: true).textSelection(.enabled)
                Flow { actions }
            }
            Spacer(minLength: 0)
        }
        .padding(Space.m).background(tone.soft, in: RoundedRectangle(cornerRadius: Radius.card))
        .accessibilityElement(children: .contain)
    }
}
