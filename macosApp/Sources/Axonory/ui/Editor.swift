import Observation
import VaultCore

/// Everything behind the window, put together. A view is updated only by the values that it has read.
@MainActor
final class Editor {
    let writer = Writer()
    let session: Session
    let notes: NoteController
    let navigator: Navigator
    let projects: ProjectController
    let inbox: InboxController
    let forms: FormController
    let trash: TrashHeld
    let drafts: DraftsHeld
    let search: SearchController
    let vaults: VaultController
    let stage1Owner: any Stage1OwnerPort

    init() {
        session = Session(writer)
        stage1Owner = MacStage1Owner(writer, session.desk)
        notes = NoteController(session)
        navigator = Navigator(session)
        projects = ProjectController(session)
        inbox = InboxController(session)
        forms = FormController(session, notes, projects, inbox)
        trash = TrashHeld(session)
        drafts = DraftsHeld(session)
        search = SearchController(session)
        vaults = VaultController(session, notes, inbox)
        vaults.select(.restore)
    }

    /// A step is running, and another one would be dropped.
    var busy: Bool { writer.busy }
    /// The controls show that they have to wait.
    var held: Bool { writer.slow }

    /// The window is gone. What it still writes comes to its end, but nobody is told about it.
    func close() {
        forms.end()
        trash.close()
        drafts.close()
        search.end()
        projects.end()
        inbox.end()
        session.close()
        vaults.close()
    }

    /// A question is open, so the commands of the window behind it must wait.
    var asking: Bool {
        forms.form != nil || trash.state.removing != nil || trash.state.purging != nil || vaults.loss != nil || discarding != nil
            || search.isOpen || vaults.backup.shown
    }

    /// Notes with unsaved text. The open one is asked itself, because the lists know only what the last step has seen.
    var drafted: Set<String> {
        guard let open = writer.doc?.version?.noteId else { return session.drafts }
        return writer.clean ? session.drafts.subtracting([open]) : session.drafts.union([open])
    }
}
