import SwiftUI
import VaultCore

/// One sheet for a new task, project, note or folder and for moving a note.
struct CreateSheet: View {
    let editor: Editor
    let shown: Form
    @State private var advanced = false
    @FocusState private var typing: Bool

    private var form: Form { editor.forms.form ?? shown }

    private func field<Value>(_ path: WritableKeyPath<Form, Value>) -> Binding<Value> {
        Binding(get: { form[keyPath: path] }, set: { editor.forms.form?[keyPath: path] = $0 })
    }

    private var heading: String {
        switch form.kind {
        case .task: localized("New Task")
        case .project: localized("New Project")
        case .note: localized("New Note")
        case .folder: localized("New Folder")
        case .move: localized("Name and Folder")
        }
    }

    /// What becomes of a file that an unconfirmed attempt has made after all.
    private var opening: String {
        if form.assign != nil { return localized("Add Note") }
        return form.entry == nil ? localized("Open It") : localized("Choose Project")
    }

    private func submit() { editor.forms.submit(form) }

    var body: some View {
        let problems = editor.forms.problems(in: form)
        let conflict = problems.file != nil || problems.title != nil || editor.forms.refused != nil
        VStack(alignment: .leading, spacing: Space.m) {
            Text(verbatim: heading).role(.section).accessibilityAddTraits(.isHeader)
            if let reason = editor.forms.refused {
                Notice(title: localized("Failed"), text: reason, tone: .danger) {
                    if let note = editor.forms.made(form) {
                        Button(opening) { editor.forms.open(note) }
                    }
                }
            }
            if !form.isMove {
                VStack(spacing: 0) {
                    TextRow(
                        title: localized("Name"), text: field(\.title),
                        prompt: form.isProject || form.isFolder || form.project != nil || form.task
                            ? localized("Required") : localized("From filename"),
                        submit: submit
                    ).focused($typing)
                    if let problem = problems.title { Complaint(text: problem) }
                    if form.isFolder {
                        Divider()
                        folder
                    } else if !form.isProject {
                        Divider()
                        if !editor.projects.receivers.isEmpty || form.project != nil { project }
                        if let problem = problems.project { Complaint(text: problem).padding(.top, form.project == nil ? 8 : 0) }
                    }
                    if form.task {
                        Divider()
                        priority
                    }
                }.grouped()
            }
            if form.isFolder {
                // The whole path is always in sight, and so is everything that will be made together with it.
                if !form.path.isEmpty {
                    Text(verbatim: localized("Full path: %@", form.path)).role(.caption).foregroundStyle(.secondary)
                        .textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
                }
                ForEach(editor.forms.hints(form), id: \.self) {
                    Text(verbatim: $0).role(.caption).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                }
            } else if form.isProject {
                DisclosureGroup("Advanced", isExpanded: $advanced) { location }
                    .onChange(of: conflict, initial: true) {
                        if conflict { advanced = true }
                    }
            } else {
                location
            }
            if form.assign != nil {
                Text("The selected note will be added to this project; its file stays in place.").role(.caption).foregroundStyle(.secondary)
            }
            if form.entry != nil {
                Text("The entry stays in Inbox. You return to its triage with this project chosen.").role(.caption)
                    .foregroundStyle(.secondary)
            }
            if form.isMove {
                Text("Only the note file is renamed; its text stays the same. Links in other files are not updated automatically.").role(
                    .caption
                ).foregroundStyle(.secondary)
            }
            HStack {
                Spacer()
                Button("Cancel", role: .cancel, action: editor.forms.cancel).keyboardShortcut(.cancelAction)
                Button(form.isMove ? localized("Apply") : localized("Create"), action: submit)
                    .keyboardShortcut(.defaultAction).disabled(!editor.forms.ready(form))
            }
        }
        .padding(Space.l).frame(width: 420)
        .disabled(editor.held)  // the answer belongs to what was sent
        .interactiveDismissDisabled(editor.forms.sending)
        .onChange(of: editor.held) { if !editor.held { typing = true } }
        .onAppear { typing = true }
    }

    private var project: some View {
        // The chosen project stays in sight even if it no longer takes tasks.
        let names = editor.projects.receivers + (form.project.map { editor.projects.receivers.contains($0) ? [] : [$0] } ?? [])
        return ValueRow(title: localized("Project")) {
            PopUp(
                label: localized("Project"),
                titles: names.map(\.text)
                    + (!form.task ? [localized("No Project")] : form.project == nil ? [localized("Select project")] : []),
                signs: names.map { Glyph.of(project: $0.text) },
                selected: form.project.map { names.firstIndex(of: $0) } ?? names.count
            ) {
                if names.indices.contains($0) {
                    editor.forms.form?.project = names[$0]
                } else if !form.task {
                    editor.forms.form?.project = nil
                }
            }
        }
    }

    private var priority: some View {
        let choices: [Priority?] = [nil] + Priority.all
        return ValueRow(title: localized("Priority")) {
            Segments(
                label: localized("Priority"), titles: choices.map { $0?.token ?? localized("None") },
                selected: choices.firstIndex(of: form.priority)
            ) { editor.forms.form?.priority = choices[$0] }
        }
    }

    private var location: some View {
        VStack(spacing: 0) {
            folder
            Divider()
            file
            if let problem = editor.forms.problems(in: form).file { Complaint(text: problem) }
        }.grouped()
    }

    private var folder: some View {
        let known = editor.forms.folders.contains(form.folder) ? editor.forms.folders : editor.forms.folders + [form.folder]
        return ValueRow(title: localized("Folder")) {
            PopUp(
                label: localized("Folder"), titles: known.map { $0.text.isEmpty ? localized("Root") : $0.text },
                selected: known.firstIndex(of: form.folder)
            ) { if known.indices.contains($0) { editor.forms.form?.folder = known[$0] } }
        }
    }

    /// Emptying the field returns to the suggested name.
    private var file: some View {
        let name = Binding(get: { form.name }, set: { editor.forms.form?.custom = !form.isMove && $0.isEmpty ? nil : $0 })
        return Group {
            if !form.isMove {
                TextRow(title: localized("Filename"), text: name, submit: submit)
            } else {
                TextRow(title: localized("Filename"), text: name, submit: submit).focused($typing)
            }
        }
    }
}
