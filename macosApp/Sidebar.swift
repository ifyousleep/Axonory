import SwiftUI
import VaultCore

/// The same choices in the sidebar and in the File menu.
struct Vaults: View {
    @ObservedObject var editor: Editor

    private func row(_ title: String, _ key: String, _ selection: Selection) -> some View {
        Toggle(title, isOn: Binding(get: { editor.session.vault == key }, set: { _ in editor.vaults.select(selection) }))
    }

    var body: some View {
        ForEach(editor.vaults.ids, id: \.self) { id in row(title(id), id, .working(id)) }
        Divider()
        Menu("Для испытаний") {
            row("Демо", Place.demo, .demo)
            Button("Создать пример задач") { editor.vaults.select(.sample) }
            Button("Импортировать копию папки…") { editor.vaults.choose() }
        }
    }

    /// Two folders may have the same name.
    private func title(_ id: String) -> String {
        let name = editor.vaults.name(id)
        guard let link = editor.vaults.links[id], editor.vaults.ids.contains(where: { $0 != id && editor.vaults.name($0) == name }) else { return name }
        return "\(name) — \(link.shown)"
    }
}

/// The ways to a vault in a folder of the user, in the sidebar and in the File menu.
struct VaultCommands: View {
    @ObservedObject var editor: Editor
    var shortcuts = false

    var body: some View {
        Button("Новое хранилище…") { editor.vaults.create() }
        Button("Открыть хранилище…") { editor.vaults.open() }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("o") : nil)
        if editor.session.working, editor.session.location == nil {
            Button("Сохранить копию в папке…") { editor.vaults.create(copy: true) }.disabled(!editor.writer.clean)
        }
        if let url = editor.session.location {
            Button("Показать в Finder") { NSWorkspace.shared.activateFileViewerSelecting([url]) }
        }
    }
}

struct Sidebar: View {
    @ObservedObject var editor: Editor
    @Binding var details: Bool

    var body: some View {
        List(selection: .choice({ row }, { next in
            // A project opens at the list where it was left.
            if case .project(let name) = next { editor.navigator.go(editor.session.home(name)) } else if let next { editor.navigator.go(next) }
        })) {
            if editor.session.working {
                Label("Inbox", systemImage: "tray").badge(editor.session.lists.inbox.count).tag(Route.inbox)
                let problems = editor.session.lists.problems
                if !problems.isEmpty {
                    Label("Проблемы хранилища", systemImage: "exclamationmark.triangle")
                        .badge(problems.count).tag(Route.problems)
                }
                Section("Проекты") { projects }
            }
            if editor.session.store != nil {
                if editor.session.browsing || !editor.session.working { Section {
                    Label("Корень", systemImage: "folder")
                        .modifier(Target<NoteDrag>(margin: 6) { editor.forms.drop($0, on: Exact("")) }).tag(Route.folder(Exact("")))
                    ForEach(editor.session.branches[Exact("")] ?? [], id: \.self) { Branch(editor: editor, folder: $0) }
                } header: {
                    HStack {
                        Text("Файлы")
                        Spacer(minLength: 4)
                        if editor.session.working {
                            Button("Скрыть файлы", systemImage: "xmark", action: editor.navigator.closeFiles)
                                .labelStyle(.iconOnly).buttonStyle(.borderless).help("Скрыть файлы").disabled(editor.busy).padding(.trailing, 10)
                        }
                    }
                } }
                if editor.session.working { Label("Корзина", systemImage: "trash").tag(Route.trash) }
            }
        }
        .accessibilityLabel("Навигация")
        .safeAreaInset(edge: .top, spacing: 0) { switcher }
    }

    /// Both lists of a project belong to its row.
    private var row: Route? {
        if case .notes(let name) = editor.session.place?.route { return .project(name) }
        return editor.session.place?.route
    }

    @ViewBuilder private var projects: some View {
        if let board = editor.session.board {
            let names = editor.session.lists.projects
            ForEach(names.filter { board.hasDescription(name: $0.text) }, id: \.self) { name in
                ProjectRow(editor: editor, name: name, accepts: editor.projects.receivers.contains(name)).tag(Route.project(name))
                    .contextMenu {
                        Button("Показать описание в файлах") {
                            if let note = editor.projects.description(name) { editor.navigator.reveal(note.noteId) }
                        }.disabled(editor.busy || editor.projects.description(name) == nil)
                        Button("Удалить проект…") { editor.trash.ask(editor.projects.description(name)) }
                            .disabled(editor.busy || editor.projects.description(name) == nil)
                    }
            }
            ForEach(names.filter { !board.hasDescription(name: $0.text) }, id: \.self) { name in
                Label(name.text, systemImage: "square.dashed").foregroundStyle(.secondary)
                    .listItemTint(Color.secondary).tag(Route.project(name))
                    .accessibilityHint("Без описания").help("Без описания")
            }
            let loose = editor.session.lists.loose.count
            if loose > 0 {
                Label("Без проекта", systemImage: "doc.text").foregroundStyle(.secondary)
                    .listItemTint(Color.secondary).badge(loose).tag(Route.loose)
            }
            if names.isEmpty { Text("Нет проектов").foregroundStyle(.secondary) }
        } else {
            Text(editor.session.reading == nil ? "Не прочитаны" : "Читаются…").foregroundStyle(.secondary)
        }
    }

    private var switcher: some View {
        Menu {
            if editor.session.working {
                Button("Файлы") { editor.navigator.open(section: 3) }
                Divider()
            }
            Vaults(editor: editor)
            Divider()
            VaultCommands(editor: editor)
            Button("Экспортировать в пустую папку…") { editor.vaults.choose(export: true) }
                .disabled(!editor.session.working || !editor.writer.clean)
            Divider()
            VaultRemoval(editor: editor)
            if editor.session.working {
                Button("Сведения о хранилище…") { details = true }
            }
        } label: {
            HStack(spacing: 7) {
                Image(systemName: "square.3.layers.3d").foregroundStyle(.secondary).accessibilityHidden(true)
                Text(editor.session.store == nil ? "Нет хранилища" : editor.session.vault == Place.demo ? "Демо" : editor.session.store!.label)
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
        .accessibilityValue(editor.session.store?.label ?? "Не выбрано")
        .padding(.horizontal, 16).padding(.vertical, 8)
    }
}

/// Only a project with a single valid description takes a dropped task or note.
private struct ProjectRow: View {
    let editor: Editor
    let name: Exact
    let accepts: Bool // compared by SwiftUI, unlike the state of the editor

    var body: some View {
        let label = Label(name.text, systemImage: "square.grid.2x2")
        if accepts {
            label.modifier(Target<ProjectDrop>(margin: 6) { drop in
                drop.vault == editor.session.vault && drop.id.map { editor.projects.assign($0, to: name) } == true
            })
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
            .modifier(Target<NoteDrag>(margin: 6) { editor.forms.drop($0, on: folder) }).tag(Route.folder(folder))
    }

    var body: some View {
        if let children = editor.session.branches[folder], !children.isEmpty {
            DisclosureGroup(isExpanded: Binding(get: { editor.session.expanded.contains(folder) },
                                                set: { editor.navigator.expand(folder, $0) })) {
                ForEach(children, id: \.self) { Branch(editor: editor, folder: $0) }
            } label: { label }
        } else {
            label
        }
    }
}
