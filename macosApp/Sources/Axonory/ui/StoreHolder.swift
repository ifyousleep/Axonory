import SwiftUI
import VaultCore

/// A shared store for the views: they read the state and send intents.
@MainActor
@Observable final class StoreHolder<Intent: AnyObject, State: AnyObject, Label: AnyObject> {
    private(set) var state: State
    @ObservationIgnored private let feature: Feature<Intent, State, Label>
    @ObservationIgnored private var watch: Watch?

    init(_ feature: Feature<Intent, State, Label>, _ label: @escaping (Label) -> Void, onState: ((State) -> Void)? = nil) {
        self.feature = feature
        state = feature.state
        watch = feature.watch(
            state: { [weak self] next in
                self?.state = next
                onState?(next)
            },
            label: label
        )
    }

    func send(_ intent: Intent) { feature.accept(intent: intent) }
    func close() {
        watch?.stop()
        feature.close()
    }
}
