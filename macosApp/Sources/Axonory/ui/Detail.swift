import SwiftUI
import VaultCore

/// The work area: a card, the text of a file or a hint what to choose.
struct Detail: View {
    let editor: Editor
    var column: FocusState<Column?>.Binding

    var body: some View {
        let _ = editor.writer.refusals
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .disabled(!editor.writer.open)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if !status.isEmpty {
                    VStack(alignment: .leading, spacing: 0) {
                        Divider()
                        HStack(alignment: .firstTextBaseline, spacing: Space.xs) {
                            if editor.writer.succeeded, status == editor.writer.message {
                                Image(systemName: Tone.done.symbol).accessibilityHidden(true)
                            }
                            Text(status).textSelection(.enabled)
                        }.role(.caption).foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, Space.xl).padding(.vertical, Space.s)
                    }.background(.bar)
                }
            }
            .accessibilityElement(children: .contain).accessibilityLabel(localized("Workspace"))
            .toolbar {
                if editor.session.depth > 0 {
                    ToolbarItem(placement: .navigation) {
                        Button("Back to Link", systemImage: "chevron.backward", action: editor.navigator.back)
                            .help("Back to the text with the link").disabled(editor.held)
                    }
                }
                ToolbarItem { Spacer() }
                if editor.session.working, editor.session.place?.route != .trash, editor.session.place?.opensText != true,
                    case .card = editor.session.place?.pick, editor.session.board != nil || editor.writer.doc != nil
                {
                    ToolbarItem {
                        Picker(
                            "View",
                            selection: .choice(
                                { editor.session.place?.source == true },
                                { editor.navigator.flip(to: $0) })
                        ) {
                            let triage = editor.session.place?.route == .inbox
                            Text(triage ? localized("Triage") : localized("Reading")).tag(false)
                            Text(triage ? localized("Source") : localized("Editing")).tag(true)
                        }.pickerStyle(.segmented).disabled(!editor.navigator.flips)
                    }
                }
                if editor.notes.pageable {
                    ToolbarItem {
                        Picker("View", selection: .choice({ editor.notes.page == nil }, { editor.notes.read(!$0) })) {
                            Text("Reading").tag(false)
                            Text("Editing").tag(true)
                        }.pickerStyle(.segmented).disabled(editor.notes.page == nil && !editor.notes.readable)
                    }
                }
                if let doc = editor.writer.doc {
                    ToolbarItem(placement: .primaryAction) {
                        Button("Save", action: editor.notes.save).disabled(!editor.writer.canSave)
                    }
                    if editor.session.working {
                        ToolbarItem(placement: .primaryAction) {
                            Menu("Actions", systemImage: "ellipsis") {
                                Group {
                                    Button(
                                        editor.notes.wholeTitle(doc.source),
                                        action: editor.notes.toggleSource)
                                    Button("Rename or Move…") { editor.forms.move() }
                                    if let id = doc.version?.noteId, !editor.session.showsFiles {
                                        Button("Show in Files") { editor.navigator.reveal(id) }
                                    }
                                }.disabled(!editor.session.settledNote)
                                Divider()
                                Button("Discard Changes…") { editor.notes.discarding = true }.disabled(editor.writer.clean || doc.conflict)
                                Button("Delete…") { editor.askDeletion(of: doc.version) }.disabled(!editor.session.settledNote)
                                if editor.projects.card != nil { PathItem(path: doc.id.path) }
                            }.menuIndicator(.hidden).disabled(editor.held)
                        }
                    }
                } else if editor.projects.card != nil, let note = editor.projects.task {
                    ToolbarItem(placement: .primaryAction) {
                        Menu("Actions", systemImage: "ellipsis") {
                            Button("Show in Files") { editor.navigator.reveal(note.version.noteId) }
                            Button("Delete…") { editor.askDeletion(of: note.version) }.disabled(editor.projects.locks(note))
                            PathItem(path: note.path)
                        }.menuIndicator(.hidden).disabled(editor.held)
                    }
                }
            }
    }

    private var status: String {
        if editor.writer.slow, !editor.writer.saving { return localized("Please wait…") }
        if !editor.writer.message.isEmpty { return editor.writer.message }
        return editor.writer.doc == nil && editor.session.vault == Place.demo
            ? localized("Demo mode. To work with tasks, create a sample vault or import a folder.") : ""
    }

    @ViewBuilder private var content: some View {
        if let card = editor.projects.card {
            TaskCard(id: card, editor: editor, column: column).id([card, "\(editor.session.depth)"])
        } else if let doc = editor.writer.doc {
            NoteView(editor: editor, doc: doc, column: column)
        } else if editor.session.place?.route == .trash, case .card(let id) = editor.session.place?.pick {
            if let item = editor.session.trash?.first(where: { $0.version.noteId == id }) {
                TrashCard(item: item, trash: editor.trash, held: editor.held).id(id)
            }
        } else if case .card(let id) = editor.session.place?.pick, editor.session.board != nil {
            if let row = editor.session.lists.inbox.first(where: { $0.expected.noteId == id }) {
                ReviewCard(row: row, editor: editor, column: column).id(id)
            }
        } else if editor.session.vault == Place.demo, editor.session.files.isEmpty == false {
            ContentUnavailableView {
                Label("Select a note", systemImage: "doc.text")
            } actions: {
                Button("Create Sample Tasks") { editor.vaults.select(.sample) }
            }
        } else {
            switch editor.session.place?.route {
            case .inbox where !editor.session.lists.inbox.isEmpty:
                ContentUnavailableView("Select an entry", systemImage: "tray")
            case .project where (editor.session.backlog?.rows.count ?? 0) > 0:
                ContentUnavailableView("Select a task", systemImage: "checkmark.circle")
            case .notes, .loose: ContentUnavailableView("Select a note", systemImage: "doc.text")
            case .trash where editor.session.trash?.isEmpty == false:
                ContentUnavailableView("Select an entry", systemImage: "trash")
            case .folder where editor.session.files.contains(where: { !$0.directory }):
                ContentUnavailableView("Select a note", systemImage: "doc.text")
            default: Color.clear
            }
        }
    }
}

/// Where the file of a card lies. The card itself does not show it.
private struct PathItem: View {
    let path: String

    var body: some View {
        Divider()
        Text(verbatim: path)
    }
}
