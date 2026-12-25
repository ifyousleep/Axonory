import Observation
import VaultCore

/// Everything behind the window, put together. A view is updated only by the values that it has read.
final class Editor {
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
        vaults.select(.restore)
    }

    var busy: Bool { writer.busy }

    /// A question is open, so the commands of the window behind it must wait.
    var asking: Bool { forms.form != nil || trash.removing != nil || trash.purging != nil || vaults.loss != nil }
}
