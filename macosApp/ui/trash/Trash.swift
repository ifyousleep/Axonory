import SwiftUI
import VaultCore

extension Removing: @retroactive Identifiable {
    public var id: String { version.revision }
}

/// The question before a note or a project goes to the trash.
struct DeleteSheet: View {
    let trash: TrashHeld
    let shown: Removing
    let busy: Bool

    var body: some View {
        let impact = shown.impact.flatMap { $0.cards > 0 ? $0 : nil }
        let targets = impact?.targets ?? []
        let target = targets.firstIndex { $0.version == shown.target }
        VStack(alignment: .leading, spacing: 14) {
            Text("Удалить «\(shown.note.displayTitle)»?").font(.headline).lineLimit(3).accessibilityAddTraits(.isHeader)
            Text(impact?.summary ?? "Файл переместится в корзину этого хранилища. Вернуть его можно в разделе «Корзина».")
                .fixedSize(horizontal: false, vertical: true)
            if !targets.isEmpty {
                ValueRow(title: "Карточки") {
                    PopUp(label: "Карточки", titles: ["Оставить как есть"] + targets.map { "Перенести в «\($0.project ?? "")»" },
                          selected: target.map { $0 + 1 } ?? 0) { trash.send(TrashIntentAim(target: $0 == 0 ? nil : targets[$0 - 1].version)) }
                }.grouped()
                if target == nil {
                    Text("Задачи и заметки останутся в проекте без описания.").font(.callout).foregroundStyle(.secondary)
                }
            }
            HStack {
                Spacer()
                Button("Отмена", role: .cancel) { trash.send(TrashIntentKeep.shared) }.keyboardShortcut(.cancelAction)
                Button(target == nil ? "Переместить в корзину" : "Перенести и удалить") {
                    trash.send(TrashIntentDelete.shared)
                }.keyboardShortcut(.defaultAction)
            }
        }
        .padding(20).frame(width: 420).disabled(busy)
    }
}

/// Every question of a deletion except the sheet, which offers a choice.
struct Farewells: ViewModifier {
    let editor: Editor

    func body(content: Content) -> some View {
        content
            .sheet(item: Binding(get: { editor.trash.state.removing }, set: { if $0 == nil { editor.trash.send(TrashIntentKeep.shared) } })) {
                DeleteSheet(trash: editor.trash, shown: $0, busy: editor.busy)
            }
            .alert(editor.vaults.loss?.title ?? "", isPresented: Binding(get: { editor.vaults.loss != nil }, set: { if !$0 { editor.vaults.loss = nil } }),
                   presenting: editor.vaults.loss) { loss in
                if loss.link == nil {
                    Button("Удалить навсегда", role: .destructive) { editor.vaults.remove(loss) }
                    if loss.open, loss.contents != nil {
                        Button("Сохранить копию в папке…") { DispatchQueue.main.async { editor.vaults.create(copy: true) } }
                    }
                } else {
                    Button("Отключить") { editor.vaults.remove(loss) }
                }
                Button("Отмена", role: .cancel) {}
            } message: { Text($0.text) }
            .alert("Удалить «\(editor.trash.state.purging?.displayTitle ?? "")» навсегда?",
                   isPresented: Binding(get: { editor.trash.state.purging != nil }, set: { if !$0 { editor.trash.send(TrashIntentKeep.shared) } }),
                   presenting: editor.trash.state.purging) { item in
                Button("Удалить навсегда", role: .destructive) { editor.trash.send(TrashIntentPurge(item: item)) }
                Button("Отмена", role: .cancel) {}
            } message: { _ in Text("Текст и его предыдущая версия будут стёрты. Вернуть их будет нельзя.") }
    }
}

extension Trashed {
    var date: String { Date(timeIntervalSince1970: Double(removed) / 1000).formatted(date: .abbreviated, time: .omitted) }
}

struct TrashItems: View {
    let item: Trashed
    let trash: TrashHeld
    let busy: Bool

    var body: some View {
        Button("Восстановить") { trash.send(TrashIntentRestore(item: item)) }.disabled(busy || item.damaged)
        Button("Удалить навсегда…") { trash.send(TrashIntentAskPurge(item: item)) }.disabled(busy)
    }
}

struct TrashRow: View {
    let item: Trashed

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(verbatim: item.displayTitle).fontWeight(.medium).lineLimit(1)
            Text("\(item.kind) · удалено \(item.date)").font(.callout).foregroundStyle(.secondary).lineLimit(1)
        }.padding(.vertical, 5).accessibilityElement(children: .combine)
    }
}

struct TrashCard: View {
    let item: Trashed
    let trash: TrashHeld
    let busy: Bool

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text(verbatim: item.displayTitle).font(.title.weight(.semibold)).textSelection(.enabled).accessibilityAddTraits(.isHeader)
                Text(verbatim: "\(item.kind) · удалено \(item.date)\n\(item.path)").foregroundStyle(.secondary).textSelection(.enabled)
                if item.damaged {
                    Notice(title: "Восстановить нельзя", text: "Текст не читается или изменён вне приложения.") {}
                } else {
                    Text("Файл лежит в корзине, пока вы не удалите его навсегда.")
                }
                HStack(spacing: 12) {
                    Button("Восстановить") { trash.send(TrashIntentRestore(item: item)) }.buttonStyle(.borderedProminent).disabled(item.damaged)
                    Button("Удалить навсегда…") { trash.send(TrashIntentAskPurge(item: item)) }
                }.disabled(busy)
            }.padding(24).frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}
