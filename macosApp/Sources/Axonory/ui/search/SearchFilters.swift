import SwiftUI
import VaultCore

/// The kinds have a line of their own: next to the other filters their words do not fit in every language.
struct SearchFilters: View {
    let search: SearchController
    /// Typing goes on after every choice.
    let chosen: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: Space.s) {
            HStack(spacing: Space.xs) {
                kind(nil, localized("All"))
                kind(.project, localized("Projects"))
                kind(.task, localized("Tasks"))
                kind(.note, localized("Notes"))
                kind(.inbox, localized("Inbox"))
            }
            HStack(spacing: Space.m) {
                ViewThatFits(in: .horizontal) {  // a long project name is shortened
                    project.fixedSize()
                    project
                }
                Group {
                    open
                    order
                }.fixedSize().layoutPriority(1)
                Spacer(minLength: 0)
                if search.hasFilters || !search.query.isEmpty {
                    Button(localized("Reset")) {
                        search.clear()
                        chosen()
                    }
                    .buttonStyle(.link).controlSize(.small).fixedSize().layoutPriority(1)
                }
            }
        }
        .padding(.horizontal, Space.l)
        .padding(.bottom, Space.s)
    }

    private func kind(_ kind: SearchKind?, _ title: String) -> some View {
        let selected = search.filter.kind == kind
        return Button(title) {
            search.setKind(kind)
            chosen()
        }
        .buttonStyle(.plain)
        .role(.caption).fontWeight(selected ? .semibold : .regular)
        .lineLimit(1).fixedSize()
        .padding(.horizontal, Space.s)
        .padding(.vertical, 3)
        .background(selected ? Color.accentColor.opacity(0.18) : Color.clear, in: Capsule())
        .foregroundStyle(selected ? Color.accentColor : Color.secondary)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private var project: some View {
        Menu {
            Button(localized("All projects")) {
                search.setProject(nil)
                chosen()
            }
            if !search.projects.isEmpty { Divider() }
            ForEach(search.projects, id: \.self) { project in
                Button {
                    search.setProject(project)
                    chosen()
                } label: {
                    HStack {
                        Text(verbatim: project)
                        if search.filter.project == project { Image(systemName: "checkmark") }
                    }
                }
            }
        } label: {
            Text(verbatim: search.filter.project ?? localized("All projects")).role(.caption).lineLimit(1)
        }
        .menuStyle(.borderlessButton)
        .accessibilityLabel(localized("Filter by project"))
    }

    private var open: some View {
        Toggle(
            localized("Open only"),
            isOn: Binding(
                get: { search.filter.openOnly },
                set: {
                    search.setOpenOnly($0)
                    chosen()
                })
        )
        .toggleStyle(.checkbox).controlSize(.small)
    }

    private var order: some View {
        Menu {
            sort(.relevance, localized("Relevance"))
            sort(.title, localized("By title"))
            sort(.path, localized("Path"))
        } label: {
            Text(verbatim: title(search.sort)).role(.caption)
        }
        .menuStyle(.borderlessButton)
        .accessibilityLabel(localized("Sort results"))
    }

    private func sort(_ sort: SearchSort, _ label: String) -> some View {
        Button {
            search.setSort(sort)
            chosen()
        } label: {
            HStack {
                Text(verbatim: label)
                if search.sort == sort { Image(systemName: "checkmark") }
            }
        }
    }

    private func title(_ sort: SearchSort) -> String {
        switch sort {
        case .title: localized("By title")
        case .path: localized("Path")
        default: localized("Relevance")
        }
    }
}
