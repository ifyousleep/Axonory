import Foundation
import VaultCore

/// Atomic app-private file store for Stage 1 synthetic `ax1p.` retry state only.
/// Stored separately from real vaults, `SBV3`, `AXB1`, and OAuth tokens.
final class MacStage1StateStore: Stage1StateStore, @unchecked Sendable {
    private let fileURL: URL?

    init(fileURL: URL? = nil) {
        self.fileURL = fileURL ?? (try? VaultFiles.support().appendingPathComponent("stage1-drive-state.json"))
    }

    func load() -> String? {
        guard let fileURL else { return nil }
        return try? String(contentsOf: fileURL, encoding: .utf8)
    }

    func save(serialized: String) {
        guard let fileURL else { return }
        let folder = fileURL.deletingLastPathComponent()
        try? FileManager.default.createDirectory(
            at: folder,
            withIntermediateDirectories: true,
            attributes: [.posixPermissions: 0o700]
        )
        try? Data(serialized.utf8).write(to: fileURL, options: .atomic)
    }

    func clear() {
        guard let fileURL else { return }
        try? FileManager.default.removeItem(at: fileURL)
    }
}
