import Foundation
import VaultCore

/// How many notes are read before the lists can be shown.
struct Reading: Equatable {
    var done = 0, total = 0, stopped = false
}

/// Reads a vault that is new on this Mac and looks for edits from outside, while the user does not wait for the disk.
/// Every step of the user goes first. Then the reading goes on from where it was.
final class Checker {
    private let session: Session
    private let navigator: Navigator
    private let writer: Writer

    /// The last check has found something that the window does not show yet.
    private let owed = Flag()
    private var took = 0.0
    private var ended = Date.distantPast

    init(_ session: Session, _ navigator: Navigator) {
        (self.session, self.navigator, writer) = (session, navigator, session.writer)
        session.look = { [weak self] in self?.start() }
        session.left = { [weak self] in self?.forget() }
    }

    /// Another vault has notes of its own.
    private func forget() {
        writer.whenIdle(nil)
        owed.up = false
        took = 0
    }

    /// A check of a large vault is not repeated with every step between the lists, unless the user may have been elsewhere.
    func start(returned: Bool = false) {
        guard session.controller != nil, session.reading?.stopped != true else { return }
        if !returned, session.reading == nil, took > 0.5, Date().timeIntervalSince(ended) < 30 { return }
        writer.whenIdle { [weak self] in
            // Any other project would need a step, and a step comes first.
            guard let self, let controller = session.controller else { return nil }
            let project = session.place?.project
            return { go in self.check(controller, project, go) }
        }
    }

    func stop() {
        writer.whenIdle(nil)
        session.reading?.stopped = true
    }

    func resume() {
        session.reading?.stopped = false
        start()
    }

    /// On the vault queue. Nil when it had to make way.
    private func check(_ controller: BoardController, _ project: String?, _ go: @escaping () -> Bool) -> (() -> Void)? {
        let begun = Date(), session = session
        let found = controller.check(project: project) { done, total in
            DispatchQueue.main.async {
                guard session.controller === controller, session.reading?.stopped == false else { return }
                session.reading = Reading(done: done.intValue, total: total.intValue)
            }
            return KotlinBoolean(bool: go())
        } ?? (owed.up ? controller.glance(project: project) : nil)
        if found?.pending == true { return nil }
        owed.up = found != nil
        let end = Date()
        return { [self] in
            took = end.timeIntervalSince(begun)
            ended = end
            owed.up = false
            session.reading = nil
            if let found { navigator.adopt(found) }
        }
    }
}
