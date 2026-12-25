import SwiftUI
import VaultCore

/// A shared store for the views: they read the state and send intents.
@Observable final class Held<Intent: AnyObject, State: AnyObject, Label: AnyObject> {
    private(set) var state: State
    @ObservationIgnored private let feature: Feature<Intent, State, Label>

    init(_ feature: Feature<Intent, State, Label>, _ label: @escaping (Label) -> Void) {
        self.feature = feature
        state = feature.state
        feature.watch(state: { [weak self] in self?.state = $0 }, label: label)
    }

    func send(_ intent: Intent) { feature.accept(intent: intent) }
}

/// The writer as the shared stores see it.
class WriterQueue: Queue {
    let writer: Writer
    init(_ writer: Writer) { self.writer = writer }

    var busy: Bool { writer.busy }
    func step(attempt: Attempt, work: @escaping () -> Then?, failed: @escaping () -> Void) {
        writer.transition({
            guard let then = work() else { throw CocoaError(.fileReadUnknown) }
            return then
        }, failed: failed) { $0.show() }
    }
}
