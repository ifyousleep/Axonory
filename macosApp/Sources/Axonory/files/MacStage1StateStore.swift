import Foundation
import VaultCore

/// Atomic app-private file store for Stage 1 synthetic `ax1p.` retry state only.
/// Stored separately from real vaults, `SBV3`, `AXB1`, and OAuth tokens.
final class MacStage1StateStore: Stage1StateStore, @unchecked Sendable {
    private let fileURL: URL?

    init(fileURL: URL? = nil) {
        self.fileURL = fileURL ?? (try? VaultFiles.support().appendingPathComponent("stage1-drive-state.json"))
    }

    func load() -> Stage1StateLoad {
        guard let fileURL else { return Stage1StateLoad.companion.failed() }
        var isDir: ObjCBool = false
        guard FileManager.default.fileExists(atPath: fileURL.path, isDirectory: &isDir) else {
            return Stage1StateLoad.companion.absent()
        }
        guard !isDir.boolValue else { return Stage1StateLoad.companion.failed() }
        do {
            let text = try String(contentsOf: fileURL, encoding: .utf8)
            return Stage1StateLoad.companion.loaded(serialized: text)
        } catch {
            return Stage1StateLoad.companion.failed()
        }
    }

    func save(serialized: String) -> Bool {
        guard let fileURL else { return false }
        let folder = fileURL.deletingLastPathComponent()
        do {
            try FileManager.default.createDirectory(
                at: folder,
                withIntermediateDirectories: true,
                attributes: [.posixPermissions: 0o700]
            )
            try Data(serialized.utf8).write(to: fileURL, options: .atomic)
            return true
        } catch {
            return false
        }
    }

    func clear() {
        guard let fileURL else { return }
        try? FileManager.default.removeItem(at: fileURL)
    }
}
