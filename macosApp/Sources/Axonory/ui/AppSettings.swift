import SwiftUI

struct AppSettings: View {
    @AppStorage("textSize") private var size = TextSize.normal

    var body: some View {
        SwiftUI.Form {
            LabeledContent("Appearance") {
                Link(
                    "Open System Settings…", destination: URL(string: "x-apple.systempreferences:com.apple.Appearance-Settings.extension")!)
            }
            Section {
                LabeledContent("Editor Text Size") {
                    Text(localized("%d pt", Int(size))).monospacedDigit()
                }
                HStack {
                    TextSizeCommands()
                }
                .buttonStyle(.bordered)
            }
        }
        .formStyle(.grouped)
        .frame(width: 480)
        .fixedSize(horizontal: false, vertical: true)
    }
}

struct TextSizeCommands: View {
    var shortcuts = false
    @AppStorage("textSize") private var size = TextSize.normal

    var body: some View {
        Button("Larger Text") { size = TextSize.larger(size) }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("+") : nil)
            .disabled(size >= TextSize.range.upperBound)
        Button("Smaller Text") { size = max(size - 1, TextSize.range.lowerBound) }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("-") : nil)
            .disabled(size <= TextSize.range.lowerBound)
        Button("Default Size") { size = TextSize.normal }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("0") : nil).disabled(size == TextSize.normal)
    }
}
