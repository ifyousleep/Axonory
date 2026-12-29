import SwiftUI
import VaultCore

/// Keyboard-driven ⌘K quick switcher and full-text search across the active vault.
struct QuickSwitcher: View {
    let editor: Editor
    @FocusState private var queryFocused: Bool

    private var search: SearchController { editor.search }

    var body: some View {
        VStack(spacing: 0) {
            searchBar
            if search.working { filterBar }
            Divider()
            if let notice = search.notice {
                Notice(title: localized("Item Unavailable"), text: notice, tone: .attention) {
                    EmptyView()
                }
                .padding(.horizontal, Space.m)
                .padding(.top, Space.s)
            }
            if search.partial && search.working {
                HStack(spacing: Space.s) {
                    ProgressView().controlSize(.small)
                    Text(verbatim: TextsKt.searchPartialHint(indexed: Int32(search.indexed), total: Int32(search.count)))
                        .role(.caption)
                        .foregroundStyle(.secondary)
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, Space.m)
                .padding(.top, Space.s)
            }
            resultsList
            Divider()
            footer
        }
        .frame(width: 600, height: 480)
        .background(Color.card)
        .onAppear { queryFocused = true }
        .onExitCommand { search.close() }
        .onKeyPress(.downArrow) {
            search.moveSelection(1)
            return .handled
        }
        .onKeyPress(.upArrow) {
            search.moveSelection(-1)
            return .handled
        }
    }

    private var searchBar: some View {
        HStack(spacing: Space.s) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(.secondary)
                .accessibilityHidden(true)
            TextField(
                localized("Search vault…"),
                text: Binding(get: { search.query }, set: { search.type($0) })
            )
            .textFieldStyle(.plain)
            .font(.system(size: 16))
            .focused($queryFocused)
            .onSubmit { search.openSelected() }
            .onKeyPress(.downArrow) {
                search.moveSelection(1)
                return .handled
            }
            .onKeyPress(.upArrow) {
                search.moveSelection(-1)
                return .handled
            }
            .onKeyPress(.escape) {
                search.close()
                return .handled
            }
            .accessibilityLabel(localized("Search vault"))
            if !search.query.isEmpty {
                Button {
                    search.type("")
                    queryFocused = true
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(localized("Clear search"))
            }
            if search.loading {
                ProgressView().controlSize(.small)
            }
        }
        .padding(.horizontal, Space.l)
        .padding(.vertical, Space.m)
    }

    private var filterBar: some View {
        HStack(spacing: Space.s) {
            kindPicker
            Spacer(minLength: Space.s)
            Menu {
                Button(localized("All projects")) {
                    search.setProject(nil)
                    queryFocused = true
                }
                if !search.projects.isEmpty { Divider() }
                ForEach(search.projects, id: \.self) { project in
                    Button {
                        search.setProject(project)
                        queryFocused = true
                    } label: {
                        HStack {
                            Text(verbatim: project)
                            if search.filter.project == project { Image(systemName: "checkmark") }
                        }
                    }
                }
            } label: {
                Text(verbatim: search.filter.project ?? localized("All projects"))
                    .role(.caption)
                    .lineLimit(1)
            }
            .menuStyle(.borderlessButton)
            .fixedSize()
            .accessibilityLabel(localized("Filter by project"))

            Toggle(
                localized("Open only"),
                isOn: Binding(
                    get: { search.filter.openOnly },
                    set: {
                        search.setOpenOnly($0)
                        queryFocused = true
                    }
                )
            )
            .toggleStyle(.checkbox)
            .controlSize(.small)

            Menu {
                sortOption(.relevance, localized("Relevance"))
                sortOption(.title, localized("By title"))
                sortOption(.path, localized("Path"))
            } label: {
                Text(verbatim: sortTitle(search.sort)).role(.caption)
            }
            .menuStyle(.borderlessButton)
            .fixedSize()
            .accessibilityLabel(localized("Sort results"))

            if search.hasFilters || !search.query.isEmpty {
                Button(localized("Reset")) {
                    search.clear()
                    queryFocused = true
                }
                .buttonStyle(.link)
                .controlSize(.small)
            }
        }
        .padding(.horizontal, Space.l)
        .padding(.bottom, Space.s)
    }

    private var kindPicker: some View {
        HStack(spacing: Space.xs) {
            kindButton(nil, localized("All"))
            kindButton(.project, localized("Projects"))
            kindButton(.task, localized("Tasks"))
            kindButton(.note, localized("Notes"))
            kindButton(.inbox, localized("Inbox"))
        }
    }

    private func kindButton(_ kind: SearchKind?, _ title: String) -> some View {
        let selected = search.filter.kind == kind
        return Button(title) {
            search.setKind(kind)
            queryFocused = true
        }
        .buttonStyle(.plain)
        .font(.caption.weight(selected ? .semibold : .regular))
        .padding(.horizontal, Space.s)
        .padding(.vertical, 3)
        .background(selected ? Color.accentColor.opacity(0.18) : Color.clear, in: Capsule())
        .foregroundStyle(selected ? Color.accentColor : Color.secondary)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func sortOption(_ sort: SearchSort, _ label: String) -> some View {
        Button {
            search.setSort(sort)
            queryFocused = true
        } label: {
            HStack {
                Text(verbatim: label)
                if search.sort == sort { Image(systemName: "checkmark") }
            }
        }
    }

    private func sortTitle(_ sort: SearchSort) -> String {
        switch sort {
        case .relevance: localized("Relevance")
        case .title: localized("By title")
        case .path: localized("Path")
        default: localized("Relevance")
        }
    }

    private var resultsList: some View {
        let hits = search.hits
        return Group {
            if hits.isEmpty {
                ContentUnavailableView(
                    search.query.isEmpty && !search.hasFilters
                        ? localized("No items to show")
                        : localized("No matching records"),
                    systemImage: "magnifyingglass"
                )
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 2) {
                            ForEach(hits, id: \.version.noteId) { hit in
                                SearchHitRow(
                                    hit: hit,
                                    selected: search.selectedId == hit.version.noteId
                                ) {
                                    search.selectedId = hit.version.noteId
                                    search.select(hit)
                                }
                                .id(hit.version.noteId)
                            }
                        }
                        .padding(Space.s)
                    }
                    .onChange(of: search.selectedId) { _, id in
                        guard let id else { return }
                        withAnimation(.easeOut(duration: 0.1)) {
                            proxy.scrollTo(id)
                        }
                    }
                }
            }
        }
    }

    private var footer: some View {
        HStack(spacing: Space.m) {
            Text(verbatim: TextsKt.searchResultCount(shown: Int32(search.hits.count), total: Int32(search.total)))
                .role(.caption)
                .foregroundStyle(.secondary)
                .monospacedDigit()
            Spacer()
            Text(localized("↑↓ Move · ↩ Open · Esc Close"))
                .role(.caption)
                .foregroundStyle(.secondary)
            Button(localized("Close")) { search.close() }
                .keyboardShortcut(.cancelAction)
                .controlSize(.small)
        }
        .padding(.horizontal, Space.l)
        .padding(.vertical, Space.s)
    }
}

private struct SearchHitRow: View {
    let hit: SearchHit
    let selected: Bool
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            HStack(alignment: .top, spacing: Space.s) {
                leadingIcon
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: Space.xs) {
                        Text(verbatim: hit.title ?? TextsKt.UNTITLED)
                            .role(.row)
                            .fontWeight(.medium)
                            .foregroundStyle(hit.status == .done ? .secondary : .primary)
                            .lineLimit(1)
                        if let priority = hit.priority {
                            Text(verbatim: priority.token)
                                .font(.caption2.weight(.semibold))
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1)
                                .background(priorityBackground(priority), in: RoundedRectangle(cornerRadius: 4))
                                .foregroundStyle(priorityForeground(priority))
                        }
                        if hit.invalid {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .font(.caption2)
                                .foregroundStyle(Color.attention)
                                .accessibilityLabel(localized("Needs fixing"))
                        }
                    }
                    HStack(spacing: Space.xs) {
                        if let project = hit.project {
                            Text(verbatim: project)
                                .role(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                            Text(verbatim: "·")
                                .role(.caption)
                                .foregroundStyle(.secondary)
                        }
                        Text(verbatim: hit.path)
                            .role(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                            .truncationMode(.middle)
                    }
                    if let snippet = hit.snippet, !snippet.isEmpty {
                        Text(verbatim: snippet)
                            .role(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                    }
                }
                Spacer(minLength: 4)
            }
            .padding(.horizontal, Space.m)
            .padding(.vertical, Space.s)
            .background(
                selected ? Color.accentColor.opacity(0.15) : Color.clear,
                in: RoundedRectangle(cornerRadius: 8)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(spokenLabel)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private var spokenLabel: String {
        var parts = [
            kindTitle(hit.kind),
            hit.title ?? TextsKt.UNTITLED,
        ]
        if let priority = hit.priority {
            parts.append(String(format: localized("%@ priority"), priority.caption))
        }
        if let project = hit.project { parts.append(project) }
        parts.append(hit.path)
        if let snippet = hit.snippet, !snippet.isEmpty { parts.append(snippet) }
        return parts.joined(separator: ", ")
    }

    private func kindTitle(_ kind: SearchKind) -> String {
        switch kind {
        case .project: localized("Projects")
        case .task: localized("Tasks")
        case .inbox: localized("Inbox")
        default: localized("Notes")
        }
    }

    @ViewBuilder private var leadingIcon: some View {
        switch hit.kind {
        case .project:
            ProjectPlate(name: hit.project ?? hit.title ?? "?", size: 22)
        case .task:
            Image(systemName: taskSymbol(hit.status))
                .foregroundStyle(taskColor(hit.status))
                .frame(width: 22, height: 22)
                .accessibilityHidden(true)
        case .inbox:
            Image(systemName: "tray")
                .foregroundStyle(.secondary)
                .frame(width: 22, height: 22)
                .accessibilityHidden(true)
        case .note:
            Image(systemName: "doc.text")
                .foregroundStyle(.secondary)
                .frame(width: 22, height: 22)
                .accessibilityHidden(true)
        default:
            Image(systemName: "doc.text")
                .foregroundStyle(.secondary)
                .frame(width: 22, height: 22)
                .accessibilityHidden(true)
        }
    }

    private func taskSymbol(_ status: TaskStatus?) -> String {
        switch status {
        case .active: "clock"
        case .blocked: "minus.circle"
        case .done: "checkmark.circle"
        default: "circle"
        }
    }

    private func taskColor(_ status: TaskStatus?) -> Color {
        switch status {
        case .active: .accentColor
        case .blocked: Color.attention
        default: .secondary
        }
    }

    private func priorityBackground(_ priority: Priority) -> Color {
        switch priority {
        case .urgent: Color.attention
        case .high: Color.attentionSoft
        case .medium: Color.accentColor.opacity(0.16)
        case .low: Color.secondary.opacity(0.16)
        default: Color.secondary.opacity(0.16)
        }
    }

    private func priorityForeground(_ priority: Priority) -> Color {
        switch priority {
        case .urgent: Color.attentionSoft
        case .high: Color.attention
        case .medium: Color.accentColor
        case .low: Color.secondary
        default: Color.secondary
        }
    }
}
