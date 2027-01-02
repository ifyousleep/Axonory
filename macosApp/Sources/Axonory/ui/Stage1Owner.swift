import VaultCore

/// Bridges Stage1OwnerPort onto the window's existing single Writer and a detached queue.
@MainActor
final class MacStage1Owner: @preconcurrency Stage1OwnerPort {
    private let writer: Writer
    private let desk: WindowDesk
    private let runDetached: @MainActor (@escaping () -> Void, @escaping () -> Void) -> Void

    init(
        _ writer: Writer,
        _ desk: WindowDesk,
        runDetached: (@MainActor (@escaping () -> Void, @escaping () -> Void) -> Void)? = nil
    ) {
        self.writer = writer
        self.desk = desk
        self.runDetached = runDetached ?? { [writer] work, done in
            writer.archive(detached: true, work) { _ in done() }
        }
    }

    var busy: Bool { writer.busy }

    func enter(work: @escaping () -> Void, done: @escaping () -> Void, failed: @escaping () -> Void) {
        desk.step(
            attempt: .change,
            work: {
                work()
                return Then(cause: nil, show: done)
            },
            failed: failed
        )
    }

    func commit(work: @escaping () -> Void, done: @escaping () -> Void) {
        writer.archive(detached: false, work) { _ in done() }
    }

    func detached(work: @escaping () -> Void, done: @escaping () -> Void) {
        runDetached(work, done)
    }
}
