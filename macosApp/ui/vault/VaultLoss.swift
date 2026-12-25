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

    var title: String { link == nil ? "Delete “\(name)” permanently?" : "Disconnect “\(name)”?" }
    var text: String {
        if let link {
            return "This vault will be removed from the list. Files remain unchanged in \(link.shown). To reconnect it, choose \"Open Vault…\" and select that folder."
                + (drafts == 0 ? "" : " Unsaved drafts (\(drafts)) stay on this Mac and reappear with it.")
        }
        guard let contents else { return "Contents cannot be read, so it is unknown what will be erased. This cannot be undone." }
        return "The following will be erased: \(contents.notes) notes, \(contents.drafts) unsaved drafts, \(contents.attachments) attachments, \(contents.trashed) trash entries. This cannot be undone. Folders you imported from or exported to will not be modified."
            + (open ? "" : " Open this vault first to save a copy to a folder.")
    }
}

/// Vaults to disconnect or delete, for the menus.
struct VaultRemoval: View {
    let vaults: VaultController

    var body: some View {
        Menu("Remove Vault") {
            ForEach(vaults.ids, id: \.self) { id in
                Button((vaults.links[id] == nil ? "Delete" : "Disconnect") + " «\(vaults.name(id))»…") { vaults.askRemoval(id) }
            }
        }.disabled(vaults.ids.isEmpty || vaults.busy)
    }
}
