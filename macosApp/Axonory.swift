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
private struct Menus: Commands {
    @ObservedObject var editor: Editor
    @AppStorage("textSize") private var size = TextSize.normal

    private var project: Version? { editor.session.place?.project.flatMap { editor.projects.description(Exact($0)) } }

    /// The open note or the selected row of notes.
    private var file: KnowledgeNote? {
        guard editor.session.showsFiles || editor.session.place?.opensText == true else { return nil }
        return (editor.writer.doc?.version?.noteId).flatMap { editor.session.board?.note(id: $0) }
    }

    private func show(_ tab: (Exact) -> Route) {
        if let name = editor.session.place?.project { editor.navigator.go(tab(Exact(name)), focus: .list) }
    }

    private func show(section: Int) {
        editor.navigator.open(section: section)
        showWindow()
    }

    var body: some Commands {
        CommandGroup(replacing: .newItem) {
            Button("Новая мысль") { editor.inbox.composing = true }
                .keyboardShortcut("n").disabled(!editor.session.working || editor.asking)
            Creation(editor: editor, shortcuts: true).disabled(!editor.session.working || editor.busy || editor.asking)
            Divider()
            Menu("Хранилище") { Vaults(editor: editor) }.disabled(editor.asking)
            VaultCommands(editor: editor, shortcuts: true).disabled(editor.busy || editor.asking)
            Button("Экспортировать в пустую папку…") { editor.vaults.choose(export: true) }
                .disabled(!editor.session.working || !editor.writer.clean || editor.busy)
            VaultRemoval(editor: editor).disabled(editor.asking)
        }
        CommandGroup(before: .saveItem) {
            Button("Сохранить", action: editor.notes.save).keyboardShortcut("s")
                .disabled(!editor.writer.canSave || editor.inbox.typing)
            Button("Переименовать или перенести…") { editor.forms.move() }.disabled(!editor.session.settledNote || editor.inbox.typing || editor.asking)
            NoteItems(note: file, editor: editor, shortcut: editor.session.place?.opensText == true).disabled(editor.inbox.typing || editor.asking)
            Divider()
            // The list takes the Delete key. In a text it belongs to the letters.
            Button("Удалить…") { editor.trash.ask(editor.trash.deletable) }
                .disabled(editor.trash.deletable == nil || editor.inbox.typing || editor.asking)
            Button("Удалить проект…") { editor.trash.ask(project) }.disabled(project == nil || editor.busy || editor.asking)
        }
        CommandGroup(after: .textEditing) {
            Group {
                Button("Найти в заметке") { PlainText.find(.showFindInterface) }.keyboardShortcut("f")
                Button("Найти далее") { PlainText.find(.nextMatch) }.keyboardShortcut("g")
                Button("Найти ранее") { PlainText.find(.previousMatch) }.keyboardShortcut("g", modifiers: [.command, .shift])
            }.disabled(editor.writer.doc == nil || editor.inbox.typing || editor.asking)
        }
        CommandGroup(before: .sidebar) {
            Button("Inbox") { show(section: 1) }.keyboardShortcut("1").disabled(!editor.session.working || editor.asking)
            Button("Проекты") { show(section: 2) }.keyboardShortcut("2")
                .disabled(editor.session.board?.projects.isEmpty != false || editor.asking)
            Group {
                Button("Бэклог проекта") { show { .project($0) } }.keyboardShortcut("1", modifiers: [.command, .option])
                Button("Заметки проекта") { show { .notes($0) } }.keyboardShortcut("2", modifiers: [.command, .option])
            }.disabled(editor.session.place?.project == nil || editor.asking)
            Button("Файлы") { show(section: 3) }.keyboardShortcut("3").disabled(editor.session.store == nil || editor.asking)
            Button("Корзина") {
                editor.navigator.go(.trash, focus: .list)
                showWindow()
            }.disabled(!editor.session.working || editor.asking)
            Divider()
            Button(editor.session.place?.source != true ? "Показать исходник" : editor.session.place?.route == .inbox ? "Показать разбор" : "Показать карточку",
                   action: editor.navigator.flip)
                .keyboardShortcut("u", modifiers: [.command, .option]).disabled(!editor.navigator.flips || editor.inbox.typing || editor.asking)
            Button(editor.writer.doc?.source == true ? "Скрыть YAML" : "Править YAML", action: editor.notes.toggleSource)
                .keyboardShortcut("y", modifiers: [.command, .option]).disabled(!editor.session.settledNote || editor.inbox.typing || editor.asking)
            Button("Перечитать", action: editor.navigator.reload).keyboardShortcut("r").disabled(editor.session.store == nil)
            Divider()
            Button("Увеличить текст") { size = min(size + 1, TextSize.range.upperBound) }.keyboardShortcut("+")
                .disabled(size >= TextSize.range.upperBound)
            Button("Уменьшить текст") { size = max(size - 1, TextSize.range.lowerBound) }.keyboardShortcut("-")
                .disabled(size <= TextSize.range.lowerBound)
            Button("Обычный размер") { size = TextSize.normal }.keyboardShortcut("0").disabled(size == TextSize.normal)
            Divider()
        }
        SidebarCommands()
        CommandMenu("Запись") { ReviewMenu(editor: editor).disabled(editor.inbox.typing || editor.asking) }
        CommandMenu("Задача") { TaskMenu(editor: editor).disabled(editor.inbox.typing || editor.asking) }
    }
}
