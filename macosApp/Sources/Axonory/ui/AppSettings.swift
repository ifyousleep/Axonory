import SwiftUI

struct AppSettings: View {
    @AppStorage("textSize") private var size = TextSize.normal
    @Environment(DriveAuth.self) private var drive

    var body: some View {
        SwiftUI.Form {
            LabeledContent("Appearance") {
                Link(
                    "Open System Settings…", destination: URL(string: "x-apple.systempreferences:com.apple.Appearance-Settings.extension")!)
            }
            Section {
                LabeledContent("Editor Text Size") {
                    Text(localized("%d pt", Int(size))).monospacedDigit()
                }
                HStack {
                    TextSizeCommands()
                }
                .buttonStyle(.bordered)
            }
            DriveSettingsSection(drive: drive)
            if drive.available { EncryptedDriveSection(drive: drive) }
            if !drive.status.isEmpty {
                Section { Text(driveStatusText(drive.status)) }
            }
        }
        .formStyle(.grouped)
        .frame(width: 480)
        .fixedSize(horizontal: false, vertical: true)
        .task { await drive.restore() }
    }
}

private struct DriveSettingsSection: View {
    @Bindable var drive: DriveAuth
    @State private var confirmRevoke = false

    var body: some View {
        Section("Experimental, test accounts only") {
            Text(
                "Synthetic test objects only. The ones in this section are not encrypted. Do not use a real vault or a non-test Google account."
            )
            .foregroundStyle(.secondary)
            if !drive.available {
                Text("Drive sign-in is unavailable because no macOS Client ID is configured.")
            } else {
                HStack {
                    Button("Sign in to Drive") { drive.signIn() }
                        .disabled(drive.busy || drive.signedIn)
                    Button("Sign out of Drive") { drive.signOut() }
                        .disabled(drive.busy || !drive.signedIn)
                    Button(drive.canRetryRevoke ? "Retry revoke Google access" : "Revoke Google access") {
                        confirmRevoke = true
                    }
                    .disabled(drive.busy || (!drive.signedIn && !drive.canRetryRevoke))
                    Button("Upload and read a test note") {
                        Task { await drive.roundTrip() }
                    }
                    .disabled(drive.busy || !drive.signedIn)
                }
                HStack {
                    Button("Leave a test note for the other device") {
                        Task { await drive.leaveTestNote() }
                    }
                    .disabled(drive.busy || !drive.signedIn)
                    Button("Read test note from the other device") {
                        Task { await drive.readOtherTestNote() }
                    }
                    .disabled(drive.busy || !drive.signedIn)
                    Button("Delete all test notes") {
                        Task { await drive.deleteTestNotes() }
                    }
                    .disabled(drive.busy || !drive.signedIn)
                }
                if drive.persistence == .memory && drive.signedIn {
                    Text("The refresh token is only in memory. Sign in again after relaunch.")
                        .foregroundStyle(.secondary)
                }
                Text("Sign out clears this Mac only. Revoke Google access removes the grant for this Google Cloud project.")
                    .foregroundStyle(.secondary)
                if drive.earlierAccess {
                    Text("Access of the Google account used before may still be active.")
                    if drive.canRetryEarlierRevoke {
                        Button("Retry revoking earlier access") { Task { await drive.retryEarlierRevoke() } }
                            .disabled(drive.busy)
                    } else {
                        Text("It may be the account you use now. To retry the revocation, sign out first.")
                            .foregroundStyle(.secondary)
                    }
                }
                if drive.canRetryKeychainDelete {
                    Button("Retry removing saved sign-in") { drive.retryKeychainDelete() }
                        .disabled(drive.busy)
                }
            }
        }
        .confirmationDialog(
            "Revoke Google access?",
            isPresented: $confirmRevoke,
            titleVisibility: .visible
        ) {
            Button("Revoke Google access", role: .destructive) {
                Task { await drive.revokeAccess() }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(
                "This revokes Axonory’s Google access for this account. It affects every device and client of this Google Cloud project. The local session on this Mac will be cleared either way."
            )
        }
    }
}

func driveStatusText(_ status: String) -> String {
    switch status {
    case "ok": localized("The test note was uploaded and read back.")
    case "revoked": localized("Access revoked.")
    case "revoke_unconfirmed":
        localized(
            "Revocation was not confirmed. The local session was cleared, but the Google grant may still be active. Retry when the network is available."
        )
    case "authorization", "signed_out": localized("Sign in again to continue.")
    case "earlier_revoke_unconfirmed":
        localized("Revocation of the earlier access was not confirmed. Retry when the network is available.")
    case "offline", "TRANSIENT": localized("Could not reach Google. Try again when the network is available.")
    case "busy": localized("Wait for the current action to finish and try again.")
    case "draft_failed": localized("The open draft could not be saved. The Drive test was not started.")
    case "unavailable": localized("Drive sign-in is unavailable because no macOS Client ID is configured.")
    case "memory": localized("The refresh token is only in memory. Sign in again after relaunch.")
    case "keychain_delete_failed": localized("Could not remove saved sign-in from Keychain.")
    case "keychain_read_failed": localized("Could not read saved sign-in from Keychain.")
    case "keychain_save_unknown":
        localized(
            "Could not confirm whether the refresh token was saved to Keychain. The session is only in memory until that is confirmed."
        )
    case "none": localized("No synthetic test note from the other device was found.")
    default:
        if status.hasPrefix("left:") {
            localized("Left a synthetic test note: %@", String(status.dropFirst(5)))
        } else if status.hasPrefix("read:") {
            localized("Read the other device’s test note: %@", String(status.dropFirst(5)))
        } else if status.hasPrefix("deleted:") {
            localized("Deleted synthetic test notes: %@", String(status.dropFirst(8)))
        } else {
            encryptedStatusText(status) ?? localized("The Drive test did not finish. Try again.")
        }
    }
}

struct TextSizeCommands: View {
    var shortcuts = false
    @AppStorage("textSize") private var size = TextSize.normal

    var body: some View {
        Button("Larger Text") { size = TextSize.larger(size) }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("+") : nil)
            .disabled(size >= TextSize.range.upperBound)
        Button("Smaller Text") { size = max(size - 1, TextSize.range.lowerBound) }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("-") : nil)
            .disabled(size <= TextSize.range.lowerBound)
        Button("Default Size") { size = TextSize.normal }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("0") : nil).disabled(size == TextSize.normal)
    }
}
