import SwiftUI
import VaultCore

/// Only settings and position outlive the board. No task snapshot is held by a previous project.
@MainActor @Observable final class BacklogSettings {
    var filter = BacklogFilter(status: nil, priority: .all)
    var expanded = false
    let position = ScrollOffset()

    func select(status: TaskStatus?) {
        filter = BacklogFilter(status: status, priority: filter.priority)
        if status == .done { expanded = true }
    }

    func select(priority: PriorityFilter) {
        filter = BacklogFilter(status: filter.status, priority: priority)
    }

    func reset() { filter = BacklogFilter(status: nil, priority: .all) }
}

@MainActor final class BacklogPlaces {
    private struct Key: Hashable {
        let vault: Exact
        let project: Exact
    }
    private var places = [Key: BacklogSettings]()
    private var current: Key?

    /// Stop observing the old native list before SwiftUI replaces or resets it.
    func show(vault: String?, project: Exact?) {
        let next: Key? = if let vault, let project { Key(vault: Exact(vault), project: project) } else { nil }
        guard current != next else { return }
        if let current { places[current]?.position.leave() }
        current = next
        if let next { settings(vault: next.vault.text, project: next.project).position.enter() }
    }

    func settings(vault: String, project: Exact) -> BacklogSettings {
        let key = Key(vault: Exact(vault), project: project)
        if let known = places[key] { return known }
        let made = BacklogSettings()
        places[key] = made
        return made
    }
}

struct BacklogControls: View {
    let settings: BacklogSettings
    let rows: BacklogRows

    private var status: some View {
        let selected = settings.filter.status
        return Menu {
            Toggle("All statuses", isOn: Binding(get: { selected == nil }, set: { _ in settings.select(status: nil) }))
            Divider()
            ForEach(TaskStatus.all, id: \.token) { value in
                Toggle(isOn: Binding(get: { selected == value }, set: { _ in settings.select(status: value) })) {
                    Choice(title: value.caption, sign: Glyph.of(value))
                }
            }
        } label: {
            Text(selected?.caption ?? localized("Status"))
        }
        .accessibilityLabel("Status").accessibilityValue(selected?.caption ?? localized("All statuses"))
    }

    private func title(_ choice: PriorityFilter) -> String {
        if let level = choice.level { return level.caption }
        return choice == .all ? localized("All priorities") : localized("No Priority")
    }

    private var priority: some View {
        let selected = settings.filter.priority
        let choices: [PriorityFilter] = [.all, .urgent, .high, .medium, .low, .none]
        return Menu {
            ForEach(choices, id: \.self) { value in
                Toggle(isOn: Binding(get: { selected == value }, set: { _ in settings.select(priority: value) })) {
                    if value == .all { Text(verbatim: title(value)) } else { Choice(title: title(value), sign: Glyph.of(value.level)) }
                }
            }
        } label: {
            Text(selected == .all ? localized("Priority") : selected.level?.token ?? localized("No Priority"))
        }
        .accessibilityLabel("Priority").accessibilityValue(title(selected))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Space.xs) {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: Space.s) {
                    status
                    priority
                }.fixedSize()
                VStack(alignment: .leading, spacing: Space.xs) {
                    status
                    priority
                }
            }
            // Without a filter the heads of the lists count the rows.
            if rows.filter.active {
                HStack(spacing: Space.s) {
                    Text(localized("Tasks: %d of %d", rows.count, rows.total)).monospacedDigit().foregroundStyle(.secondary)
                    Spacer(minLength: 0)
                    Button("Reset", action: settings.reset).buttonStyle(.link).accessibilityLabel("Reset filters")
                }
            }
        }
        .controlSize(.small).role(.caption).padding(.horizontal, Space.l).padding(.bottom, Space.s)
    }
}
