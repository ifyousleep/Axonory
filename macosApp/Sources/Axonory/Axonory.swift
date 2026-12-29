import SwiftUI
import VaultCore

@main
struct Axonory: App {
    @NSApplicationDelegateAdaptor private var delegate: AppDelegate
    static let window = "vault"

    var body: some Scene {
        Window("Axonory", id: Self.window) {
            Shell(editor: delegate.editor)
        }
        .defaultSize(width: 1180, height: 740)
        .windowResizability(.contentMinSize)
        .commands { Menus(editor: delegate.editor) }
    }
}

/// Every button in the window has the same command here.
/// The items are views of their own, because only a view follows the values that it reads.
private struct Menus: Commands {
    let editor: Editor

    var body: some Commands {
        CommandGroup(replacing: .newItem) { NewItems(editor: editor) }
        CommandGroup(before: .saveItem) { FileItems(editor: editor) }
        CommandGroup(after: .textEditing) { FindItems(editor: editor) }
        CommandGroup(before: .sidebar) { ViewItems(editor: editor) }
        SidebarCommands()
        CommandMenu("Format") { FormatItems(editor: editor) }
        CommandMenu("Entry") { Waiting(editor: editor) { ReviewMenu(editor: editor) } }
        CommandMenu("Task") { Waiting(editor: editor) { TaskMenu(editor: editor) } }
    }
}

extension Editor {
    /// The keyboard is in the capture panel or in a question, so the commands for what lies behind must wait.
    fileprivate var covered: Bool { inbox.typing || asking }
}

/// Commands for the row behind the capture panel or a question.
private struct Waiting<Items: View>: View {
    let editor: Editor
    @ViewBuilder let items: Items

    var body: some View { items.disabled(editor.covered) }
}

private struct NewItems: View {
    let editor: Editor

    var body: some View {
        Button("New Thought") { editor.inbox.composing = true }
            .keyboardShortcut("n").disabled(!editor.session.working || editor.asking)
        Creation(editor: editor, shortcuts: true).disabled(!editor.session.working || editor.busy || editor.covered)
        Divider()
        Menu("Vault") { Vaults(editor: editor) }.disabled(editor.covered)
        VaultCommands(editor: editor, shortcuts: true).disabled(editor.busy || editor.covered)
        Button("Export to Empty Folder…") { editor.vaults.choose(export: true) }
            .disabled(!editor.session.working || !editor.writer.clean || editor.busy || editor.covered)
        VaultRemoval(vaults: editor.vaults).disabled(editor.covered)
    }
}

private struct FileItems: View {
    let editor: Editor

    private var project: Version? { editor.session.place?.project.flatMap { editor.projects.description(Exact($0)) } }

    /// The open note or the selected row of notes.
    private var file: KnowledgeNote? {
        guard editor.session.showsFiles || editor.session.place?.opensText == true else { return nil }
        return (editor.writer.doc?.version?.noteId).flatMap { editor.session.board?.note(id: $0) }
    }

    var body: some View {
        Button("Save", action: editor.notes.save).keyboardShortcut("s")
            .disabled(!editor.writer.canSave || editor.inbox.typing)
        Button("Rename or Move…") { editor.forms.move() }.disabled(!editor.session.settledNote || editor.covered)
        NoteItems(note: file, editor: editor, shortcut: editor.session.place?.opensText == true).disabled(editor.covered)
        Divider()
        // The list takes the Delete key. In a text it belongs to the letters.
        Button("Delete…") { editor.trash.ask(editor.deletable) }
            .disabled(editor.deletable == nil || editor.covered)
        Button("Delete Project…") { editor.trash.ask(project) }.disabled(project == nil || editor.busy || editor.covered)
    }
}

private struct FindItems: View {
    let editor: Editor

    var body: some View {
        Button("Search Vault…") { editor.search.toggle() }
            .keyboardShortcut("k")
            .disabled(editor.session.store == nil || editor.inbox.typing || (editor.asking && !editor.search.isOpen))
        Divider()
        Group {
            Button("Find in Note") { PlainText.find(.showFindInterface) }.keyboardShortcut("f")
            Button("Find Next") { PlainText.find(.nextMatch) }.keyboardShortcut("g")
            Button("Find Previous") { PlainText.find(.previousMatch) }.keyboardShortcut("g", modifiers: [.command, .shift])
        }.disabled(editor.writer.doc == nil && editor.projects.card == nil || editor.covered)
    }
}

/// They work on the source, so a page has none.
private struct FormatItems: View {
    let editor: Editor

    var body: some View {
        Group {
            Button("Bold") { PlainText.toggle(.strong) }.keyboardShortcut("b")
            Button("Italic") { PlainText.toggle(.emphasis) }.keyboardShortcut("i")
            Button("Checklist Item") { PlainText.check() }.keyboardShortcut("l")
        }.disabled(editor.writer.doc == nil || editor.notes.page != nil || !editor.writer.idle || editor.covered)
    }
}

private struct ViewItems: View {
    let editor: Editor
    @AppStorage("textSize") private var size = TextSize.normal

    private func show(_ tab: (Exact) -> Route) {
        if let name = editor.session.place?.project { editor.navigator.go(tab(Exact(name)), focus: .list) }
    }

    private func show(section: Int) {
        editor.navigator.open(section: section)
        showWindow()
    }

    private var triage: Bool { editor.session.place?.source == true && editor.session.place?.route == .inbox }

    var body: some View {
        Button("Inbox") { show(section: 1) }.keyboardShortcut("1").disabled(!editor.session.working || editor.asking)
        Button("Projects") { show(section: 2) }.keyboardShortcut("2")
            .disabled(editor.session.lists.projects.isEmpty && editor.session.lists.loose.isEmpty || editor.asking)
        Group {
            Button("Project Backlog") { show { .project($0) } }.keyboardShortcut("1", modifiers: [.command, .option])
            Button("Project Notes") { show { .notes($0) } }.keyboardShortcut("2", modifiers: [.command, .option])
        }.disabled(editor.session.place?.project == nil || editor.covered)
        Button("Files") { show(section: 3) }.keyboardShortcut("3").disabled(editor.session.store == nil || editor.asking)
        Button("Trash") {
            editor.navigator.go(.trash, focus: .list)
            showWindow()
        }.disabled(!editor.session.working || editor.asking)
        Divider()
        Button("Back to Link", action: editor.navigator.back).keyboardShortcut("[")
            .disabled(editor.session.depth == 0 || editor.busy || editor.covered)
        Button(triage ? localized("Show Triage") : localized("Show Source"), action: editor.navigator.flip)
            .keyboardShortcut("u", modifiers: [.command, .option])
            .disabled(!editor.navigator.flips || editor.projects.card != nil || editor.covered)
        if editor.projects.card != nil {
            Button(
                editor.session.place?.source == true ? localized("Read Description") : localized("Edit Description"),
                action: editor.navigator.flip
            )
            .keyboardShortcut("e").disabled(!editor.navigator.flips || editor.covered)
        } else {
            Button(editor.notes.page == nil ? localized("Read Note") : localized("Edit Note")) {
                editor.notes.read(editor.notes.page == nil)
            }
            .keyboardShortcut("e").disabled(editor.notes.page == nil && !editor.notes.readable || editor.covered)
        }
        Button(editor.notes.wholeTitle(editor.writer.doc?.source == true), action: editor.notes.toggleSource)
            .keyboardShortcut("y", modifiers: [.command, .option]).disabled(!editor.session.settledNote || editor.covered)
        Button("Reload", action: editor.navigator.reload).keyboardShortcut("r").disabled(editor.session.store == nil || editor.covered)
        Divider()
        Button("Larger Text") { size = TextSize.larger(size) }.keyboardShortcut("+")
            .disabled(size >= TextSize.range.upperBound)
        Button("Smaller Text") { size = max(size - 1, TextSize.range.lowerBound) }.keyboardShortcut("-")
            .disabled(size <= TextSize.range.lowerBound)
        Button("Default Size") { size = TextSize.normal }.keyboardShortcut("0").disabled(size == TextSize.normal)
        Divider()
    }
}
