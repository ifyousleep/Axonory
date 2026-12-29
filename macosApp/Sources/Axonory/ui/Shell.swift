import SwiftUI
import VaultCore

/// Where I am, what is here, what I work with. A choice on the left always fills the column to its right.
struct Shell: View {
    let editor: Editor
    @AppStorage("sidebar") private var sidebar = true
    @State private var columns =
        UserDefaults.standard.object(forKey: "sidebar") as? Bool == false
        ? NavigationSplitViewVisibility.doubleColumn : .all
    @State private var rule = SidebarRule()
    @State private var details = false
    @State private var focusRequest: (id: UUID, column: Column)?
    @FocusState private var column: Column?
    @State private var text = TextFocus()

    private var title: String {
        switch editor.session.place?.route {
        case .inbox: localized("Inbox")
        case .problems: localized("Needs Fixing")
        case .trash: localized("Trash")
        case .project(let name), .notes(let name): name.text
        case .loose: localized("No Project")
        case .folder(let folder): folder.text.isEmpty ? localized("Root") : folder.text.components(separatedBy: "/").last!
        case nil: "Axonory"
        }
    }

    private var subtitle: String {
        if editor.session.failure != nil, !editor.session.showsFiles { return localized("Unread") }
        if editor.session.reading != nil, !editor.session.showsFiles, editor.session.place?.route != .trash { return localized("Reading") }
        switch editor.session.place?.route {
        case .inbox: return TextsKt.waitingCount(n: Int32(editor.session.lists.inbox.count))
        case .problems: return localized("Notes: %d", editor.session.lists.problems.count)
        case .trash: return localized("Entries: %d", editor.session.trash?.count ?? 0)
        case .project:
            // The whole project: the heading of the list counts what the filter leaves.
            return TextsKt.openCount(n: Int32(editor.session.listed?.openTasks.count ?? 0))
        case .notes: return localized("Notes: %d", editor.session.listed?.filedCount ?? 0)
        case .loose: return localized("Notes: %d", editor.session.lists.loose.count)
        case .folder: return localized("Notes: %d", editor.session.files.filter { !$0.directory }.count)
        case nil: return ""
        }
    }

    /// The text that the detail column shows, as a page or in the editor. Nil while it shows none.
    private var aim: TextFocus.Aim? {
        let editing = editor.writer.doc != nil
        guard editing || editor.projects.card != nil else { return nil }
        return TextFocus.Aim(place: editor.session.place, session: editor.notes.opened, page: !editing || editor.notes.page != nil)
    }

    private func requestFocus(_ next: Column) {
        focusRequest = (UUID(), next)
    }

    var body: some View {
        Group {
            if editor.session.store == nil {
                Welcome(editor: editor)
            } else {
                NavigationSplitView(columnVisibility: $columns) {
                    Sidebar(editor: editor, details: $details)
                        .focused($column, equals: .sidebar)
                        .onKeyPress(keys: [.tab]) { press in
                            guard press.modifiers.isEmpty else { return .ignored }
                            editor.navigator.focus(.list)
                            return .handled
                        }
                        .navigationSplitViewColumnWidth(min: 200, ideal: 232, max: 300)
                } content: {
                    Middle(editor: editor, column: $column)
                        .navigationSplitViewColumnWidth(min: 260, ideal: 312, max: 420)
                } detail: {
                    Detail(editor: editor, column: $column)
                        // All three columns fit into the narrowest window when the sidebar is called back.
                        .frame(minWidth: 300)
                        .onExitCommand { column = .list }
                }
                .navigationSubtitle(subtitle)
            }
        }
        .safeAreaInset(edge: .top) { DiscoveredFilesBanner(editor: editor) }
        .navigationTitle(title)
        .frame(minWidth: 760, minHeight: 428)  // 480 with the title bar
        .background(TextFocus.Anchor(focus: text).accessibilityHidden(true))
        .background(
            GeometryReader { space in
                Color.clear.onChange(of: space.size.width, initial: true) { _, width in
                    guard let visible = rule.resized(to: width, visible: columns == .all) else { return }
                    columns = visible ? .all : .doubleColumn
                }
            }
        )
        .onChange(of: columns) { _, next in if !rule.narrow { sidebar = next == .all } }
        .onChange(of: editor.session.vault) {
            details = false
        }
        .onChange(of: editor.session.wanted, initial: true) { _, next in
            guard let next, !text.yields else { return }
            editor.navigator.focused()
            let unread = next == .list && editor.session.failure != nil && !editor.session.showsFiles
            requestFocus(unread ? .sidebar : next)
        }
        .task(id: focusRequest?.id) {
            guard let request = focusRequest else { return }
            if request.column == .detail, let aim { return await text.give(aim) { self.aim } }
            if column == request.column, text.holds {
                // The text took the keyboard by itself. Asking for the column that SwiftUI still remembers would do nothing.
                column = nil
                try? await Task.sleep(for: .milliseconds(10))
                if Task.isCancelled { return }
            }
            for attempt in 0..<5 {
                column = request.column
                if column == request.column || editor.session.wanted != nil || attempt == 4 { break }
                try? await Task.sleep(for: .milliseconds(50))
                if Task.isCancelled { break }  // a newer request has come
            }
        }
        .task(id: editor.writer.clean) {
            vaultWindow?.isDocumentEdited = !editor.writer.clean  // the dot in the red button
        }
        .sheet(item: editor.forms.bind(\.form)) { CreateSheet(editor: editor, shown: $0) }
        .sheet(
            isPresented: Binding(
                get: { editor.search.isOpen },
                set: { if !$0 { editor.search.close() } }
            )
        ) { QuickSwitcher(editor: editor) }
        .modifier(DeletionDialogs(editor: editor))
        .modifier(DiscardDialog(editor: editor))
        .alert("Vault Info", isPresented: $details) {
            Button("Copy ID") {
                NSPasteboard.general.clearContents()
                NSPasteboard.general.setString(editor.session.vault ?? "", forType: .string)
            }
            if let url = editor.session.location {
                Button("Show in Finder") { NSWorkspace.shared.activateFileViewerSelecting([url]) }
            }
            Button("Close", role: .cancel) {}
        } message: {
            Text(
                editor.session.location.map {
                    localized(
                        "%@\n\nSaved notes are plain files in this folder and remain if you remove Axonory. To return to them, choose “Open Vault…” and pick the same folder. The hidden .axonory folder stores IDs and previous versions — do not delete it. Unsaved drafts exist only on this Mac.",
                        $0.path)
                }
                    ?? localized(
                        "%@\n\nReopen from the vault list. Removing Axonory alone normally leaves Application Support intact. Deleting its data removes this vault. Use “Save Copy to Folder…” to keep a separate copy.",
                        editor.session.own?.privateRoot?.path ?? ""))
                + Text(verbatim: "\n\nID: \(editor.session.vault ?? "")")
        }
    }
}

private struct DiscoveredFilesBanner: View {
    let editor: Editor

    var body: some View {
        if let offer = editor.session.state.offer {
            HStack {
                Text(verbatim: TextsKt.discoveredFiles(n: offer.count))
                Spacer()
                Button("Later") { editor.navigator.decideFiles(offer, add: false) }
                Button("Add") { editor.navigator.decideFiles(offer, add: true) }
                    .buttonStyle(.borderedProminent)
            }
            .padding()
            .disabled(editor.writer.busy)
        }
    }
}

extension Session {
    var showsFiles: Bool { if case .folder = place?.route { true } else { false } }
}

/// The first launch, and every launch that finds no vault to open.
private struct Welcome: View {
    let editor: Editor

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Space.l) {
                VStack(alignment: .leading, spacing: Space.m) {
                    Image(systemName: "square.stack.3d.up.fill")
                        .font(.system(size: 28, weight: .semibold))
                        .foregroundStyle(.tint)
                        .frame(width: 52, height: 52)
                        .background(.tint.opacity(0.14), in: RoundedRectangle(cornerRadius: Radius.card))
                        .accessibilityHidden(true)
                    Text("Where to store your notes?").role(.screen).accessibilityAddTraits(.isHeader)
                    Text("Axonory uses plain Markdown files. No account required.").foregroundStyle(.secondary)
                }.padding(.bottom, Space.s)
                if editor.writer.slow {
                    Text("Please wait…").foregroundStyle(.secondary)
                } else if !editor.writer.message.isEmpty {
                    Label(editor.writer.message, systemImage: editor.writer.parted ? "checkmark" : "exclamationmark.triangle")
                        .foregroundStyle(editor.writer.parted ? Color.primary : Color.attention)
                        .textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
                }
                card("Local Vault", "folder", "Notes live in a folder you choose on this Mac.") {
                    VStack(alignment: .leading, spacing: Space.s) {
                        Button("Create Local Vault…") { editor.vaults.create() }.buttonStyle(.borderedProminent)
                        Button("Open Existing…") { editor.vaults.open() }
                    }.controlSize(.large).padding(.top, Space.s)
                    Text(
                        "Saved notes stay in the folder even if you uninstall Axonory. To return to them, click “Open Existing…” and select the same folder."
                    )
                    .role(.caption).foregroundStyle(.secondary).padding(.top, Space.xs)
                }
                card(
                    "Sample Notes", "square.grid.2x2",
                    "Explore a separate sample vault in Application Support. Your folders stay untouched."
                ) {
                    Button("Try a Sample") { editor.vaults.select(.sample) }.padding(.top, Space.s)
                }
                if !editor.vaults.ids.isEmpty {
                    VStack(alignment: .leading, spacing: Space.s) {
                        Text("Already on This Mac").role(.section).padding(.top, Space.s).accessibilityAddTraits(.isHeader)
                        ForEach(editor.vaults.ids, id: \.self) { id in
                            HStack {
                                Button(editor.vaults.name(id)) { editor.vaults.select(.working(id)) }.buttonStyle(.link)
                                Text(editor.vaults.links[id]?.shown ?? localized("inside the app")).foregroundStyle(.secondary)
                                    .lineLimit(1).truncationMode(.middle)
                                Spacer(minLength: 8)
                                Button(editor.vaults.links[id] == nil ? localized("Delete…") : localized("Disconnect…")) {
                                    editor.vaults.askRemoval(id)
                                }
                                .controlSize(.small).fixedSize()
                                .accessibilityLabel(
                                    (editor.vaults.links[id] == nil ? localized("Delete ") : localized("Disconnect "))
                                        + editor.vaults.name(id))
                            }
                        }
                    }
                }
            }
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: 520, alignment: .leading).padding(Space.xxl).frame(maxWidth: .infinity)
        }
        .defaultScrollAnchor(.center)
        .disabled(editor.busy)
    }

    private func card(_ title: String, _ symbol: String, _ text: String, @ViewBuilder actions: () -> some View) -> some View {
        HStack(alignment: .top, spacing: Space.m) {
            Image(systemName: symbol).font(.title2).foregroundStyle(.secondary).frame(width: 28).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: Space.xs) {
                Text(localized(title)).role(.section).frame(maxWidth: .infinity, alignment: .leading).accessibilityAddTraits(.isHeader)
                Text(localized(text)).fixedSize(horizontal: false, vertical: true)
                actions()
            }
        }
        .panel()
    }
}
