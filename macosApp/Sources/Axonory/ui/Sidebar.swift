import SwiftUI
import VaultCore

struct Sidebar: View {
    let editor: Editor
    @Binding var details: Bool

    var body: some View {
        let _ = editor.writer.refusals
        List(
            selection: .choice(
                { row },
                { next in
                    // A project opens at the list where it was left.
                    if case .project(let name) = next {
                        editor.navigator.go(editor.session.home(name))
                    } else if let next {
                        editor.navigator.go(next)
                    }
                })
        ) {
            if editor.session.working {
                Label("Inbox", systemImage: "tray").badge(editor.session.lists.inbox.count).tag(Route.inbox)
                let problems = editor.session.lists.problems
                if !problems.isEmpty {
                    Label("Needs Fixing", systemImage: "exclamationmark.triangle")
                        .badge(problems.count).tag(Route.problems)
                }
                Section("Projects") { projects }
            }
            if editor.session.store != nil {
                if editor.session.browsing || !editor.session.working {
                    Section {
                        Label("Root", systemImage: "folder")
                            .modifier(Target<NoteDrag>(margin: 6) { editor.forms.drop($0, on: Exact("")) }).tag(Route.folder(Exact("")))
                        ForEach(editor.session.branches[Exact("")] ?? [], id: \.self) { Branch(editor: editor, folder: $0) }
                    } header: {
                        HStack {
                            Text("Files")
                            Spacer(minLength: 4)
                            if editor.session.working {
                                Button("Hide Files", systemImage: "xmark", action: editor.navigator.closeFiles)
                                    .labelStyle(.iconOnly).buttonStyle(.borderless).help("Hide Files").disabled(editor.held).padding(
                                        .trailing, 10)
                            }
                        }
                    }
                }
                if editor.session.working {
                    Divider()
                    Label("Trash", systemImage: "trash").tag(Route.trash)
                }
            }
        }
        .accessibilityLabel(localized("Navigation"))
        .safeAreaInset(edge: .top, spacing: 0) { switcher }
    }

    /// Both lists of a project belong to its row.
    private var row: Route? {
        switch editor.session.place?.route {
        case .notes(let name), .shelf(let name, _, _): .project(name)
        case let route: route
        }
    }

    @ViewBuilder private var projects: some View {
        if let board = editor.session.board {
            let names = editor.session.lists.projects
            ForEach(names.filter { board.hasDescription(name: $0.text) }, id: \.self) { name in
                ProjectRow(editor: editor, name: name, accepts: editor.projects.receivers.contains(name))
                    .projectBadge(board.extent(project: name.text).open)
                    .tag(Route.project(name))
                    .contextMenu {
                        Button("Show Description in Files") {
                            if let note = editor.projects.description(name) { editor.navigator.reveal(note.noteId) }
                        }.disabled(editor.held || editor.projects.description(name) == nil)
                        Button("Delete Project…") { editor.askDeletion(of: editor.projects.description(name)) }
                            .disabled(editor.held || editor.projects.description(name) == nil)
                    }
            }
            ForEach(names.filter { !board.hasDescription(name: $0.text) }, id: \.self) { name in
                Label(name.text, systemImage: "square.dashed").foregroundStyle(.secondary)
                    .listItemTint(Color.secondary).projectBadge(board.extent(project: name.text).open).tag(Route.project(name))
                    .accessibilityHint("No description").help("No description")
            }
            let loose = editor.session.lists.loose.count
            if loose > 0 {
                Label("No Project", systemImage: "doc.text").foregroundStyle(.secondary)
                    .listItemTint(Color.secondary).badge(loose).tag(Route.loose)
            }
            if names.isEmpty { Text("No projects").foregroundStyle(.secondary) }
        } else {
            Text(editor.session.reading == nil ? localized("Unread") : localized("Reading…")).foregroundStyle(.secondary)
        }
    }

    private var switcher: some View {
        Menu {
            if editor.session.working {
                Button("Files") { editor.navigator.open(section: 3) }
                Divider()
            }
            Vaults(editor: editor)
            Divider()
            VaultCommands(editor: editor)
            Button("Export to Empty Folder…") { editor.vaults.choose(export: true) }
                .disabled(!editor.session.working || !editor.writer.clean)
            Divider()
            VaultRemoval(vaults: editor.vaults)
            if editor.session.working {
                Button("Vault Info…") { details = true }
            }
        } label: {
            HStack(spacing: Space.s) {
                Image(systemName: "square.3.layers.3d").foregroundStyle(.secondary).accessibilityHidden(true)
                Text(
                    editor.session.store == nil
                        ? localized("No Vault") : editor.session.vault == Place.demo ? localized("Demo") : editor.session.store!.label
                )
                .fontWeight(.medium).lineLimit(1)
                Spacer(minLength: 2)
                Image(systemName: "chevron.up.chevron.down").font(.caption).foregroundStyle(.secondary)
                    .accessibilityHidden(true)
            }
            .contentShape(Rectangle())
        }
        .menuStyle(.button).buttonStyle(.plain).menuIndicator(.hidden)
        .disabled(editor.held)
        .accessibilityLabel("Choose Vault")
        .accessibilityValue(
            editor.session.store == nil
                ? localized("None selected")
                : editor.session.vault == Place.demo ? localized("Demo") : editor.session.store!.label
        )
        .padding(.horizontal, Space.l).padding(.vertical, Space.s)
    }
}

extension View {
    fileprivate func projectBadge(_ open: Int32) -> some View {
        badge(Int(open)).accessibilityValue(Text(verbatim: TextsKt.openCount(n: open)))
    }
}

/// Only a project with a single valid description takes a dropped task or note.
private struct ProjectRow: View {
    let editor: Editor
    let name: Exact
    let accepts: Bool  // compared by SwiftUI, unlike the state of the editor

    var body: some View {
        let label = Label {
            Text(verbatim: name.text)
        } icon: {
            ProjectPlate(name: name.text)
        }
        if accepts {
            label.modifier(
                Target<ProjectDrop>(margin: 6) { drop in
                    drop.vault == editor.session.vault && drop.id.map { editor.projects.assign($0, to: name) } == true
                })
        } else {
            label
        }
    }
}

private struct Branch: View {
    let editor: Editor
    let folder: Exact

    private var label: some View {
        Label(folder.text.components(separatedBy: "/").last!, systemImage: "folder")
            .modifier(Target<NoteDrag>(margin: 6) { editor.forms.drop($0, on: folder) }).tag(Route.folder(folder))
    }

    var body: some View {
        if let children = editor.session.branches[folder], !children.isEmpty {
            DisclosureGroup(
                isExpanded: Binding(
                    get: { editor.session.expanded.contains(folder) },
                    set: { editor.navigator.expand(folder, $0) })
            ) {
                ForEach(children, id: \.self) { Branch(editor: editor, folder: $0) }
            } label: {
                label
            }
        } else {
            label
        }
    }
}
