import SwiftUI

/// A message that stays above the content it is about.
struct Notice<Actions: View>: View {
    let title: String
    let text: String
    @ViewBuilder let actions: Actions

    private static var fill: Color {
        Color(nsColor: NSColor(name: nil) {
            $0.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua
                ? NSColor(srgbRed: 0x48 / 255, green: 0x29 / 255, blue: 0x1F / 255, alpha: 1)
                : NSColor(srgbRed: 1, green: 0xEB / 255, blue: 0xDF / 255, alpha: 1)
        })
    }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Image(systemName: "exclamationmark.triangle").foregroundStyle(Color.warning).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 6) {
                Text(verbatim: title).fontWeight(.semibold).foregroundStyle(Color.warning)
                Text(verbatim: text).fixedSize(horizontal: false, vertical: true).textSelection(.enabled)
                Flow { actions }
            }
            Spacer(minLength: 0)
        }
        .padding(12).background(Self.fill, in: RoundedRectangle(cornerRadius: 10))
        .accessibilityElement(children: .contain)
    }
}
