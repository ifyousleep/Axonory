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

    private func show(section: Int) {
        editor.open(section: section)
        showWindow()
    }

    var body: some Commands {
        CommandGroup(replacing: .newItem) {
            Button("Новая мысль") { editor.composing = true }
                .keyboardShortcut("n").disabled(!editor.working || editor.form != nil)
            Creation(editor: editor, shortcuts: true).disabled(!editor.working || editor.busy || editor.form != nil)
            Divider()
            Menu("Хранилище") { Vaults(editor: editor) }.disabled(editor.form != nil)
            Button("Импортировать папку…") { editor.choose() }.keyboardShortcut("o").disabled(editor.busy || editor.form != nil)
            Button("Экспортировать в пустую папку…") { editor.choose(export: true) }
                .disabled(!editor.working || !editor.clean || editor.busy)
        }
        CommandGroup(before: .saveItem) {
            Button("Сохранить", action: editor.save).keyboardShortcut("s")
                .disabled(!editor.canSave || editor.typing)
            Button("Перенести…") { editor.move() }.disabled(!editor.settledNote || editor.typing || editor.form != nil)
        }
        CommandGroup(after: .textEditing) {
            Group {
                Button("Найти в заметке") { PlainText.find(.showFindInterface) }.keyboardShortcut("f")
                Button("Найти далее") { PlainText.find(.nextMatch) }.keyboardShortcut("g")
                Button("Найти ранее") { PlainText.find(.previousMatch) }.keyboardShortcut("g", modifiers: [.command, .shift])
            }.disabled(editor.doc == nil || editor.typing || editor.form != nil)
        }
        CommandGroup(before: .sidebar) {
            Button("Inbox") { show(section: 1) }.keyboardShortcut("1").disabled(!editor.working || editor.form != nil)
            Button("Проекты") { show(section: 2) }.keyboardShortcut("2")
                .disabled(editor.board?.projects.isEmpty != false || editor.form != nil)
            Button("Заметки") { show(section: 3) }.keyboardShortcut("3").disabled(editor.store == nil || editor.form != nil)
            Divider()
            Button(editor.place?.source != true ? "Показать исходник" : editor.place?.route == .inbox ? "Показать разбор" : "Показать карточку",
                   action: editor.flip)
                .keyboardShortcut("u", modifiers: [.command, .option]).disabled(!editor.flips || editor.typing || editor.form != nil)
            Button(editor.doc?.source == true ? "Скрыть YAML" : "Править YAML", action: editor.toggleSource)
                .keyboardShortcut("y", modifiers: [.command, .option]).disabled(!editor.settledNote || editor.typing || editor.form != nil)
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
        CommandMenu("Запись") { ReviewMenu(editor: editor).disabled(editor.typing || editor.form != nil) }
        CommandMenu("Задача") { TaskMenu(editor: editor).disabled(editor.typing || editor.form != nil) }
    }
}
