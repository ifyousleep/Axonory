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

    private var project: Version? { editor.place?.project.flatMap { editor.description(Exact($0)) } }

    private func show(section: Int) {
        editor.open(section: section)
        showWindow()
    }

    var body: some Commands {
        CommandGroup(replacing: .newItem) {
            Button("Новая мысль") { editor.composing = true }
                .keyboardShortcut("n").disabled(!editor.working || editor.asking)
            Creation(editor: editor, shortcuts: true).disabled(!editor.working || editor.busy || editor.asking)
            Divider()
            Menu("Хранилище") { Vaults(editor: editor) }.disabled(editor.asking)
            VaultCommands(editor: editor, shortcuts: true).disabled(editor.busy || editor.asking)
            Button("Экспортировать в пустую папку…") { editor.choose(export: true) }
                .disabled(!editor.working || !editor.clean || editor.busy)
            VaultRemoval(editor: editor).disabled(editor.asking)
        }
        CommandGroup(before: .saveItem) {
            Button("Сохранить", action: editor.save).keyboardShortcut("s")
                .disabled(!editor.canSave || editor.typing)
            Button("Перенести…") { editor.move() }.disabled(!editor.settledNote || editor.typing || editor.asking)
            Divider()
            // The list takes the Delete key. In a text it belongs to the letters.
            Button("Удалить…") { editor.askDelete(editor.deletable) }
                .disabled(editor.deletable == nil || editor.typing || editor.asking)
            Button("Удалить проект…") { editor.askDelete(project) }.disabled(project == nil || editor.busy || editor.asking)
        }
        CommandGroup(after: .textEditing) {
            Group {
                Button("Найти в заметке") { PlainText.find(.showFindInterface) }.keyboardShortcut("f")
                Button("Найти далее") { PlainText.find(.nextMatch) }.keyboardShortcut("g")
                Button("Найти ранее") { PlainText.find(.previousMatch) }.keyboardShortcut("g", modifiers: [.command, .shift])
            }.disabled(editor.doc == nil || editor.typing || editor.asking)
        }
        CommandGroup(before: .sidebar) {
            Button("Inbox") { show(section: 1) }.keyboardShortcut("1").disabled(!editor.working || editor.asking)
            Button("Проекты") { show(section: 2) }.keyboardShortcut("2")
                .disabled(editor.board?.projects.isEmpty != false || editor.asking)
            Button("Заметки") { show(section: 3) }.keyboardShortcut("3").disabled(editor.store == nil || editor.asking)
            Button("Корзина") {
                editor.go(.trash, focus: .list)
                showWindow()
            }.disabled(!editor.working || editor.asking)
            Divider()
            Button(editor.place?.source != true ? "Показать исходник" : editor.place?.route == .inbox ? "Показать разбор" : "Показать карточку",
                   action: editor.flip)
                .keyboardShortcut("u", modifiers: [.command, .option]).disabled(!editor.flips || editor.typing || editor.asking)
            Button(editor.doc?.source == true ? "Скрыть YAML" : "Править YAML", action: editor.toggleSource)
                .keyboardShortcut("y", modifiers: [.command, .option]).disabled(!editor.settledNote || editor.typing || editor.asking)
            Button("Перечитать", action: editor.reload).keyboardShortcut("r").disabled(editor.store == nil)
            Divider()
            Button("Увеличить текст") { size = min(size + 1, TextSize.range.upperBound) }.keyboardShortcut("+")
                .disabled(size >= TextSize.range.upperBound)
            Button("Уменьшить текст") { size = max(size - 1, TextSize.range.lowerBound) }.keyboardShortcut("-")
                .disabled(size <= TextSize.range.lowerBound)
            Button("Обычный размер") { size = TextSize.normal }.keyboardShortcut("0").disabled(size == TextSize.normal)
            Divider()
        }
        SidebarCommands()
        CommandMenu("Запись") { ReviewMenu(editor: editor).disabled(editor.typing || editor.asking) }
        CommandMenu("Задача") { TaskMenu(editor: editor).disabled(editor.typing || editor.asking) }
    }
}
