import SwiftUI
import VaultCore

/// How a thought should be filed. Kept for every row until it leaves the Inbox.
struct Review {
    var kind = Classification.task
    var project: Exact?
    var title = ""
    var priority: Priority?
    /// The file name typed by the user. Until then it follows the title.
    var name: String?
}

/// An unconfirmed capture. The text stays in the form.
struct Unsent {
    let text: String
    let reason: String
    /// The note that keeps the vault from being read.
    var path: String?
    /// The Inbox already holds a note with the key of this thought.
    var present = false
}

/// Thoughts: writing them down in the panel and filing them from the Inbox.
@Observable final class InboxController {
    private let session: Session
    private let navigator: Navigator
    private let projects: ProjectController
    private let writer: Writer

    /// The capture panel is open. The text lives in memory only and outlasts the panel.
    var composing = false { didSet { composed(composing) } }
    /// Told about every assignment, so that a repeated ⌘N brings the open panel back to the keyboard.
    @ObservationIgnored var composed: (Bool) -> Void = { _ in }
    /// The panel has the keyboard, so commands for the note and the card behind it must wait.
    var typing = false
    /// The panel returns by itself and must not take the keyboard.
    @ObservationIgnored var quiet = false
    var thought = ""
    private(set) var refusal: Unsent?
    var reviews = [String: Review]()
    /// The project of the previous record is the likely one for the next.
    private(set) var receiver: Exact?

    init(_ session: Session, _ navigator: Navigator, _ projects: ProjectController) {
        (self.session, self.navigator, self.projects, writer) = (session, navigator, projects, session.writer)
    }

    private var blank: Bool { thought.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    var canCapture: Bool { session.working && !writer.busy && !blank }
    /// The same text goes again under the same key, so it cannot become a duplicate.
    var repeating: Bool { refusal.map { $0.text.utf8.elementsEqual(thought.utf8) } ?? false }

    /// The thought in the panel lives in memory only.
    func leavesThought() -> Bool {
        guard !blank else { return true }
        if discards() { return true }
        composing = !blank // it may have been sent behind the question
        return false
    }

    /// Asks before the text is lost. Tests answer for the user.
    @ObservationIgnored var discards: () -> Bool = {
        let alert = NSAlert()
        alert.messageText = "Мысль не отправлена в Inbox"
        alert.informativeText = "Если продолжить, её текст исчезнет."
        alert.addButton(withTitle: "Остаться")
        alert.addButton(withTitle: "Не сохранять").hasDestructiveAction = true
        return alert.runModal() == .alertSecondButtonReturn
    }

    func forget() {
        thought = ""
        refusal = nil
        composing = false
    }

    /// Another vault has an Inbox of its own. A thought typed after the choice of the vault stays in the panel.
    func enter(leaving left: String) {
        if thought.utf8.elementsEqual(left.utf8) { thought = "" }
        if thought.isEmpty { composing = false }
        refusal = nil
        reviews = [:]
        receiver = nil
    }

    /// Leaves the window alone: the open note keeps its text, cursor and undo history.
    func capture() {
        guard canCapture, let store = session.store, let controller = session.controller, let place = session.place else { return }
        let command = controller.capture(text: thought)
        writer.capture({ () -> (Bool, Bool, BoardResult, [Item]?) in
            var result = controller.show(project: place.project, change: command)
            let captured = result.captured
            if result.board == nil { result = controller.glance(project: place.project) }
            let present = result.board?.note(id: command.noteId) != nil
            guard case .folder(let folder) = place.route else { return (captured, present, result, nil) }
            return (captured, present, result, try? store.list(folder.text))
        }) { [self] captured, present, result, files in
            session.accept(result)
            if let files { session.files = files }
            session.place = session.held(place)
            session.remember()
            if captured {
                refusal = nil
                if thought.utf8.elementsEqual(command.text.utf8) { forget() }
            } else {
                refusal = Unsent(text: command.text, reason: session.failure?.reason ?? (present
                    ? "Похоже, мысль уже записана. Проверьте Inbox. Повтор не создаст вторую запись."
                    : "Проверьте Inbox перед повтором. Если изменить текст, он будет отправлен как новая мысль."),
                    path: session.failure?.path, present: present)
                if !composing { // hidden meanwhile, so the keyboard is needed elsewhere
                    quiet = true
                    composing = true
                }
            }
            writer.announce(captured ? "Добавлено в Inbox" : "Запись не подтверждена")
        }
    }

    func review(_ id: String) -> Review {
        let known = projects.receivers
        var review = reviews[id] ?? Review(project: receiver.flatMap { known.contains($0) ? $0 : nil } ?? (known.count == 1 ? known[0] : nil))
        if let project = review.project, !known.contains(project) { review.project = nil }
        return review
    }

    /// The name that the file will have.
    func name(for row: InboxRow) -> String {
        let review = review(row.expected.noteId)
        return review.name ?? CardRules.shared.filedName(title: review.title, project: review.kind == .task ? review.project?.text : nil,
                                                         note: row.expected, board: session.board)
    }

    func nameProblem(for row: InboxRow) -> String? {
        CardRules.shared.nameFlaw(typed: name(for: row), note: row.expected, portable: session.location != nil, board: session.board)?.text
    }

    /// Nil while something is missing.
    func command(for id: String) -> Triage? {
        let review = review(id)
        guard let board = session.board, let row = board.inbox.first(where: { $0.expected.noteId == id }),
              let name = review.project,
              let project = projects.receiving(name),
              !review.title.trimmingCharacters(in: .whitespaces).isEmpty else { return nil }
        let file = CardRules.shared.fileName(typed: self.name(for: row))
        guard !file.isEmpty, nameProblem(for: row) == nil else { return nil }
        return Triage(expected: row.expected, project: project, kind: review.kind, title: review.title,
                      priority: review.kind == .task ? review.priority : nil,
                      path: Paths.shared.child(folder: row.expected.address.folder, name: file))
    }

    /// Files the thought and moves on to the next one.
    func triage(_ id: String) {
        guard !writer.busy, session.place?.pick == .card(id), let command = command(for: id),
              let rows = session.board?.inbox.map(\.expected.noteId), let index = rows.firstIndex(of: id) else { return }
        guard !writer.locked else { return }
        let review = review(id)
        let next = index + 1 < rows.count ? rows[index + 1] : index > 0 ? rows[index - 1] : nil
        session.trouble = nil
        navigator.run(command, to: Place(route: .inbox, pick: next.map(Pick.card))) { [self] rejected in
            if rejected {
                if session.failure != nil {
                    writer.message = "Запись не разобрана. Поля сохранены."
                } else if session.place?.pick == .card(id) {
                    if writer.doc == nil { writer.message = "" } // the source has no place for the reason
                    session.trouble = (id, session.refusal.map { $0 + ". Запись осталась в Inbox." } ?? "Проверьте заголовок и проект. Если у записи есть черновик, сохраните его в исходнике. "
                        + "Если она изменилась, здесь уже новая версия.")
                    session.wanted = .detail
                } else {
                    reviews[id] = nil
                    writer.message = "Записи больше нет в Inbox. Возможно, она уже разобрана. Проверьте проект."
                    session.wanted = .list
                }
                writer.announce("Запись не разобрана")
            } else {
                reviews[id] = nil
                receiver = review.project
                if let project = review.project { session.moved = (id, project, review.kind == .task, false) }
                session.wanted = session.place?.pick == nil ? .list : .detail
                writer.announce(TextsKt.filedText(task: review.kind == .task, project: review.project?.text ?? "", bare: false))
            }
        }
    }
}
