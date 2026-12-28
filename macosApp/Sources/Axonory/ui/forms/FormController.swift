import SwiftUI
import VaultCore

typealias FormHeld = StoreHolder<any FormIntent, FormState, any FormLabel>

/// The sheet for a new task, project or note and for moving the open one.
@MainActor
@Observable final class FormController {
    private let session: Session
    private let notes: NoteController
    private let writer: Writer
    @ObservationIgnored private var held: FormHeld!
    @ObservationIgnored private var known: (paths: Folders, sorted: [Exact])?

    init(_ session: Session, _ notes: NoteController, _ projects: ProjectController, _ inbox: InboxController) {
        (self.session, self.notes, writer) = (session, notes, session.writer)
        held = FormHeld(
            FormStore(window: session.window, cards: projects.store, recent: { inbox.store.state.receiver }, untitled: { TextsKt.UNTITLED })
        ) {
            [weak self] in self?.tell($0)
        }
    }

    /// The window is gone.
    func end() { held.close() }

    var form: Form? {
        get { held.state.form.map(Form.init) }
        set { held.send(newValue.map { FormIntentEdit(form: $0.core) } ?? FormIntentClose.shared) }
    }

    /// Every folder of the vault with the root.
    var folders: [Exact] {
        let paths = held.state.folders
        if let known, known.paths === paths { return known.sorted }
        let sorted = [Exact("")] + paths.paths.sorted { $0.localizedStandardCompare($1) == .orderedAscending }.map(Exact.init)
        known = (paths, sorted)
        return sorted
    }

    var refused: String? {
        guard let refusal = held.state.refused else { return nil }
        if let made = refusal.made { return localized("File already created · %@. No need to retry; open it.", made.path) }
        if let file = refusal.file { return file.reason }
        guard let lists = refusal.lists else { return refusal.words }
        if lists.board == nil, !lists.pending { return lists.message }
        return lists.refusal.map { localized("Not confirmed: %@.", $0.text) }
            ?? (refusal.project == nil ? nil : localized("Project changed while the sheet was open."))
            ?? localized("Creation not confirmed. Check the name, folder, and file list before retrying.")
    }

    private func tell(_ label: any FormLabel) {
        switch label {
        case is FormLabelCreated: writer.announce(localized("Created"))
        case let moving as FormLabelMoving: notes.marks[Exact(moving.to)] = notes.marks[Exact(moving.from)]
        case is FormLabelWritten: writer.message = localized("Done")
        case is FormLabelUnread: writer.message = localized("Done. Could not refresh list; reload the vault.")
        case is FormLabelRefused: writer.announce(refused ?? "")
        case is FormLabelChanged:
            writer.message = localized("File was modified outside the app; name unchanged. Check the text.")
            writer.announce(writer.message)
        case is FormLabelUnsettled:
            writer.message = localized("Save the draft or resolve the conflict first before moving the note.")
            writer.announce(writer.message)
        default: break
        }
    }

    func propose(_ kind: Form.Kind, title: String = "", assign: String? = nil) {
        held.send(FormIntentPropose(kind: kind.core, title: title, assign: assign, custom: nil, entry: nil))
    }

    /// A project for an entry of the Inbox, which stays open behind the sheet.
    func proposeProject(for entry: String) {
        held.send(FormIntentPropose(kind: FormKindProject.shared, title: "", assign: nil, custom: nil, entry: entry))
    }

    func move() { held.send(FormIntentMove.shared) }

    /// Dropping a file on a folder opens the same form with the folder filled in.
    @discardableResult
    func move(_ path: Exact, to folder: Exact) -> Bool {
        guard session.working, !writer.busy, form == nil, Exact(Paths.shared.parent(path: path.text)) != folder else { return false }
        held.send(FormIntentCarry(file: path.text, folder: folder.text))
        return true
    }

    func drop(_ note: NoteDrag, on folder: Exact) -> Bool { note.vault == session.vault && move(note.path, to: folder) }

    private func filling(_ form: Form) -> Filling { Filling(window: session.state, form: form.core) }

    /// An unconfirmed attempt may still have made the file. Its key stops every further attempt.
    func made(_ form: Form) -> KnowledgeNote? { filling(form).made }

    /// What stops the form, next to the field it is about.
    func problems(in form: Form) -> (title: String?, project: String?, file: String?) {
        let flaws = filling(form).flaws
        let project: String? =
            switch flaws.project {
            case .closed?: localized("This project does not accept new entries. Make sure it has a single description.")
            case nil: nil
            default: localized("Create a project with a description first")
            }
        return (flaws.title?.text, project, flaws.file?.text)
    }

    func ready(_ form: Form) -> Bool { filling(form).ready }
    func submit(_ form: Form) { held.send(FormIntentSubmit(form: form.core)) }
    /// Opens what an unconfirmed attempt has made after all.
    func open(_ note: KnowledgeNote) { held.send(FormIntentOpen(note: note)) }
}
