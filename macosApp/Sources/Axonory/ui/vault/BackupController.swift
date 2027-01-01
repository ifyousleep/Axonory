import SwiftUI
import VaultCore

@MainActor
@Observable final class BackupController {
    private let session: Session
    private let writer: Writer
    private let inbox: InboxController
    private let owner: VaultSession
    private var stop = Flag()
    private var continuation: (() -> Void)?
    private var closed = false
    private let held: StoreHolder<any BackupIntent, BackupState, KotlinUnit>
    private(set) var result = ""
    private(set) var counts: Contents?
    var state: BackupState { held.state }
    var shown: Bool { state.phase != .closed }

    init(_ session: Session, _ inbox: InboxController, _ owner: VaultSession) {
        (self.session, self.writer, self.inbox, self.owner) = (session, session.writer, inbox, owner)
        held = StoreHolder(BackupStore()) { _ in }
    }

    func close() {
        continuation = nil
        closed = true
        stop.up = true
        held.close()
    }

    func dismiss() {
        guard shown, !closed else { return }
        if state.running { stop.up = true }
        if state.phase == .review {
            continuation = nil
            cancelled()
        }
        held.send(BackupIntentDismiss.shared)
    }

    func create() {
        guard !shown, !writer.busy, session.working, let id = session.vault else { return }
        guard inbox.flush() else {
            writer.message = localized("Could not save the unsent thought.")
            return
        }
        writer.transition { [owner] in
            owner.contents()
        } apply: { [self] contents in
            guard !closed, session.vault == id else { return }
            counts = contents
            held.send(BackupIntentCreate(id: id))
            select(false)
        }
    }

    func restore() {
        guard !shown, !writer.busy else { return }
        held.send(BackupIntentRestore.shared)
    }

    func select(_ enabled: Bool) { held.send(BackupIntentSelect(enabled: enabled)) }

    func choose() {
        let panel = NSOpenPanel()
        let creating = state.source != nil
        panel.canChooseDirectories = creating
        panel.canChooseFiles = !creating
        panel.canCreateDirectories = creating
        panel.message = creating ? localized("Choose a folder for a new AXB1 ZIP.") : localized("Choose an Axonory backup.")
        guard panel.runModal() == .OK, let url = panel.url else { return }
        start(url)
    }

    func start(_ url: URL) {
        guard state.configuring, !closed else { return }
        stop = Flag()
        held.send(BackupIntentStart.shared)
        if let source = state.source {
            let drafts = state.drafts
            run { [owner, stop] in
                guard let cursor = try owner.snapshot(id: source, drafts: drafts, spool: Archive(stop)) else {
                    throw Refusal(text: localized("The active vault changed."))
                }
                return cursor
            } then: {
                self.advance($0, url)
            }
        } else {
            run(detached: true) { [stop] in
                try Archive(stop).load(url)
            } then: {
                self.reviewRestore($0)
            }
        }
    }

    private func advance(_ cursor: VaultSnapshot, _ parent: URL) {
        guard state.source == session.vault else { return cancelled() }
        run {
            let step = cursor.advance()
            if step.omissions.isEmpty { try requireBackup(step.problem) }
            return step
        } then: { [self] step in
            if !step.omissions.isEmpty {
                review(step.omissions) { self.pack(step.confirmIncomplete(), parent) }
            } else if let snapshot = step.snapshot {
                pack(snapshot, parent)
            } else {
                advance(cursor, parent)
            }
        }
    }

    private func review(_ omissions: [BackupOmission], proceed: @escaping () -> Void) {
        if stop.up { return cancelled() }
        continuation = proceed
        held.send(BackupIntentReview(omissions: omissions))
    }

    func confirmIncomplete() {
        guard state.phase == .review, let proceed = continuation else { return }
        continuation = nil
        proceed()
    }

    private func reviewRestore(_ backup: Backup) {
        if backup.omissions.isEmpty { return destination(backup) }
        review(backup.omissions) {
            backup.confirmIncomplete()
            self.destination(backup)
        }
    }

    private func pack(_ snapshot: FrozenBackup, _ parent: URL) {
        held.send(BackupIntentProgress(phase: .packing))
        run(detached: true) { [stop] in
            let output = try Archive(stop)
            try output.pack(snapshot)
            return output
        } then: { [self] output in
            held.send(BackupIntentProgress(phase: .publishing))
            let prefix = snapshot.missing.isEmpty ? "Axonory" : "Axonory-incomplete"
            let target = parent.appendingPathComponent("\(prefix)-\(UUID().uuidString).zip")
            run(detached: true) {
                try output.publish(target)
            } then: {
                self.finish(localized("Backup verified and saved in %@.", target.path))
            }
        }
    }

    private func destination(_ backup: Backup) {
        if !backup.visible { return install(backup, nil) }
        held.send(BackupIntentProgress(phase: .parent))
        let choose: @MainActor () -> Void = { [weak self] in
            guard let self, !self.closed else { return }
            if self.stop.up { return self.cancelled() }
            let panel = NSOpenPanel()
            panel.canChooseDirectories = true
            panel.canChooseFiles = false
            panel.canCreateDirectories = true
            panel.message = localized("Choose a parent for a new vault folder.")
            guard panel.runModal() == .OK, let url = panel.url else { return self.cancelled() }
            self.install(backup, url)
        }
        RunLoop.main.perform { MainActor.assumeIsolated(choose) }
    }

    private func install(_ backup: Backup, _ url: URL?) {
        held.send(BackupIntentProgress(phase: .restoring))
        let how: RestoreAs = state.fork ? .fork : .original
        run { [owner, stop] in
            try VaultFiles.restore(backup, as: how, under: url, owner: owner, stop: stop)
        } then: { target in
            self.finish(
                url == nil
                    ? localized("Private vault restored. Open it from the vault list.") : localized("Vault restored in %@.", target.path))
        }
    }

    private func run<T>(detached: Bool = false, _ work: @escaping () throws -> T, then: @escaping (T) -> Void) {
        guard !closed else { return }
        if stop.up { return cancelled() }
        writer.archive(detached: detached, work) { [self] outcome in
            guard !closed else { return }
            switch outcome {
            case .success(let value): then(value)
            case .failure(let error):
                if stop.up { return cancelled() }
                finish((error as? Refusal)?.text ?? localized("Operation failed. Check free space and permissions."))
            }
        }
    }

    private func cancelled() { finish(localized("Operation cancelled.")) }

    private func finish(_ message: String) {
        result = message
        held.send(BackupIntentFinish.shared)
    }
}
