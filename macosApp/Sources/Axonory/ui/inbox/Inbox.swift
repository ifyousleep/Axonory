import SwiftUI
import VaultCore

/// The first line speaks for the thought, the rest follows in a quieter voice.
struct ThoughtRow: View {
    let row: InboxRow
    let draft: Bool
    let chosen: Bool

    var body: some View {
        let lines = row.text.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        HStack(spacing: Space.s) {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: lines.first ?? localized("Empty")).role(.row).lineLimit(lines.count > 1 ? 1 : 2)
                if lines.count > 1 {
                    Text(verbatim: lines.dropFirst().joined(separator: " ")).role(.caption)
                        .foregroundStyle(.secondary).lineLimit(1)
                }
            }
            if draft {
                Spacer(minLength: 4)
                DraftMark(chosen: chosen)
            }
        }
        .frame(maxHeight: 34)  // two lines at most: all rows are equally high
        .padding(.vertical, Space.row).accessibilityElement(children: .combine)
    }
}

/// Turns one thought into a task or a note of a project.
struct ReviewCard: View {
    let row: InboxRow
    let editor: Editor
    var column: FocusState<Column?>.Binding

    /// The file name follows the title, so its field waits until somebody asks for it.
    @State private var naming = false

    private var id: String { row.expected.noteId }
    private var unsaved: Bool { editor.drafted.contains(id) }
    private var review: Binding<Review> {
        Binding(get: { editor.inbox.review(id) }, set: { editor.inbox.reviews[id] = $0 })
    }
    private let kinds = [Classification.task, .note]
    private let priorities: [Priority?] = [nil] + Priority.all

    var body: some View {
        let task = review.wrappedValue.kind == .task
        ScrollView {
            VStack(alignment: .leading, spacing: Space.l) {
                if let trouble = editor.session.trouble, trouble.id == id {
                    Notice(title: localized("Entry Not Triaged"), text: trouble.text, tone: .danger) {
                        Button("Open Source", action: editor.navigator.flip)
                    }
                }
                if unsaved, let note = editor.session.board?.note(id: id) {
                    DraftNotice(note: note, text: localized("Save or discard them to triage this entry."), editor: editor)
                }
                VStack(alignment: .leading, spacing: Space.s) {
                    Text(verbatim: row.text).role(.reading).textSelection(.enabled)
                    HStack(spacing: Space.m) {
                        Text(verbatim: row.expected.address.path).role(.path).foregroundStyle(.secondary)
                            .lineLimit(1).truncationMode(.middle).textSelection(.enabled)
                        Spacer(minLength: 0)
                        Button("Show in Files") { editor.navigator.reveal(id) }.controlSize(.small).fixedSize()
                    }
                }
                if editor.projects.receivers.isEmpty {
                    Text("No projects with descriptions. Create a project to triage this entry.").foregroundStyle(.secondary)
                    Button("New Project…", action: createProject).buttonStyle(.borderedProminent).disabled(editor.held)
                } else {
                    form(task)
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: Space.m) {
                            hint
                            Spacer(minLength: 12)
                            button(task)
                        }
                        VStack(alignment: .leading, spacing: Space.m) {
                            hint
                            button(task)
                        }
                    }
                }
            }
            .padding(Space.xl).frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var hint: some View {
        Text("The entry will leave Inbox. Its text will be preserved.").role(.caption).foregroundStyle(.secondary)
    }

    private func createProject() { editor.forms.proposeProject(for: id) }

    /// The next entry comes right under the pointer with its title filled in. The second half of a double click
    /// and a key that is still held belong to the entry before it. VoiceOver and Voice Control press without an event,
    /// and the last one may be an old double click.
    private func submit() {
        let event = NSApp?.currentEvent
        let echo =
            switch event?.type {
            case .leftMouseDown?, .leftMouseUp?: event!.clickCount > 1
            case .keyDown?: event!.isARepeat
            default: false
            }
        let fresh = ProcessInfo.processInfo.systemUptime - (event?.timestamp ?? 0) < 2
        if !unsaved, !(echo && fresh) { editor.inbox.triage(id) }
    }

    private func button(_ task: Bool) -> some View {
        Button(task ? localized("Create Task") : localized("Create Note")) { submit() }
            .buttonStyle(.borderedProminent).disabled(editor.held || unsaved || editor.inbox.command(for: id) == nil)
    }

    private func form(_ task: Bool) -> some View {
        VStack(spacing: 0) {
            ChoiceRow(title: localized("Turn into"), values: kinds, value: review.kind, submit: submit) {
                Picker("Turn into", selection: review.kind) {
                    Text("Task").tag(Classification.task)
                    Text("Note").tag(Classification.note)
                }.pickerStyle(.segmented)
            }
            Divider()
            project
            Divider()
            TextRow(title: localized("Title"), text: review.title, submit: submit).focused(column, equals: .detail)
            Divider()
            filename
            if task {
                Divider()
                ChoiceRow(title: localized("Priority"), values: priorities, value: review.priority, submit: submit) {
                    Picker("Priority", selection: review.priority) {
                        // Without a choice an entry keeps the priority that it has.
                        if row.keepsPriority {
                            Text(verbatim: "—").accessibilityLabel("Unchanged").tag(Priority?.none)
                        } else {
                            Text("None").accessibilityLabel("No Priority").tag(Priority?.none)
                        }
                        ForEach(Priority.all, id: \.token) { Text($0.token).tag(Priority?.some($0)) }
                    }.pickerStyle(.segmented)
                }
            }
        }
        .grouped()
    }

    private var project: some View {
        let known = editor.projects.receivers
        let chosen = review.wrappedValue.project
        let titles = known.map(\.text) + (chosen == nil ? [localized("Select project")] : []) + [localized("New Project…")]
        return ValueRow(title: localized("Project")) {
            PopUp(
                label: localized("Project"), titles: titles, signs: known.map { Glyph.of(project: $0.text) },
                selected: chosen.flatMap(known.firstIndex) ?? known.count
            ) {
                if known.indices.contains($0) {
                    review.wrappedValue.project = known[$0]
                } else if $0 == titles.count - 1 {
                    createProject()
                }
            }.disabled(editor.held)
        }
    }

    @ViewBuilder private var filename: some View {
        let problem = editor.inbox.nameProblem(for: row)
        if naming || problem != nil || review.wrappedValue.name != nil {
            // Emptying the field returns to the suggested name.
            TextRow(
                title: localized("Filename"),
                text: Binding(
                    get: { editor.inbox.name(for: row) },
                    set: {
                        naming = true  // an emptied field stays
                        review.wrappedValue.name = $0.isEmpty ? nil : $0
                    }), prompt: localized("From title"), submit: submit)
            if let problem { Complaint(text: problem) }
        } else {
            ValueRow(title: localized("Filename")) {
                let name = editor.inbox.name(for: row)
                Text(verbatim: name.isEmpty ? localized("From title") : name).foregroundStyle(.secondary).lineLimit(1).truncationMode(
                    .middle)
                Button("Change") { naming = true }.controlSize(.small).fixedSize().accessibilityLabel("Change Filename")
            }
        }
    }
}

/// The same choices in the menu bar.
struct ReviewMenu: View {
    let editor: Editor

    private var id: String? {
        guard editor.session.place?.route == .inbox, editor.session.board != nil, case .card(let id) = editor.session.place?.pick else {
            return nil
        }
        return id
    }

    private var keeps: Bool {
        editor.session.lists.inbox.first { $0.expected.noteId == id }?.keepsPriority == true
    }

    /// The task menu uses the same keys, so only one of the two menus may hold them.
    private func key(_ key: KeyEquivalent, _ modifiers: EventModifiers) -> KeyboardShortcut? {
        id == nil ? nil : KeyboardShortcut(key, modifiers: modifiers)
    }

    private func item<Value: Equatable>(
        _ title: String, _ field: WritableKeyPath<Review, Value>, _ value: Value, sign: NSImage? = nil
    ) -> some View {
        let chosen = id.map { editor.inbox.review($0)[keyPath: field] == value } ?? false
        return Toggle(
            isOn: Binding(
                get: { chosen },
                set: { _ in
                    guard let id else { return }
                    var review = editor.inbox.review(id)
                    review[keyPath: field] = value
                    editor.inbox.reviews[id] = review
                })
        ) {
            if let sign { Choice(title: title, sign: sign) } else { Text(verbatim: title) }
        }
    }

    var body: some View {
        Group {
            item(localized("Task"), \.kind, .task)
            item(localized("Note"), \.kind, .note)
            Divider()
            Menu("Project") {
                ForEach(editor.projects.receivers, id: \.self) { item($0.text, \.project, $0, sign: Glyph.of(project: $0.text)) }
                Divider()
                Button("New Project…") { if let id { editor.forms.proposeProject(for: id) } }.disabled(editor.held)
            }
            Menu("Priority") {
                // Without a choice an entry keeps the priority that it has.
                item(keeps ? localized("Unchanged") : localized("No Priority"), \.priority, nil)
                ForEach(Priority.all, id: \.token) { priority in
                    item(priority.caption, \.priority, priority, sign: Glyph.of(priority))
                        .keyboardShortcut(key(KeyEquivalent(priority.token.last!), [.command, .control]))
                }
            }.disabled(id.map { editor.inbox.review($0).kind == .note } ?? true)
            Divider()
        }.disabled(id == nil)
        Button("Triage") { if let id { editor.inbox.triage(id) } }
            .disabled(
                editor.held || editor.writer.locked || id.map(editor.drafted.contains) == true || id.flatMap(editor.inbox.command) == nil)
        Button("Show in Files") { if let id { editor.navigator.reveal(id) } }
            .keyboardShortcut(key("j", [.command, .shift])).disabled(id == nil)
    }
}
