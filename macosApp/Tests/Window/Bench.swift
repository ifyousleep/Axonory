import AppKit
import VaultCore

/// The writer of this app for the contract that both platforms keep. Its queue stands still until it is told to work,
/// and the main thread hears of it only in show.
@MainActor final class Bench: @preconcurrency WriterBench {
    private let queue = DispatchQueue(label: "bench")
    private let writer: Writer
    private let session: Session
    private let notes: NoteController

    init() {
        queue.suspend()
        writer = Writer(queue)
        writer.speaks = { _ in }
        session = Session(writer)
        notes = NoteController(session)
    }
    isolated deinit { queue.resume() }  // a queue must not go while it stands still

    var window: WindowStore { session.window }
    var desk: any Desk { session.desk }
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
    /// As the delegate of the app does it.
    func quit() {
        queue.resume()
        _ = writer.leave()
        queue.sync {}
        queue.suspend()
    }
}
