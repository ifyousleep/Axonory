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

    var title: String { link == nil ? localized("Delete “%@” permanently?", name) : localized("Disconnect “%@”?", name) }
    var text: String {
        if let link {
            return localized(
                "This vault will be removed from the list. Files remain unchanged in %@. To reconnect it, choose “Open Vault…” and select that folder.",
                link.shown)
                + (drafts == 0 ? "" : localized(" Unsaved drafts (%d) stay on this Mac and reappear with it.", drafts))
        }
        guard let contents else {
            return localized("Contents cannot be read, so it is unknown what will be erased. This cannot be undone.")
        }
        return localized(
            "The following will be erased: %d notes, %d unsaved drafts, %d attachments, %d trash entries. This cannot be undone. Folders you imported from or exported to will not be modified.",
            Int(contents.notes), Int(contents.drafts), Int(contents.attachments), Int(contents.trashed))
            + (open ? "" : localized(" Open this vault first to save a copy to a folder."))
    }
}

/// Vaults to disconnect or delete, for the menus.
struct VaultRemoval: View {
    let vaults: VaultController

    var body: some View {
        Menu("Remove Vault") {
            ForEach(vaults.ids, id: \.self) { id in
                Button(
                    vaults.links[id] == nil
                        ? localized("Delete “%@”…", vaults.name(id))
                        : localized("Disconnect “%@”…", vaults.name(id))
                ) {
                    vaults.askRemoval(id)
                }
            }
        }.disabled(vaults.ids.isEmpty || vaults.busy)
    }
}
