import SwiftUI
import VaultCore

/// The sheet for a new task, project or note and for moving the open one.
final class FormController: ObservableObject {
    private let session: Session
    private let notes: NoteController
    private let navigator: Navigator
    private let projects: ProjectController
    private let inbox: InboxController
    private let writer: Writer

    @Published var form: Form?
    @Published private(set) var refused: String?
    @Published private(set) var folders = [Exact("")]

    init(_ session: Session, _ notes: NoteController, _ navigator: Navigator, _ projects: ProjectController, _ inbox: InboxController) {
        (self.session, self.notes, self.navigator, self.projects, self.inbox, writer) = (session, notes, navigator, projects, inbox, session.writer)
    }

    /// Another vault has folders of its own.
    func enter() {
        form = nil
        folders = [Exact("")]
    }

    func propose(_ kind: Form.Kind, title: String = "") {
        guard session.working, !writer.busy, let vault = session.vault, let store = session.store else { return }
        var next = Form(kind: kind, vault: vault, title: title)
        if case .folder(let folder) = session.place?.route { next.folder = folder }
        if case .move(let version) = kind {
            next.folder = Exact(Paths.shared.parent(path: version.address.path))
            // A technical name gives way to a proposal, which the user sees before anything is renamed.
            let note = writer.doc?.version == version ? writer.header : session.board?.note(id: version.noteId)
            next.custom = note.map {
                CardRules.shared.filedName(title: $0.displayTitle, project: $0.type == "task" ? $0.project : nil, note: version, board: session.board)
            } ?? version.address.name
        }
        let known = projects.receivers, current = session.place?.project.map(Exact.init) ?? inbox.receiver
        next.project = current.flatMap { known.contains($0) ? $0 : nil } ?? (known.count == 1 ? known[0] : nil)
        refused = nil
        form = next
        writer.read({ allFolders(store) }) { self.folders = $0 }
    }

    func move() { if let version = writer.doc?.version { propose(.move(version)) } }

    /// Dropping a file on a folder opens the same form with the folder filled in.
    @discardableResult
    func move(_ path: Exact, to folder: Exact) -> Bool {
        let home = Exact(Paths.shared.parent(path: path.text))
        guard session.working, !writer.busy, form == nil, home != folder else { return false }
        navigator.go(Place(route: .folder(home), pick: .note(path)), focus: nil) { [self] in
            guard session.settledNote, writer.doc.map({ Exact($0.id.path) }) == path else {
                writer.message = "Сначала сохраните черновик или разрешите конфликт. Потом заметку можно перенести."
                return writer.announce(writer.message)
            }
            move()
            form?.folder = folder
            form?.custom = writer.doc?.id.name // dragging asks for another folder only
        }
        return true
    }

    func drop(_ note: NoteDrag, on folder: Exact) -> Bool { note.vault == session.vault && move(note.path, to: folder) }

    /// An unconfirmed attempt may still have made the file. Its key stops every further attempt.
    func made(_ form: Form) -> KnowledgeNote? { session.board?.note(id: form.id) }

    /// What stops the form, next to the field it is about. The core checks everything again.
    func problems(in form: Form) -> (title: String?, project: String?, file: String?) {
        guard made(form) == nil else { return (nil, nil, nil) } // the file is there, nothing to correct
        let board = session.board
        var title: String?, project: String?
        if form.titled {
            title = CardRules.shared.titleFlaw(title: form.title, project: !form.task, board: board)?.text
        }
        if form.task, board != nil {
            if let name = form.project {
                if projects.receiving(name) == nil { project = "Проект не принимает задачи. Проверьте, что описание у него одно." }
            } else if projects.receivers.isEmpty { project = "Сначала создайте проект с описанием" }
        }
        // The folder has its own field here, so a separator can only be a mistake.
        if form.name.contains(where: { "/\\".contains($0) }) { return (title, project, "В имени файла нельзя / и \\") }
        var moving: Version?
        if case .move(let version) = form.kind { moving = version }
        let file = CardRules.shared.pathFlaw(vault: form.vault, path: form.path, strict: true, portable: session.location != nil,
                                             board: board, moving: moving)?.text
        return (title, project, file)
    }

    func ready(_ form: Form) -> Bool {
        let problems = problems(in: form)
        guard made(form) == nil, problems.title == nil, problems.project == nil, problems.file == nil, !form.path.isEmpty else { return false }
        switch form.kind {
        case .task: return !form.label.isEmpty && form.priority != nil && form.project.flatMap(projects.receiving) != nil
        case .project: return !form.label.isEmpty
        case .note: return true
        case .move(let version): return !version.address.path.utf8.elementsEqual(form.path.utf8)
        }
    }

    func submit(_ form: Form) {
        guard !writer.busy, form.vault == session.vault, let own = session.own, ready(form),
              let destination = Paths.shared.document(vault: own.identity, path: form.path) else { return }
        refused = nil
        session.moved = nil
        switch form.kind {
        case .task:
            guard let name = form.project, let project = projects.receiving(name), let priority = form.priority else { return }
            finish(form, CreateTask(destination: destination, project: project, title: form.label, priority: priority,
                                    noteId: form.id), Place(route: .project(name), pick: .card(form.id)))
        case .project:
            finish(form, CreateProject(destination: destination, name: form.label, noteId: form.id),
                   Place(route: .project(Exact(form.label))))
        case .note: place(form, in: own, moving: nil)
        case .move(let version): place(form, in: own, moving: version)
        }
    }

    private func finish(_ form: Form, _ command: WorkflowCommand, _ next: Place) {
        navigator.run(command, to: next) { [self] rejected in
            if rejected {
                refuse(made(form).map { "Файл уже создан · \($0.path). Повтор не нужен, откройте его." }
                    ?? session.failure?.reason ?? (problems(in: form).project == nil ? nil : "Проект изменился, пока лист был открыт.")
                    ?? "Создание не подтверждено. Проверьте имя, папку и список файлов перед повтором.")
            } else {
                self.form = nil
                session.wanted = .list
                writer.announce("Создано")
            }
        } failed: { self.refuse(self.writer.message) }
    }

    private func refuse(_ reason: String) {
        refused = reason
        writer.message = ""
        writer.announce(reason)
    }

    private func place(_ form: Form, in own: WorkingBrowser, moving: Version?) {
        let controller = session.controller, path = form.path
        writer.transition({ () -> Screen? in
            let free = (try? own.open(path)) == nil
            do {
                _ = try (moving.map { own.notes.rename(version: $0, path: path) }
                    ?? own.notes.create(path: path, text: "")).checked()
            } catch {
                // The confirmation may be lost after the write. A path that was free and is taken now is the answer.
                guard free, (try? own.open(path)) != nil else { throw error }
            }
            let place = Place(route: .folder(Exact(Paths.shared.parent(path: path))), pick: .note(Exact(path)))
            return try? Navigator.read(own, controller, place, rescan: true)
        }, failed: { self.refuse(self.writer.message) }) { [self] in
            self.form = nil
            if let moving { notes.marks[Exact(path)] = notes.marks[Exact(moving.address.path)] }
            guard let screen = $0 else {
                session.place?.pick = nil
                notes.show(nil, "Готово. Не удалось обновить список, перечитайте хранилище.")
                return
            }
            navigator.show(screen)
            writer.message = "Готово"
            session.wanted = .detail
        }
    }

    /// Opens what an unconfirmed attempt has made after all.
    func open(_ note: KnowledgeNote) {
        guard let name = note.project else { return }
        form = nil
        navigator.go(.project(Exact(name)), note.type == "task" ? .card(note.version.noteId) : nil, focus: .list)
    }
}
