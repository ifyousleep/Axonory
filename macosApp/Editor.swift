import Combine
import VaultCore

/// Everything behind the window, put together. The views watch it as a whole, so each part passes its changes on.
final class Editor: ObservableObject {
    let writer = Writer()
    let session: Session
    let notes: NoteController
    let navigator: Navigator
    let projects: ProjectController
    let inbox: InboxController
    let forms: FormController
    let trash: TrashController
    let vaults: VaultController
    let checker: Checker
    private var relays = [AnyCancellable]()

    init() {
        session = Session(writer)
        notes = NoteController(session)
        navigator = Navigator(session, notes)
        projects = ProjectController(session, navigator)
        inbox = InboxController(session, navigator, projects)
        forms = FormController(session, notes, navigator, projects, inbox)
        checker = Checker(session, navigator)
        trash = TrashController(session, notes, navigator, projects, inbox)
        vaults = VaultController(session, notes, navigator, inbox, forms)
        relays = [writer.objectWillChange, session.objectWillChange, notes.objectWillChange, navigator.objectWillChange,
                  projects.objectWillChange, inbox.objectWillChange, forms.objectWillChange, trash.objectWillChange,
                  vaults.objectWillChange].map { $0.sink { [weak self] in self?.objectWillChange.send() } }
        vaults.select(.restore)
    }

    var busy: Bool { writer.busy }

    /// A question is open, so the commands of the window behind it must wait.
    var asking: Bool { forms.form != nil || trash.removing != nil || trash.purging != nil || vaults.loss != nil }
}
