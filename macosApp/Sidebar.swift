import SwiftUI
import VaultCore

/// The same choices in the sidebar and in the File menu.
struct Vaults: View {
    @ObservedObject var editor: Editor

    private func row(_ title: String, _ key: String, _ selection: Selection) -> some View {
        Toggle(title, isOn: Binding(get: { editor.vault == key }, set: { _ in editor.select(selection) }))
    }

    var body: some View {
        ForEach(editor.ids, id: \.self) { id in row(title(id), id, .working(id)) }
        Divider()
        Menu("Для испытаний") {
            row("Демо", Place.demo, .demo)
            Button("Создать пример задач") { editor.select(.sample) }
            Button("Импортировать копию папки…") { editor.choose() }
        }
    }

    /// Two folders may have the same name.
    private func title(_ id: String) -> String {
        let name = editor.name(id)
        guard let link = editor.links[id], editor.ids.contains(where: { $0 != id && editor.name($0) == name }) else { return name }
        return "\(name) — \(link.shown)"
    }
}

/// The ways to a vault in a folder of the user, in the sidebar and in the File menu.
struct VaultCommands: View {
    @ObservedObject var editor: Editor
    var shortcuts = false

    var body: some View {
        Button("Новое хранилище…") { editor.createVault() }
        Button("Открыть хранилище…") { editor.openVault() }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("o") : nil)
        if editor.working, editor.location == nil {
            Button("Сохранить копию в папке…") { editor.createVault(copy: true) }.disabled(!editor.clean)
        }
        if let url = editor.location {
            Button("Показать в Finder") { NSWorkspace.shared.activateFileViewerSelecting([url]) }
        }
    }
}

struct Sidebar: View {
    @ObservedObject var editor: Editor
    @Binding var details: Bool

    var body: some View {
        List(selection: .choice({ editor.place?.route }, { if let next = $0 { editor.go(next) } })) {
            if editor.working {
                Label("Inbox", systemImage: "tray").badge(editor.board?.inbox.count ?? 0).tag(Route.inbox)
                if let problems = editor.board?.problems, !problems.isEmpty {
                    Label("Проблемы хранилища", systemImage: "exclamationmark.triangle")
                        .badge(problems.count).tag(Route.problems)
                }
                Section("Проекты") { projects }
            }
            if editor.store != nil {
                Section("Заметки") {
                    Label("Корень", systemImage: "folder")
                        .modifier(Target<NoteDrag>(margin: 6) { editor.drop($0, on: Exact("")) }).tag(Route.folder(Exact("")))
                    ForEach(editor.branches[Exact("")] ?? [], id: \.self) { Branch(editor: editor, folder: $0) }
                }
                if editor.working { Label("Корзина", systemImage: "trash").tag(Route.trash) }
            }
        }
        .accessibilityLabel("Навигация")
        .safeAreaInset(edge: .top, spacing: 0) { switcher }
    }

    @ViewBuilder private var projects: some View {
        if let board = editor.board {
            let names = board.projects.map(Exact.init)
            ForEach(names.filter { board.hasDescription(name: $0.text) }, id: \.self) { name in
                ProjectRow(editor: editor, name: name, accepts: editor.receivers.contains(name)).tag(Route.project(name))
                    .contextMenu {
                        Button("Удалить проект…") { editor.askDelete(editor.description(name)) }
                            .disabled(editor.busy || editor.description(name) == nil)
                    }
            }
            ForEach(names.filter { !board.hasDescription(name: $0.text) }, id: \.self) { name in
                Label(name.text, systemImage: "square.dashed").foregroundStyle(.secondary)
                    .listItemTint(Color.secondary).tag(Route.project(name))
                    .accessibilityHint("Без описания").help("Без описания")
            }
            if names.isEmpty { Text("Нет проектов").foregroundStyle(.secondary) }
        } else {
            Text("Не прочитаны").foregroundStyle(.secondary)
        }
    }

    private var switcher: some View {
        Menu {
            Vaults(editor: editor)
            Divider()
            VaultCommands(editor: editor)
            Button("Экспортировать в пустую папку…") { editor.choose(export: true) }
                .disabled(!editor.working || !editor.clean)
            Divider()
            VaultRemoval(editor: editor)
            if editor.working {
                Button("Сведения о хранилище…") { details = true }
            }
        } label: {
            HStack(spacing: 7) {
                Image(systemName: "square.3.layers.3d").foregroundStyle(.secondary).accessibilityHidden(true)
                Text(editor.store == nil ? "Нет хранилища" : editor.vault == Place.demo ? "Демо" : editor.store!.label)
                    .fontWeight(.medium).lineLimit(1)
                Spacer(minLength: 2)
                Image(systemName: "chevron.up.chevron.down").font(.caption).foregroundStyle(.secondary)
                    .accessibilityHidden(true)
            }
            .contentShape(Rectangle())
        }
        .menuStyle(.button).buttonStyle(.plain).menuIndicator(.hidden)
        .disabled(editor.busy)
        .accessibilityLabel("Хранилище")
        .accessibilityValue(editor.store?.label ?? "Не выбрано")
        .padding(.horizontal, 16).padding(.vertical, 8)
    }
}

/// Only a project with a single valid description takes a dropped task.
private struct ProjectRow: View {
    let editor: Editor
    let name: Exact
    let accepts: Bool // compared by SwiftUI, unlike the state of the editor

    var body: some View {
        let label = Label(name.text, systemImage: "square.grid.2x2")
        if accepts {
            label.modifier(Target<TaskDrag>(margin: 6) { $0.vault == editor.vault && editor.assign($0.id, to: name) })
        } else {
            label
        }
    }
}

private struct Branch: View {
    @ObservedObject var editor: Editor
    let folder: Exact

    private var label: some View {
        Label(folder.text.components(separatedBy: "/").last!, systemImage: "folder")
            .modifier(Target<NoteDrag>(margin: 6) { editor.drop($0, on: folder) }).tag(Route.folder(folder))
    }

    var body: some View {
        if let children = editor.branches[folder], !children.isEmpty {
            DisclosureGroup(isExpanded: Binding(get: { editor.expanded.contains(folder) },
                                                set: { editor.expand(folder, $0) })) {
                ForEach(children, id: \.self) { Branch(editor: editor, folder: $0) }
            } label: { label }
        } else {
            label
        }
    }
}
