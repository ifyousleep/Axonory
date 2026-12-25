import SwiftUI
import VaultCore

typealias FormHeld = Held<any FormIntent, FormState, any FormLabel>

/// The sheet for a new task, project or note and for moving the open one.
@Observable final class FormController {
    private let session: Session
    private let notes: NoteController
    private let writer: Writer
    @ObservationIgnored private var held: FormHeld!
    @ObservationIgnored private var known: (paths: Folders, sorted: [Exact])?

    init(_ session: Session, _ notes: NoteController, _ projects: ProjectController, _ inbox: InboxController) {
        (self.session, self.notes, writer) = (session, notes, session.writer)
        held = FormHeld(FormStore(window: session.window, cards: projects.store, inbox: inbox.store, untitled: TextsKt.UNTITLED)) { [weak self] in self?.tell($0) }
    }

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
        if let made = refusal.made { return "Файл уже создан · \(made.path). Повтор не нужен, откройте его." }
        if let file = refusal.file { return file.reason }
        guard let lists = refusal.lists else { return refusal.words }
        if lists.board == nil, !lists.pending { return lists.message }
        return lists.refusal.map { "Не подтверждено: \($0.text)." }
            ?? (refusal.project == nil ? nil : "Проект изменился, пока лист был открыт.")
            ?? "Создание не подтверждено. Проверьте имя, папку и список файлов перед повтором."
    }

    private func tell(_ label: any FormLabel) {
        switch label {
        case is FormLabelCreated: writer.announce("Создано")
        case let moving as FormLabelMoving: notes.marks[Exact(moving.to)] = notes.marks[Exact(moving.from)]
        case is FormLabelWritten: writer.message = "Готово"
        case is FormLabelUnread: writer.message = "Готово. Не удалось обновить список, перечитайте хранилище."
        case is FormLabelRefused: writer.announce(refused ?? "")
        case is FormLabelChanged:
            writer.message = "Файл изменился вне приложения, имя осталось прежним. Проверьте текст."
            writer.announce(writer.message)
        case is FormLabelUnsettled:
            writer.message = "Сначала сохраните черновик или разрешите конфликт. Потом заметку можно перенести."
            writer.announce(writer.message)
        default: break
        }
    }

    /// Another vault has folders of its own.
    func enter() { held.send(FormIntentForget.shared) }

    func propose(_ kind: Form.Kind, title: String = "", assign: String? = nil) {
        held.send(FormIntentPropose(kind: kind.core, title: title, assign: assign, custom: nil))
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
        let project: String? = switch flaws.project {
        case .closed?: "Проект не принимает новые записи. Проверьте, что описание у него одно."
        case nil: nil
        default: "Сначала создайте проект с описанием"
        }
        return (flaws.title?.text, project, flaws.file?.text)
    }

    func ready(_ form: Form) -> Bool { filling(form).ready }
    func submit(_ form: Form) { held.send(FormIntentSubmit(form: form.core)) }
    /// Opens what an unconfirmed attempt has made after all.
    func open(_ note: KnowledgeNote) { held.send(FormIntentOpen(note: note)) }
}
