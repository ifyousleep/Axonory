import SwiftUI
import VaultCore

@main
struct Axonory: App {
    @StateObject private var editor = Editor()
    @State private var form: PathForm?

    var body: some Scene {
        Window("Axonory", id: "vault") {
            Shell(editor: editor, form: $form)
        }
        .defaultSize(width: 1180, height: 740)
        .windowResizability(.contentMinSize)
        .commands { Menus(editor: editor, form: $form) }
    }
}

/// Every button in the window has the same command here.
private struct Menus: Commands {
    @ObservedObject var editor: Editor
    @Binding var form: PathForm?

    var body: some Commands {
        CommandGroup(replacing: .newItem) {
            Button("Новая мысль") { editor.go(.inbox, focus: .thought) }
                .keyboardShortcut("n").disabled(!editor.working || form != nil)
            Button("Новая заметка…") { form = .create(in: editor) }
                .keyboardShortcut("n", modifiers: [.command, .option]).disabled(!editor.working || editor.busy)
            Divider()
            Menu("Хранилище") { Vaults(editor: editor) }.disabled(form != nil)
            Button("Импортировать папку…") { editor.choose() }.keyboardShortcut("o").disabled(editor.busy || form != nil)
            Button("Экспортировать в пустую папку…") { editor.choose(export: true) }
                .disabled(!editor.working || !editor.clean || editor.busy)
        }
        CommandGroup(before: .saveItem) {
            Button("Сохранить", action: editor.save).keyboardShortcut("s")
                .disabled(!editor.canSave)
            Button("Перенести…") { form = .move(in: editor) }.disabled(!editor.settledNote)
        }
        CommandGroup(before: .sidebar) {
            Button("Inbox") { editor.open(section: 1) }.keyboardShortcut("1").disabled(!editor.working || form != nil)
            Button("Проекты") { editor.open(section: 2) }.keyboardShortcut("2")
                .disabled(editor.board?.projects.isEmpty != false || form != nil)
            Button("Заметки") { editor.open(section: 3) }.keyboardShortcut("3").disabled(editor.store == nil || form != nil)
            Divider()
            Button(editor.doc?.source == true ? "Скрыть YAML" : "Править YAML", action: editor.toggleSource)
                .keyboardShortcut("y", modifiers: [.command, .option]).disabled(!editor.settledNote)
            Button("Перечитать", action: editor.reload).keyboardShortcut("r").disabled(editor.store == nil)
            Divider()
        }
        SidebarCommands()
    }
}
