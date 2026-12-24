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
            Button("Перенести…") { editor.move() }.disabled(!editor.settledNote || editor.form != nil)
        }
        CommandGroup(before: .sidebar) {
            Button("Inbox") { show(section: 1) }.keyboardShortcut("1").disabled(!editor.working || editor.form != nil)
            Button("Проекты") { show(section: 2) }.keyboardShortcut("2")
                .disabled(editor.board?.projects.isEmpty != false || editor.form != nil)
            Button("Заметки") { show(section: 3) }.keyboardShortcut("3").disabled(editor.store == nil || editor.form != nil)
            Divider()
            Button(editor.doc?.source == true ? "Скрыть YAML" : "Править YAML", action: editor.toggleSource)
                .keyboardShortcut("y", modifiers: [.command, .option]).disabled(!editor.settledNote)
            Button("Перечитать", action: editor.reload).keyboardShortcut("r").disabled(editor.store == nil)
            Divider()
        }
        SidebarCommands()
        CommandMenu("Запись") { ReviewMenu(editor: editor).disabled(editor.typing || editor.form != nil) }
        CommandMenu("Задача") { TaskMenu(editor: editor).disabled(editor.typing || editor.form != nil) }
    }
}
