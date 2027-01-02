import SwiftUI
import VaultCore

private struct NewKey: Identifiable {
    let use: Stage2KeyUse
    let text: String
    var id: String { text }
}

/// The synthetic exchange of Stage 2, encrypted as ADR 0010 proposes. This Mac keeps its keys in memory only.
struct EncryptedDriveSection: View {
    let drive: DriveAuth
    @State private var shown: NewKey?
    @State private var typing = false

    var body: some View {
        Section("Encrypted test store, experimental") {
            Text(
                "Synthetic notes only, encrypted on this Mac before they are uploaded. Nobody has reviewed this encryption independently, so never use it for real notes."
            )
            .foregroundStyle(.secondary)
            Grid(alignment: .leading) {
                GridRow {
                    Button("Create an encrypted test store") { show(.create) }
                    Button("Enter a recovery key") { typing = true }
                }
                .disabled(!ready)
                GridRow {
                    Button("Leave an encrypted test note") { Task { await drive.leaveSealedNote() } }
                    Button("Read the encrypted test note") { Task { await drive.readSealedNote() } }
                }
                .disabled(!ready)
                GridRow {
                    Button("Change the recovery key") { show(.change) }
                        .help("For a key that did not leak. The encryption key of the store stays the same.")
                    Button("Replace all keys") { show(.replace) }
                        .help("After a leak or a lost device. Encrypts every test note anew.")
                }
                .disabled(!ready)
                GridRow {
                    Button("Delete the encrypted test store") { Task { await drive.deleteSealedStore() } }
                        .disabled(!ready)
                    Button("Forget the key on this Mac") { drive.forgetKeys() }
                        .disabled(drive.busy)
                }
            }
            Text("The key stays in memory until Axonory quits or you sign out. Then the recovery key is needed again.")
                .foregroundStyle(.secondary)
        }
        .sheet(item: $shown) { key in
            NewKeySheet(key: key.text) { Task { await drive.use(key.text, for: key.use) } }
        }
        .sheet(isPresented: $typing) {
            TypedKeySheet { text in Task { await drive.unlock(text) } }
        }
    }

    private var ready: Bool { drive.signedIn && !drive.busy }

    private func show(_ use: Stage2KeyUse) {
        shown = drive.newRecoveryKey(use).map { NewKey(use: use, text: $0) }
    }
}

/// The key is used only after the person says that it is written down.
struct NewKeySheet: View {
    let key: String
    var board = NSPasteboard.general
    let agree: () -> Void
    /// How the last press went, never the key.
    @State private var copied: Bool?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Write down the recovery key").font(.headline)
            Text("It opens the encrypted test store on your other devices. Axonory cannot show or restore it later.")
                .fixedSize(horizontal: false, vertical: true)
            Text(key).font(.title3.monospaced())
            HStack {
                Button("Copy the recovery key") {
                    let done = copyRecoveryKey(key, to: board)
                    copied = done
                    AccessibilityNotification.Announcement(result(done)).post()
                }
                if let copied { Text(result(copied)).foregroundStyle(copied ? Color.secondary : Color.red) }
            }
            HStack {
                Spacer()
                Button("Cancel", role: .cancel) { dismiss() }.keyboardShortcut(.cancelAction)
                Button("I have written it down") {
                    dismiss()
                    agree()
                }
            }
        }
        .padding(20)
        .frame(width: 420)
    }
}

extension NewKeySheet {
    private func result(_ done: Bool) -> String { localized(done ? "Key copied" : "Could not copy the key") }
}

/// The key stays on this Mac: Universal Clipboard would send it to other devices. The second type is the convention of
/// nspasteboard.org that asks clipboard managers not to show or keep a secret.
func copyRecoveryKey(_ key: String, to board: NSPasteboard) -> Bool {
    let item = NSPasteboardItem()
    guard item.setString(key, forType: .string), item.setString("", forType: .concealed) else { return false }
    board.prepareForNewContents(with: .currentHostOnly)
    return board.writeObjects([item])
}

extension NSPasteboard.PasteboardType {
    static let concealed = Self("org.nspasteboard.ConcealedType")
}

struct TypedKeySheet: View {
    let agree: (String) -> Void
    @State private var text = ""
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Enter a recovery key").font(.headline)
            TextField("Recovery key", text: $text)
                .font(.body.monospaced())
                .autocorrectionDisabled()
            Text("27 characters. Case, spaces and hyphens do not matter.").foregroundStyle(.secondary)
            HStack {
                Spacer()
                Button("Cancel", role: .cancel) { dismiss() }.keyboardShortcut(.cancelAction)
                Button("Open the store") {
                    dismiss()
                    agree(text)
                }
                .keyboardShortcut(.defaultAction)
                .disabled(text.allSatisfy(\.isWhitespace))
            }
        }
        .padding(20)
        .frame(width: 420)
    }
}

/// Nil for a result that has no words of its own here.
func encryptedStatusText(_ status: String) -> String? {
    switch status {
    case "key_ready:memory", "key_ready:cached":
        localized("The store is open. The key stays in memory until Axonory quits or you sign out.")
    case "key_changed": localized("The recovery key was changed. The old one no longer opens the store.")
    case "old_key_left":
        localized(
            "The new recovery key works, but the old one could not be removed. Enter the new key again later to finish.")
    case "key_forgotten": localized("The key was removed from this Mac.")
    case "key_needed": localized("Enter the current recovery key first.")
    case "key_typo": localized("This is not a recovery key, or it has a typo.")
    case "key_refused": localized("This recovery key does not open the store.")
    case "key_exists": localized("There is an encrypted store already. Enter its recovery key.")
    case "key_in_use": localized("The store already uses this recovery key.")
    case "key_conflict": localized("The store has conflicting keys. Nothing was changed.")
    case "note_conflict":
        localized("Two encrypted notes have the same ID and different contents. Nothing was deleted.")
    case "several_stores":
        localized(
            "There is more than one encrypted store. Enter the recovery key of each one, then replace all keys, or delete the test store."
        )
    case "no_store": localized("There is no encrypted test store yet.")
    case "store_damaged", "corrupted_object":
        localized("An encrypted object is damaged or is missing. Nothing was changed.")
    case "pending_stale":
        localized(
            "A test note that was not uploaded belongs to a store that is gone. It was discarded. Leave a new one.")
    default: countedStatusText(status)
    }
}

private func countedStatusText(_ status: String) -> String? {
    let texts = [
        ("rotated:", "All keys were replaced. Notes encrypted anew: %@. Enter the new recovery key on your other devices."),
        ("sealed_left:", "Left an encrypted test note: %@"),
        ("sealed_read:", "Decrypted the other device’s test note: %@"),
        ("sealed_deleted:", "Deleted encrypted test objects: %@. The key was removed from this Mac."),
    ]
    guard let (prefix, text) = texts.first(where: { status.hasPrefix($0.0) }) else { return nil }
    return localized(text, String(status.dropFirst(prefix.count)))
}
