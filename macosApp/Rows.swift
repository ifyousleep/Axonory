import SwiftUI

/// One value of a form: the name on the left, the control on the right.
/// Tab reaches the row even when the system lets it stop at text only. Arrows change the value.
struct ChoiceRow<Value: Equatable, Control: View>: View {
    let title: String
    let values: [Value]
    @Binding var value: Value
    let submit: () -> Void
    @ViewBuilder let control: Control

    var body: some View {
        HStack {
            Text(title).accessibilityHidden(true)
            Spacer(minLength: 12)
            ViewThatFits(in: .horizontal) { // a long project name is shortened
                control.labelsHidden().fixedSize()
                control.labelsHidden()
            }
        }
        .padding(.horizontal, 12).frame(minHeight: 38).contentShape(Rectangle())
        .focusable(!NSApp.isFullKeyboardAccessEnabled, interactions: .edit)
        .onKeyPress(keys: [.leftArrow, .rightArrow, .upArrow, .downArrow]) { press in
            let step = press.key == .leftArrow || press.key == .upArrow ? -1 : 1
            let index = values.firstIndex(of: value).map { $0 + step } ?? 0
            if values.indices.contains(index) { value = values[index] }
            return .handled
        }
        .onKeyPress(.return) {
            submit()
            return .handled
        }
    }
}

struct TextRow: View {
    let title: String
    @Binding var text: String
    var prompt = "Обязательно"
    let submit: () -> Void

    var body: some View {
        HStack {
            Text(title).accessibilityHidden(true)
            TextField(title, text: $text, prompt: Text(prompt)).labelsHidden()
                .textFieldStyle(.plain).multilineTextAlignment(.trailing)
                .accessibilityLabel(title).onSubmit(submit)
        }.padding(.horizontal, 12).frame(minHeight: 38)
    }
}

/// Why the field above cannot be accepted.
struct Complaint: View {
    let text: String

    var body: some View {
        Label(text, systemImage: "exclamationmark.triangle").font(.callout).foregroundStyle(Color.warning)
            .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 12).padding(.bottom, 8)
    }
}

extension View {
    func grouped() -> some View { background(.quaternary.opacity(0.5), in: RoundedRectangle(cornerRadius: 10)) }
}

/// The name of a value on the left and a system control on the right, which VoiceOver reads with the same name.
struct ValueRow<Control: View>: View {
    let title: String
    @ViewBuilder let control: Control

    var body: some View {
        HStack {
            Text(title).accessibilityHidden(true)
            Spacer(minLength: 12)
            control
        }.padding(.horizontal, 12).frame(minHeight: 38)
    }
}

extension ObservableObject {
    /// What $ gives for the watched object itself, for a part of it.
    func bind<Value>(_ path: ReferenceWritableKeyPath<Self, Value>) -> Binding<Value> {
        Binding(get: { self[keyPath: path] }, set: { self[keyPath: path] = $0 })
    }
}

extension Binding {
    /// Lists and pickers may report a choice in the middle of a window update, where nothing may be published.
    static func choice(_ get: @escaping () -> Value, _ set: @escaping (Value) -> Void) -> Binding {
        Binding(get: get, set: { value in DispatchQueue.main.async { set(value) } })
    }
}

/// A system pop-up button that Tab always reaches. Arrows open the list and never change the value by themselves.
struct PopUp: NSViewRepresentable {
    let label: String
    let titles: [String]
    let selected: Int?
    let choose: (Int) -> Void

    final class Button: NSPopUpButton {
        private var held = false, wanted = true

        /// SwiftUI disables the control in the middle of its own update. A focused control then asks the window
        /// for the next field, SwiftUI has to answer from the unfinished update and never returns. So it waits.
        override var isEnabled: Bool {
            get { super.isEnabled }
            set {
                wanted = newValue
                DispatchQueue.main.async { [weak self] in self?.apply() }
            }
        }

        /// A command disables the card for a moment. The keyboard returns unless it has gone elsewhere.
        private func apply() {
            guard super.isEnabled != wanted else { return }
            if !wanted, window?.firstResponder === self {
                held = true
                window?.makeFirstResponder(nil) // or AppKit hands it to the sidebar, where arrows change the place
            }
            super.isEnabled = wanted
            guard wanted, held else { return }
            held = false
            if let window, window.firstResponder === window { window.makeFirstResponder(self) }
        }
        override var acceptsFirstResponder: Bool { isEnabled }
        override var canBecomeKeyView: Bool { isEnabled && !isHiddenOrHasHiddenAncestor }
    }

    final class Coordinator: NSObject {
        var parent: PopUp
        init(_ parent: PopUp) { self.parent = parent }

        @objc func chosen(_ sender: NSPopUpButton) {
            let index = sender.indexOfSelectedItem
            parent.show(in: sender) // the value changes when the core has confirmed it
            if index != parent.selected { parent.choose(index) }
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeNSView(context: Context) -> Button {
        let button = Button(frame: .zero, pullsDown: false)
        button.target = context.coordinator
        button.action = #selector(Coordinator.chosen)
        button.setAccessibilityLabel(label)
        return button
    }

    func updateNSView(_ button: Button, context: Context) {
        context.coordinator.parent = self
        if button.itemTitles != titles {
            button.removeAllItems()
            for title in titles { button.menu?.addItem(withTitle: title, action: nil, keyEquivalent: "") } // twins stay apart
        }
        show(in: button)
    }

    private func show(in button: NSPopUpButton) { button.selectItem(at: selected ?? -1) }

    func sizeThatFits(_ proposal: ProposedViewSize, nsView: Button, context: Context) -> CGSize? {
        let size = nsView.intrinsicContentSize
        return CGSize(width: min(size.width, proposal.width ?? size.width), height: size.height)
    }
}

/// System segments that Tab always reaches. Arrows move between them, Space chooses.
struct Segments: NSViewRepresentable {
    let label: String
    let titles: [String]
    let selected: Int?
    let choose: (Int) -> Void

    final class Control: NSSegmentedControl {
        private var wanted = true

        /// Waits for the end of the update, as the pop-up button does.
        override var isEnabled: Bool {
            get { super.isEnabled }
            set {
                wanted = newValue
                DispatchQueue.main.async { [weak self] in self?.apply() }
            }
        }
        private func apply() { if super.isEnabled != wanted { super.isEnabled = wanted } }

        override var acceptsFirstResponder: Bool { isEnabled }
        override var canBecomeKeyView: Bool { isEnabled && !isHiddenOrHasHiddenAncestor }

        /// Without the system keyboard navigation the control ignores its arrows, so they choose at once.
        override func keyDown(with event: NSEvent) {
            let step = event.keyCode == 123 ? -1 : event.keyCode == 124 ? 1 : 0
            guard step != 0 else { return super.keyDown(with: event) }
            let next = selectedSegment < 0 ? 0 : selectedSegment + step
            guard (0..<segmentCount).contains(next) else { return }
            selectedSegment = next
            sendAction(action, to: target)
        }
    }

    final class Coordinator: NSObject {
        var parent: Segments
        init(_ parent: Segments) { self.parent = parent }
        @objc func chosen(_ sender: NSSegmentedControl) { parent.choose(sender.selectedSegment) }
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeNSView(context: Context) -> Control {
        let control = Control(labels: titles, trackingMode: .selectOne, target: context.coordinator,
                              action: #selector(Coordinator.chosen))
        control.setAccessibilityLabel(label)
        return control
    }

    func updateNSView(_ control: Control, context: Context) {
        context.coordinator.parent = self
        control.selectedSegment = selected ?? -1
    }

    func sizeThatFits(_ proposal: ProposedViewSize, nsView: Control, context: Context) -> CGSize? { nsView.intrinsicContentSize }
}
