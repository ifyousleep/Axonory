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
            if search.working { SearchFilters(search: search) { queryFocused = true } }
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
                            PriorityBadge(priority: priority)
                        }
                        if hit.invalid {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .role(.caption)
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
            StatusGlyph(status: hit.status).frame(width: 22, height: 22)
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
}
