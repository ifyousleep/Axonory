import SwiftUI
import VaultCore

/// The same choices in the sidebar and in the File menu.
struct Vaults: View {
    let editor: Editor

    private func row(_ title: String, _ key: String, _ selection: Selection) -> some View {
        let open = editor.session.vault == key
        return Toggle(title, isOn: Binding(get: { open }, set: { _ in editor.vaults.select(selection) }))
    }

    var body: some View {
        ForEach(editor.vaults.ids, id: \.self) { id in row(title(id), id, .working(id)) }
        Divider()
        Menu("More Options") {
            row(localized("Demo"), Place.demo, .demo)
            Button("Create Sample Tasks") { editor.vaults.select(.sample) }
            Button("Import Folder Copy…") { editor.vaults.choose() }
        }
    }

    /// Two folders may have the same name.
    private func title(_ id: String) -> String {
        let name = editor.vaults.name(id)
        guard let link = editor.vaults.links[id], editor.vaults.ids.contains(where: { $0 != id && editor.vaults.name($0) == name }) else {
            return name
        }
        return "\(name) — \(link.shown)"
    }
}

/// The ways to a vault in a folder of the user, in the sidebar and in the File menu.
struct VaultCommands: View {
    let editor: Editor
    var shortcuts = false

    var body: some View {
        Button("New Vault…") { editor.vaults.create() }
        Button("Open Vault…") { editor.vaults.open() }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("o") : nil)
        Button("Create Backup…") { editor.vaults.backup.create() }.disabled(!editor.session.working || editor.busy)
        Button("Restore Backup…") { editor.vaults.backup.restore() }.disabled(editor.busy)
        if editor.session.working, editor.session.location == nil {
            Button("Save Copy to Folder…") { editor.vaults.create(copy: true) }.disabled(!editor.writer.clean)
        }
        if let url = editor.session.location {
            Button("Show in Finder") { NSWorkspace.shared.activateFileViewerSelecting([url]) }
        }
    }
}
