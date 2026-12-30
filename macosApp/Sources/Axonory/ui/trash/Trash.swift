import SwiftUI
import VaultCore

private struct RemovingItem: Identifiable {
    let removing: Removing
    var id: String { removing.version.revision }
}

/// The question before a note or a project goes to the trash.
struct DeleteSheet: View {
    let trash: TrashHeld
    let shown: Removing
    let held: Bool

    var body: some View {
        let impact = shown.impact.flatMap { $0.cards > 0 ? $0 : nil }
        let targets = impact?.targets ?? []
        let target = targets.firstIndex { $0.version == shown.target }
        VStack(alignment: .leading, spacing: Space.m) {
            Text(localized("Delete “%@”?", shown.note.displayTitle)).role(.section).lineLimit(3).accessibilityAddTraits(.isHeader)
            Text(impact?.summary ?? localized("The file will be moved to this vault’s trash. You can restore it from Trash."))
                .fixedSize(horizontal: false, vertical: true)
            if !targets.isEmpty {
                ValueRow(title: localized("Cards")) {
                    PopUp(
                        label: localized("Cards"),
                        titles: [localized("Leave as Is")] + targets.map { localized("Move to “%@”", $0.project ?? "") },
                        selected: target.map { $0 + 1 } ?? 0
                    ) { trash.send(TrashIntentAim(target: $0 == 0 ? nil : targets[$0 - 1].version)) }
                }.grouped()
                if target == nil {
                    Text("Tasks and notes stay in the project without a description.").role(.caption).foregroundStyle(.secondary)
                }
            }
            HStack {
                Spacer()
                Button("Cancel", role: .cancel) { trash.send(TrashIntentKeep.shared) }.keyboardShortcut(.cancelAction)
                Button(target == nil ? localized("Move to Trash") : localized("Move and Delete")) {
                    trash.send(TrashIntentDelete.shared)
                }.keyboardShortcut(.defaultAction)
            }
        }
        .padding(Space.l).frame(width: 420).disabled(held)
    }
}

/// Every question of a deletion except the sheet, which offers a choice.
struct DeletionDialogs: ViewModifier {
    let editor: Editor

    func body(content: Content) -> some View {
        content
            .sheet(
                item: Binding(
                    get: { editor.trash.state.removing.map(RemovingItem.init) },
                    set: { if $0 == nil { editor.trash.send(TrashIntentKeep.shared) } }
                )
            ) { item in
                DeleteSheet(trash: editor.trash, shown: item.removing, held: editor.held)
            }
            .alert(
                editor.vaults.loss?.title ?? "",
                isPresented: Binding(get: { editor.vaults.loss != nil }, set: { if !$0 { editor.vaults.loss = nil } }),
                presenting: editor.vaults.loss
            ) { loss in
                if loss.link == nil {
                    Button("Delete Permanently", role: .destructive) { editor.vaults.remove(loss) }
                    if loss.open, loss.contents != nil {
                        Button("Save Copy to Folder…") { DispatchQueue.main.async { editor.vaults.create(copy: true) } }
                    }
                } else {
                    Button("Disconnect") { editor.vaults.remove(loss) }
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text($0.text)
            }
            .alert(
                localized("Delete “%@” permanently?", editor.trash.state.purging?.displayTitle ?? ""),
                isPresented: Binding(
                    get: { editor.trash.state.purging != nil }, set: { if !$0 { editor.trash.send(TrashIntentKeep.shared) } }),
                presenting: editor.trash.state.purging
            ) { item in
                Button("Delete Permanently", role: .destructive) { editor.trash.send(TrashIntentPurge.shared) }
                Button("Cancel", role: .cancel) {}
            } message: { _ in
                Text("The text and its previous version will be erased. This cannot be undone.")
            }
    }
}

extension Trashed {
    var date: String { Date(timeIntervalSince1970: Double(removed) / 1000).formatted(date: .abbreviated, time: .omitted) }
}

struct TrashItems: View {
    let item: Trashed
    let trash: TrashHeld
    let held: Bool

    var body: some View {
        Button("Restore") { trash.send(TrashIntentRestore(item: item)) }.disabled(held || item.damaged)
        Button("Delete Permanently…") { trash.send(TrashIntentAskPurge(item: item)) }.disabled(held)
    }
}

struct TrashRow: View {
    let item: Trashed

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(verbatim: item.displayTitle).role(.row).lineLimit(1)
            Text(verbatim: localized("%@ · deleted %@", item.kind, item.date)).role(.caption).foregroundStyle(.secondary).lineLimit(1)
        }.padding(.vertical, Space.row).accessibilityElement(children: .combine)
    }
}

struct TrashCard: View {
    let item: Trashed
    let trash: TrashHeld
    let held: Bool

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Space.l) {
                Text(verbatim: item.displayTitle).role(.title).textSelection(.enabled).accessibilityAddTraits(.isHeader)
                Text(verbatim: localized("%@ · deleted %@", item.kind, item.date) + "\n\(item.path)").foregroundStyle(.secondary)
                    .textSelection(.enabled)
                if item.damaged {
                    Notice(
                        title: localized("Cannot Restore"), text: localized("Text is unreadable or modified outside the app."),
                        tone: .danger
                    ) {}
                } else {
                    Text("Files stay in Trash until you delete them permanently.")
                }
                HStack(spacing: Space.m) {
                    Button("Restore") { trash.send(TrashIntentRestore(item: item)) }.buttonStyle(.borderedProminent).disabled(item.damaged)
                    Button("Delete Permanently…") { trash.send(TrashIntentAskPurge(item: item)) }
                }.disabled(held)
            }.padding(Space.xl).frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}
