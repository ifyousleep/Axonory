import SwiftUI
import VaultCore

/// A note on its way to the trash. Cards of a project never go with it.
struct Removing: Identifiable {
    let version: Version
    let title: String
    let impact: Impact?
    var id: String { version.revision }
}

/// A vault that leaves the list. Only a private one takes its contents along.
struct VaultLoss {
    let id: String
    let name: String
    let link: FolderLink?
    let contents: Contents?
    let drafts: Int
    let open: Bool

    var title: String { link == nil ? "Удалить «\(name)» навсегда?" : "Отключить «\(name)»?" }
    var text: String {
        if let link {
            return "Хранилище исчезнет из списка. Файлы не изменятся и останутся в папке \(link.shown). Чтобы вернуть его, выберите «Открыть хранилище…» и укажите эту папку."
                + (drafts == 0 ? "" : " Несохранённые черновики (\(drafts)) останутся на этом Mac и появятся вместе с ним.")
        }
        guard let contents else { return "Содержимое не читается, поэтому неизвестно, что будет стёрто. Вернуть его будет нельзя." }
        return "Будут стёрты заметки: \(contents.notes), несохранённые черновики: \(contents.drafts), вложения: \(contents.attachments), записи в корзине: \(contents.trashed). Вернуть их будет нельзя. Папки, из которых вы импортировали или куда экспортировали, не изменятся."
            + (open ? "" : " Чтобы сохранить копию в папке, сначала откройте это хранилище.")
    }
}

/// The question before a note or a project goes to the trash.
struct DeleteSheet: View {
    @ObservedObject var editor: Editor
    let shown: Removing
    @State private var target: Int?

    var body: some View {
        let impact = shown.impact.flatMap { $0.cards > 0 ? $0 : nil }
        let targets = impact?.targets ?? []
        VStack(alignment: .leading, spacing: 14) {
            Text("Удалить «\(shown.title)»?").font(.headline).lineLimit(3).accessibilityAddTraits(.isHeader)
            Text(impact?.summary ?? "Файл переместится в корзину этого хранилища. Вернуть его можно в разделе «Корзина».")
                .fixedSize(horizontal: false, vertical: true)
            if !targets.isEmpty {
                ValueRow(title: "Карточки") {
                    PopUp(label: "Карточки", titles: ["Оставить как есть"] + targets.map { "Перенести в «\($0.project ?? "")»" },
                          selected: target.map { $0 + 1 } ?? 0) { target = $0 == 0 ? nil : $0 - 1 }
                }.grouped()
                if target == nil {
                    Text("Задачи останутся в проекте без описания.").font(.callout).foregroundStyle(.secondary)
                }
            }
            HStack {
                Spacer()
                Button("Отмена", role: .cancel) { editor.trash.removing = nil }.keyboardShortcut(.cancelAction)
                Button(target == nil ? "Переместить в корзину" : "Перенести и удалить") {
                    editor.trash.delete(moving: target.map { targets[$0] })
                }.keyboardShortcut(.defaultAction)
            }
        }
        .padding(20).frame(width: 420).disabled(editor.busy)
    }
}

/// Every question of a deletion except the sheet, which offers a choice.
struct Farewells: ViewModifier {
    @ObservedObject var editor: Editor

    func body(content: Content) -> some View {
        content
            .sheet(item: editor.trash.bind(\.removing)) { DeleteSheet(editor: editor, shown: $0) }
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
            .alert("Удалить «\(editor.trash.purging?.displayTitle ?? "")» навсегда?",
                   isPresented: Binding(get: { editor.trash.purging != nil }, set: { if !$0 { editor.trash.purging = nil } }),
                   presenting: editor.trash.purging) { item in
                Button("Удалить навсегда", role: .destructive) { editor.trash.purge(item) }
                Button("Отмена", role: .cancel) {}
            } message: { _ in Text("Текст и его предыдущая версия будут стёрты. Вернуть их будет нельзя.") }
    }
}

/// Vaults to disconnect or delete, for the menus.
struct VaultRemoval: View {
    @ObservedObject var editor: Editor

    var body: some View {
        Menu("Убрать хранилище") {
            ForEach(editor.vaults.ids, id: \.self) { id in
                Button((editor.vaults.links[id] == nil ? "Удалить" : "Отключить") + " «\(editor.vaults.name(id))»…") { editor.vaults.askRemoval(id) }
            }
        }.disabled(editor.vaults.ids.isEmpty || editor.busy)
    }
}

extension Trashed {
    var date: String { Date(timeIntervalSince1970: Double(removed) / 1000).formatted(date: .abbreviated, time: .omitted) }
}

struct TrashItems: View {
    let item: Trashed
    @ObservedObject var editor: Editor

    var body: some View {
        Button("Восстановить") { editor.trash.restore(item) }.disabled(editor.busy || item.damaged)
        Button("Удалить навсегда…") { editor.trash.purging = item }.disabled(editor.busy)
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
    @ObservedObject var editor: Editor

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
                    Button("Восстановить") { editor.trash.restore(item) }.buttonStyle(.borderedProminent).disabled(item.damaged)
                    Button("Удалить навсегда…") { editor.trash.purging = item }
                }.disabled(editor.busy)
            }.padding(24).frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}
