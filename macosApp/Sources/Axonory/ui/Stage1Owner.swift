import VaultCore

/// Bridges Stage1OwnerPort onto the window's existing single Writer and a detached queue.
@MainActor
final class MacStage1Owner: @preconcurrency Stage1OwnerPort {
    private let writer: Writer
    private let desk: WindowDesk
    private let runDetached: @MainActor (@escaping () -> Void, @escaping @MainActor () -> Void) -> Void

    init(
        _ writer: Writer,
        _ desk: WindowDesk,
        runDetached: (@MainActor (@escaping () -> Void, @escaping @MainActor () -> Void) -> Void)? = nil
    ) {
        self.writer = writer
        self.desk = desk
        if let runDetached {
            self.runDetached = runDetached
        } else {
            self.runDetached = { [writer] work, done in
                writer.archive(detached: true, work) { _ in done() }
            }
        }
    }

    var busy: Bool { writer.busy }

    func enter(
        work: @escaping () -> Void,
        done: @escaping () -> Void,
        failed: @escaping (String) -> Void,
        closed: @escaping () -> Void
    ) {
        if writer.busy {
            failed("busy")
            return
        }
        desk.step(
            attempt: .change,
            work: {
                work()
                return Then(cause: nil, show: done)
            },
            failed: { [writer] in
                failed(writer.stuck ? "draft_failed" : "failed")
            }
        )
    }

    func detached(
        work: @escaping () -> Void,
        commit: @escaping () -> Void,
        deliver: @escaping () -> Void,
        closed: @escaping () -> Void
    ) {
        runDetached(work) { [writer] in
            writer.archive(detached: false, commit) { _ in deliver() }
        }
    }

    func recover(work: @escaping () -> Void, done: @escaping () -> Void) {
        writer.archive(detached: false, work) { _ in done() }
    }
}
