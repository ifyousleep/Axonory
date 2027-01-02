import AppKit
import VaultCore

@MainActor
private final class ManualNetwork {
    private struct Job {
        let work: () -> Void
        let done: @MainActor () -> Void
    }

    private var pending: [Job] = []

    func enqueue(_ work: @escaping () -> Void, done: @escaping @MainActor () -> Void) {
        pending.append(Job(work: work, done: done))
    }

    func drain() {
        while !pending.isEmpty {
            let job = pending.removeFirst()
            job.work()
            job.done()
        }
    }
}

/// The writer of this app for the contracts that both platforms keep. Its queue stands still until it is told to work,
/// and the main thread hears of it only in show.
@MainActor final class Bench: @preconcurrency Stage1OwnerBench {
    private let queue = DispatchQueue(label: "bench")
    private let writer: Writer
    private let session: Session
    private let notes: NoteController
    private let manualNetwork: ManualNetwork
    private let stage1Owner: MacStage1Owner

    init() {
        queue.suspend()
        writer = Writer(queue)
        writer.speaks = { _ in }
        session = Session(writer)
        notes = NoteController(session)
        let net = ManualNetwork()
        manualNetwork = net
        stage1Owner = MacStage1Owner(writer, session.desk) { work, done in
            net.enqueue(work, done: done)
        }
    }
    isolated deinit { queue.resume() }  // a queue must not go while it stands still

    var window: WindowStore { session.window }
    var desk: any Desk { session.desk }
    var owner: any Stage1OwnerPort { stage1Owner }
    var stuck: Bool { writer.stuck }
    func type(text: String) { notes.edit(text, session: notes.opened) }
    func save() { notes.save() }
    func discard() { notes.discard() }
    func settle(mine: Bool) { notes.settle(keepMine: mine, session: notes.opened) }
    func work() {
        queue.resume()
        queue.sync {}
        queue.suspend()
    }
    func show() {
        let done = Flag()
        DispatchQueue.main.async { done.up = true }  // everything that came earlier goes first
        while !done.up { CFRunLoopRunInMode(.defaultMode, 0.01, true) }
    }
    func network() {
        manualNetwork.drain()
    }
    /// As the delegate of the app does it.
    func quit() {
        queue.resume()
        _ = writer.leave()
        queue.sync {}
        queue.suspend()
    }
}
