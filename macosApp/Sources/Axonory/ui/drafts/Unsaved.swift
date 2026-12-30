import SwiftUI
import VaultCore

/// The mark of a row whose text was typed but not saved.
struct DraftMark: View {
    /// The colour of the selection leaves no room for another one.
    let chosen: Bool

    var body: some View {
        Text("Draft").role(.caption).foregroundStyle(chosen ? AnyShapeStyle(.secondary) : AnyShapeStyle(Color.attention)).fixedSize()
            .accessibilityLabel("Unsaved Changes")
    }
}

/// Why the card is locked, with every way out of it.
struct DraftNotice: View {
    let note: KnowledgeNote
    let text: String
    let editor: Editor

    var body: some View {
        Notice(title: localized("Unsaved Changes"), text: text, symbol: "pencil") {
            Button("Continue Editing", action: editor.navigator.flip).buttonStyle(.borderedProminent)
            Button("Save") { editor.drafts.save(note) }
            Button("Discard Changes…") { editor.writer.afterwards { editor.drafts.ask(note) } }
        }.disabled(editor.held)
    }
}

/// Notes with unsaved text, at hand from every section and right after the launch. The open one speaks for itself.
struct UnsavedNotes: View {
    let editor: Editor

    var body: some View {
        let open = editor.writer.doc?.version?.noteId
        let notes = editor.session.unsaved.filter { $0.version.noteId != open }
        if !notes.isEmpty {
            VStack(spacing: 0) {
                Divider()
                Group {
                    if notes.count == 1 {
                        Button {
                            editor.navigator.open(text: notes[0])
                        } label: {
                            label(notes[0].displayTitle)
                        }
                    } else {
                        Menu {
                            ForEach(notes, id: \.version.noteId) { note in
                                Button(note.displayTitle) { editor.navigator.open(text: note) }.help(note.path)
                            }
                        } label: {
                            label(localized("Notes: %d", notes.count))
                        }.menuStyle(.button).menuIndicator(.hidden)
                    }
                }
                .buttonStyle(.plain).disabled(editor.held).padding(.horizontal, Space.l).padding(.vertical, Space.s)
                .accessibilityHint("Opens the unsaved text")
            }.background(.bar)
        }
    }

    private func label(_ detail: String) -> some View {
        HStack(spacing: Space.s) {
            Image(systemName: "pencil").foregroundStyle(Color.attention).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                Text("Unsaved Changes").fontWeight(.medium)
                Text(verbatim: detail).role(.caption).foregroundStyle(.secondary).lineLimit(1).truncationMode(.tail)
            }
            Spacer(minLength: 0)
            Image(systemName: "chevron.right").font(.caption).foregroundStyle(.secondary).accessibilityHidden(true)
        }.contentShape(Rectangle())
    }
}

/// Asked before the text is lost, the same from a card and from the editor.
struct DiscardDialog: ViewModifier {
    let editor: Editor

    func body(content: Content) -> some View {
        content.alert(
            "Discard Changes?", isPresented: Binding(get: { editor.discarding != nil }, set: { if !$0 { editor.keepDraft() } }),
            presenting: editor.discarding
        ) { _ in
            Button("Discard Changes", role: .destructive, action: editor.discardDraft)
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(localized("The unsaved text of “%@” will be lost. The last saved version stays as it is.", $0))
        }
    }
}
