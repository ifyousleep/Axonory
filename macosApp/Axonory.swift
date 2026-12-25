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
        CommandMenu("Запись") { Waiting(editor: editor) { ReviewMenu(editor: editor) } }
        CommandMenu("Задача") { Waiting(editor: editor) { TaskMenu(editor: editor) } }
    }
}

private extension Editor {
    /// The keyboard is in the capture panel or in a question, so the commands for what lies behind must wait.
    var covered: Bool { inbox.typing || asking }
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
        Button("Новая мысль") { editor.inbox.composing = true }
            .keyboardShortcut("n").disabled(!editor.session.working || editor.asking)
        Creation(editor: editor, shortcuts: true).disabled(!editor.session.working || editor.busy || editor.covered)
        Divider()
        Menu("Хранилище") { Vaults(editor: editor) }.disabled(editor.covered)
        VaultCommands(editor: editor, shortcuts: true).disabled(editor.busy || editor.covered)
        Button("Экспортировать в пустую папку…") { editor.vaults.choose(export: true) }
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
        Button("Сохранить", action: editor.notes.save).keyboardShortcut("s")
            .disabled(!editor.writer.canSave || editor.inbox.typing)
        Button("Переименовать или перенести…") { editor.forms.move() }.disabled(!editor.session.settledNote || editor.covered)
        NoteItems(note: file, editor: editor, shortcut: editor.session.place?.opensText == true).disabled(editor.covered)
        Divider()
        // The list takes the Delete key. In a text it belongs to the letters.
        Button("Удалить…") { editor.trash.ask(editor.trash.deletable) }
            .disabled(editor.trash.deletable == nil || editor.covered)
        Button("Удалить проект…") { editor.trash.ask(project) }.disabled(project == nil || editor.busy || editor.covered)
    }
}

private struct FindItems: View {
    let editor: Editor

    var body: some View {
        Group {
            Button("Найти в заметке") { PlainText.find(.showFindInterface) }.keyboardShortcut("f")
            Button("Найти далее") { PlainText.find(.nextMatch) }.keyboardShortcut("g")
            Button("Найти ранее") { PlainText.find(.previousMatch) }.keyboardShortcut("g", modifiers: [.command, .shift])
        }.disabled(editor.writer.doc == nil || editor.covered)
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

    var body: some View {
        Button("Inbox") { show(section: 1) }.keyboardShortcut("1").disabled(!editor.session.working || editor.asking)
        Button("Проекты") { show(section: 2) }.keyboardShortcut("2")
            .disabled(editor.session.lists.projects.isEmpty && editor.session.lists.loose.isEmpty || editor.asking)
        Group {
            Button("Бэклог проекта") { show { .project($0) } }.keyboardShortcut("1", modifiers: [.command, .option])
            Button("Заметки проекта") { show { .notes($0) } }.keyboardShortcut("2", modifiers: [.command, .option])
        }.disabled(editor.session.place?.project == nil || editor.covered)
        Button("Файлы") { show(section: 3) }.keyboardShortcut("3").disabled(editor.session.store == nil || editor.asking)
        Button("Корзина") {
            editor.navigator.go(.trash, focus: .list)
            showWindow()
        }.disabled(!editor.session.working || editor.asking)
        Divider()
        Button(editor.session.place?.source != true ? "Показать исходник" : editor.session.place?.route == .inbox ? "Показать разбор" : "Показать карточку",
               action: editor.navigator.flip)
            .keyboardShortcut("u", modifiers: [.command, .option]).disabled(!editor.navigator.flips || editor.covered)
        Button(editor.writer.doc?.source == true ? "Скрыть свойства" : "Править свойства", action: editor.notes.toggleSource)
            .keyboardShortcut("y", modifiers: [.command, .option]).disabled(!editor.session.settledNote || editor.covered)
        Button("Перечитать", action: editor.navigator.reload).keyboardShortcut("r").disabled(editor.session.store == nil || editor.covered)
        Divider()
        Button("Увеличить текст") { size = TextSize.larger(size) }.keyboardShortcut("+")
            .disabled(size >= TextSize.range.upperBound)
        Button("Уменьшить текст") { size = max(size - 1, TextSize.range.lowerBound) }.keyboardShortcut("-")
            .disabled(size <= TextSize.range.lowerBound)
        Button("Обычный размер") { size = TextSize.normal }.keyboardShortcut("0").disabled(size == TextSize.normal)
        Divider()
    }
}
