import SwiftUI
import VaultCore

/// A shared store for the views: they read the state and send intents.
@MainActor
@Observable final class StoreHolder<Intent: AnyObject, State: AnyObject, Label: AnyObject> {
    private(set) var state: State
    @ObservationIgnored private let feature: Feature<Intent, State, Label>
    @ObservationIgnored private var watch: Watch?
    /// The shared store drops what comes during a step. Commands of such a store go through the queue of the writer first.
    typealias Route = (_ held: StoreHolder, _ intent: Intent, _ accept: @escaping (Intent) -> Void) -> Void
    @ObservationIgnored private let route: Route?

    init(
        _ feature: Feature<Intent, State, Label>, _ label: @escaping (Label) -> Void, onState: ((State) -> Void)? = nil,
        route: Route? = nil
    ) {
        self.feature = feature
        self.route = route
        state = feature.state
        watch = feature.watch(
            state: { [weak self] next in
                self?.state = next
                onState?(next)
            },
            label: label
        )
    }

    func send(_ intent: Intent) {
        guard let route else { return feature.accept(intent: intent) }
        route(self, intent) { [feature] in feature.accept(intent: $0) }
    }
    func close() {
        watch?.stop()
        feature.close()
    }
}
