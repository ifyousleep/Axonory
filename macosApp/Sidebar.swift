import SwiftUI
import VaultCore

/// The same choices in the sidebar and in the File menu.
struct Vaults: View {
    @ObservedObject var editor: Editor

    private func row(_ title: String, _ key: String, _ selection: Selection) -> some View {
        Toggle(title, isOn: Binding(get: { editor.vault == key }, set: { _ in editor.select(selection) }))
    }

    var body: some View {
        ForEach(editor.ids, id: \.self) { id in row("Рабочий · " + id.prefix(8), id, .working(id)) }
        row("Демо", Place.demo, .demo)
        Divider()
        Button("Создать пример задач") { editor.select(.sample) }
    }
}

struct Sidebar: View {
    @ObservedObject var editor: Editor
    @Binding var details: Bool

    var body: some View {
        List(selection: Binding(get: { editor.place?.route }, set: { if let next = $0 { editor.go(next) } })) {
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
                    Label("Корень", systemImage: "folder").tag(Route.folder(Exact("")))
                    ForEach(editor.branches[Exact("")] ?? [], id: \.self) { Branch(editor: editor, folder: $0) }
                }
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
            Button("Импортировать папку…") { editor.choose() }
            Button("Экспортировать в пустую папку…") { editor.choose(export: true) }
                .disabled(!editor.working || !editor.clean)
            if editor.working {
                Divider()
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
    @State private var aimed = false

    var body: some View {
        let label = Label(name.text, systemImage: "square.grid.2x2")
        if accepts {
            // The target is as tall as the row, the row itself stays as it was.
            label.frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 6).contentShape(Rectangle())
                .background(aimed ? AnyShapeStyle(.tint.opacity(0.25)) : AnyShapeStyle(.clear), in: RoundedRectangle(cornerRadius: 6))
                .dropDestination(for: TaskDrag.self) { tasks, _ in
                    guard let task = tasks.first, task.vault == editor.vault else { return false }
                    return editor.assign(task.id, to: name)
                } isTargeted: { aimed = $0 }
                .padding(.vertical, -6)
        } else {
            label
        }
    }
}

private struct Branch: View {
    @ObservedObject var editor: Editor
    let folder: Exact

    private var label: some View {
        Label(folder.text.components(separatedBy: "/").last!, systemImage: "folder").tag(Route.folder(folder))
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
