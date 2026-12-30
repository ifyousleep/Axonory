import SwiftUI

/// The names of a form share one width, so that every value starts on the same line.
private struct FieldName: View {
    let title: String
    var body: some View { Text(title).frame(width: 92, alignment: .leading).accessibilityHidden(true) }
}

/// One value of a form: the name on the left, the control next to it.
/// Tab reaches the row even when the system lets it stop at text only. Arrows change the value.
struct ChoiceRow<Value: Equatable, Control: View>: View {
    let title: String
    let values: [Value]
    @Binding var value: Value
    let submit: () -> Void
    @ViewBuilder let control: Control

    var body: some View {
        HStack {
            FieldName(title: title)
            ViewThatFits(in: .horizontal) {  // a long project name is shortened
                control.labelsHidden().fixedSize()
                control.labelsHidden()
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, Space.m).frame(minHeight: 38).contentShape(Rectangle())
        .focusable(NSApp?.isFullKeyboardAccessEnabled != true, interactions: .edit)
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
    var prompt = localized("Required")
    let submit: () -> Void

    var body: some View {
        HStack {
            FieldName(title: title)
            TextField(title, text: $text, prompt: Text(verbatim: prompt)).labelsHidden()
                .textFieldStyle(.plain)
                .accessibilityLabel(title).onSubmit(submit)
        }.padding(.horizontal, Space.m).frame(minHeight: 38)
    }
}

/// Why the field above cannot be accepted.
struct Complaint: View {
    let text: String

    var body: some View {
        Label(text, systemImage: "exclamationmark.triangle").role(.caption).foregroundStyle(Color.danger)
            .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, Space.m).padding(.bottom, Space.s)
    }
}

/// The name of a value and a system control next to it, which VoiceOver reads with the same name.
struct ValueRow<Control: View>: View {
    let title: String
    @ViewBuilder let control: Control

    var body: some View {
        HStack {
            FieldName(title: title)
            control
            Spacer(minLength: 0)
        }.padding(.horizontal, Space.m).frame(minHeight: 38)
    }
}

extension Observable where Self: AnyObject {
    /// What $ gives for a value of the view itself. It is read at once, so that the view follows it.
    @MainActor func bind<Value>(_ path: ReferenceWritableKeyPath<Self, Value>) -> Binding<Value> {
        _ = self[keyPath: path]
        // Binding takes sendable closures, but SwiftUI calls them on the main actor, where the target lives.
        nonisolated(unsafe) let target = self
        nonisolated(unsafe) let keyPath = path
        return Binding(get: { target[keyPath: keyPath] }, set: { target[keyPath: keyPath] = $0 })
    }
}

extension Binding {
    /// Lists and pickers may report a choice in the middle of a window update, where nothing may be published.
    @MainActor static func choice(_ get: @escaping @MainActor () -> Value, _ set: @escaping @MainActor (Value) -> Void) -> Binding {
        _ = get()  // the view follows it
        return Binding(
            get: get,
            set: { value in
                nonisolated(unsafe) let next = value  // it only goes from the main actor to the main actor
                DispatchQueue.main.async { set(next) }
            })
    }
}

/// SwiftUI disables a control in the middle of its own update. A focused control then asks the window
/// for the next field, SwiftUI has to answer from the unfinished update and never returns. So it waits.
@MainActor private final class Patience {
    private var held = false, wanted = true

    func want(_ value: Bool, _ control: NSControl, set: @escaping @MainActor (Bool) -> Void) {
        wanted = value
        DispatchQueue.main.async { [weak self, weak control] in
            if let self, let control { self.apply(control, set) }
        }
    }

    /// A command disables the control for a moment. The keyboard returns unless it has gone elsewhere.
    private func apply(_ control: NSControl, _ set: (Bool) -> Void) {
        guard control.isEnabled != wanted else { return }
        if !wanted, control.window?.firstResponder === control {
            held = true
            control.window?.makeFirstResponder(nil)  // or AppKit hands it to the sidebar, where arrows change the place
        }
        set(wanted)
        guard wanted, held else { return }
        held = false
        if let window = control.window, window.firstResponder === window { window.makeFirstResponder(control) }
    }
}

/// A system pop-up button that Tab always reaches. Arrows open the list and never change the value by themselves.
struct PopUp: NSViewRepresentable {
    let label: String
    let titles: [String]
    /// In front of the titles, as far as there are any.
    var signs = [NSImage?]()
    let selected: Int?
    let choose: (Int) -> Void

    final class Button: NSPopUpButton {
        private let patience = Patience()

        override var isEnabled: Bool {
            get { super.isEnabled }
            set { patience.want(newValue, self) { [weak self] in self?.enable($0) } }
        }
        private func enable(_ value: Bool) { super.isEnabled = value }
        override var acceptsFirstResponder: Bool { isEnabled }
        override var canBecomeKeyView: Bool { isEnabled && !isHiddenOrHasHiddenAncestor }
    }

    @MainActor final class Coordinator: NSObject {
        var parent: PopUp
        init(_ parent: PopUp) { self.parent = parent }

        @objc func chosen(_ sender: NSPopUpButton) {
            let index = sender.indexOfSelectedItem
            parent.show(in: sender)  // the value changes when the core has confirmed it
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
            for title in titles { button.menu?.addItem(withTitle: title, action: nil, keyEquivalent: "") }  // twins stay apart
        }
        for (index, item) in button.itemArray.enumerated() {
            let sign = signs.indices.contains(index) ? signs[index] : nil
            if item.image !== sign { item.image = sign }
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
    /// As wide as the column, with equal parts.
    var wide = false
    let choose: (Int) -> Void

    final class Control: NSSegmentedControl {
        private let patience = Patience()

        override var isEnabled: Bool {
            get { super.isEnabled }
            set { patience.want(newValue, self) { [weak self] in self?.enable($0) } }
        }
        private func enable(_ value: Bool) { super.isEnabled = value }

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

    @MainActor final class Coordinator: NSObject {
        var parent: Segments
        init(_ parent: Segments) { self.parent = parent }
        @objc func chosen(_ sender: NSSegmentedControl) { parent.choose(sender.selectedSegment) }
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeNSView(context: Context) -> Control {
        let control = Control(
            labels: titles, trackingMode: .selectOne, target: context.coordinator,
            action: #selector(Coordinator.chosen))
        control.setAccessibilityLabel(label)
        if wide { control.segmentDistribution = .fillEqually }
        return control
    }

    func updateNSView(_ control: Control, context: Context) {
        context.coordinator.parent = self
        if control.segmentCount != titles.count || zip(0..<titles.count, titles).contains(where: { control.label(forSegment: $0) != $1 }) {
            control.segmentCount = titles.count
            for (index, title) in titles.enumerated() { control.setLabel(title, forSegment: index) }
        }
        if control.accessibilityLabel() != label { control.setAccessibilityLabel(label) }
        let distribution: NSSegmentedControl.Distribution = wide ? .fillEqually : .fit
        if control.segmentDistribution != distribution { control.segmentDistribution = distribution }
        control.selectedSegment = selected ?? -1
    }

    func sizeThatFits(_ proposal: ProposedViewSize, nsView: Control, context: Context) -> CGSize? {
        let size = nsView.intrinsicContentSize
        return CGSize(width: wide ? max(size.width, proposal.width ?? 0) : size.width, height: size.height)
    }
}

#Preview("Form Rows") {
    VStack(spacing: 0) {
        TextRow(title: "Title", text: .constant("Plant cedar"), submit: {})
        Divider()
        ValueRow(title: "Status") {
            Text("In progress").foregroundStyle(.secondary)
        }
        Complaint(text: "Filename is already taken.")
    }
    .grouped()
    .padding(Space.l)
    .frame(width: 360)
}
