import VaultProbe

// Type-check the common contracts from Swift without an app or a simulator boot.
func probe(window: WindowState, state: InboxState, document: Document) {
    _ = Sorting(window: window, inbox: state).review(id: "entry")
    _ = EditorState.companion.opened(doc: document)
    EditorWrites().begin()
}
