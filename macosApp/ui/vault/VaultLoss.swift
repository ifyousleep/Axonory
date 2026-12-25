import SwiftUI
import VaultCore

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

/// Vaults to disconnect or delete, for the menus.
struct VaultRemoval: View {
    let editor: Editor

    var body: some View {
        Menu("Убрать хранилище") {
            ForEach(editor.vaults.ids, id: \.self) { id in
                Button((editor.vaults.links[id] == nil ? "Удалить" : "Отключить") + " «\(editor.vaults.name(id))»…") { editor.vaults.askRemoval(id) }
            }
        }.disabled(editor.vaults.ids.isEmpty || editor.busy)
    }
}
