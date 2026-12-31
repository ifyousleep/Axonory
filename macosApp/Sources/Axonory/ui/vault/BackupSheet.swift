import SwiftUI
import VaultCore

struct BackupSheet: View {
    let controller: BackupController

    private var phase: String {
        switch controller.state.phase {
        case .reading: localized("Reading vault…")
        case .packing: localized("Preparing and checking backup…")
        case .publishing: localized("Saving backup…")
        case .restoring: localized("Restoring vault…")
        case .parent: localized("Choose a parent for a new vault folder.")
        default: localized("Checking backup…")
        }
    }

    var body: some View {
        let state = controller.state
        let create = state.source != nil
        VStack(alignment: .leading, spacing: 16) {
            if state.configuring {
                Text(create ? localized("Create Backup…") : localized("Restore Backup…")).font(.headline)
                if create {
                    if let counts = controller.counts {
                        Text(
                            localized(
                                "Notes: %d · Drafts: %d · Trash: %d · Attachments: %d", counts.notes, counts.drafts, counts.trashed,
                                counts.attachments))
                    }
                    Text(
                        "The ZIP is unencrypted and includes trash and previous versions. Only registered files are included. Register new Markdown files first."
                    )
                    Toggle(
                        "Include private drafts and the unsent thought",
                        isOn: Binding(get: { state.drafts }, set: { value in controller.select(value) }))
                } else {
                    Text("A folder vault needs a new folder. Private vaults stay inside the app. Your current vault stays open.")
                    Toggle(
                        "Make an independent copy with a new vault ID",
                        isOn: Binding(get: { state.fork }, set: { value in controller.select(value) }))
                    if !state.fork { Text("Keep the original ID only to recover a missing vault.") }
                }
            } else if state.running {
                HStack {
                    ProgressView().controlSize(.small)
                    Text(phase)
                }
            } else {
                Text(controller.result).textSelection(.enabled)
            }
            HStack {
                Spacer()
                Button(state.phase == .finished ? localized("Done") : localized("Cancel"), action: controller.dismiss)
                    .keyboardShortcut(.cancelAction)
                if state.configuring {
                    Button(create ? localized("Choose Folder…") : localized("Choose Backup…"), action: controller.choose)
                        .keyboardShortcut(.defaultAction)
                }
            }
        }
        .frame(width: 420).padding(24).interactiveDismissDisabled(state.running)
    }
}
