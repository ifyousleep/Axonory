import Foundation
import VaultCore
import os

/// A vault of this Mac as the shared stores see it.
final class OpenVault: VaultCore.Browser {
    let key: String
    let browser: Browser
    let notes: VaultCore.Notes

    init(_ key: String, _ browser: Browser) {
        (self.key, self.browser) = (key, browser)
        notes = (browser as? WorkingBrowser)?.notes ?? PlainNotes(browser)
    }

    var label: String { browser.label }
    var portable: Bool { (browser as? WorkingBrowser)?.folder != nil }
}

/// The demo has only files to read.
private final class PlainNotes: VaultCore.Notes {
    private let browser: Browser
    init(_ browser: Browser) { self.browser = browser }

    let identity = Place.demo
    private func result(_ document: VaultCore.Document? = nil, _ items: [Item]? = nil) -> VaultResult {
        VaultResult(
            status: document == nil && items == nil ? .failed : .ok, document: document, items: items ?? [], skipped: [], problem: nil,
            renamed: [])
    }
    func list(folder: String) -> VaultResult { result(nil, try? browser.list(folder)) }
    func folders() -> [String]? { try? browser.folders() }
    func createFolder(path: String, parents: Bool) -> VaultResult { result() }
    func read(path: String) -> VaultResult { result(try? browser.open(path)) }
    func readSource(path: String) -> VaultResult { result() }
    func create(path: String, text: String) -> VaultResult { result() }
    func rename(version: Version, path: String) -> VaultResult { result() }
}

private final class Going: Go {
    private let goes: () -> Bool
    init(_ goes: @escaping () -> Bool) { self.goes = goes }
    func on() -> Bool { goes() }
}

/// The writer and the text of the open note as the shared stores see them.
@MainActor
final class WindowDesk: @preconcurrency Desk {
    private let writer: Writer
    weak var notes: NoteController?
    /// Tests switch it off, because the queue would be faster than they are.
    var idles = true
    /// What the platform itself has to say about the step that has just failed. Belongs to the vault queue.
    private let failure = OSAllocatedUnfairLock<Error?>(initialState: nil)
    nonisolated var trouble: Error? {
        get { failure.withLock { $0 } }
        set { failure.withLock { $0 = newValue } }
    }

    init(_ writer: Writer) { self.writer = writer }

    var busy: Bool { writer.busy }
    var document: VaultCore.Document? { writer.doc }
    var locked: Bool { writer.locked }
    var message: String {
        get { writer.message }
        set { writer.message = newValue }
    }

    func text() -> String {
        PlainText.finish()
        writer.land()
        return writer.draft
    }

    func show(page: VaultCore.Page?, kept: Bool) { notes?.show(page?.document, page?.document.notice?.text ?? "") }

    func refresh(page: VaultCore.Page) {
        let fresh = page.document
        if fresh.missing, fresh.hasDraft || !writer.draft.isEmpty {
            writer.adopt(fresh, writing: true)
        } else if fresh.initial.utf8.elementsEqual(writer.draft.utf8) {
            writer.adopt(fresh, writing: false)
        } else {
            show(page: page, kept: true)
        }
    }

    nonisolated private func checked(_ work: () -> Then) throws -> Then {
        trouble = nil
        let then = work()
        guard let cause = then.cause else { return then }
        if let trouble { throw trouble }
        if let unread = cause as? Unread { _ = try unread.result.checked() }
        throw CocoaError(.fileReadUnknown)
    }

    func step(attempt: Attempt, work: @escaping () -> Then, failed: @escaping () -> Void) {
        writer.transition(leaving: attempt == .enter, { try self.checked(work) }, failed: failed, apply: { $0.show() })
    }
    func beside(attempt: Attempt, work: @escaping () -> Then, failed: @escaping () -> Void) {
        writer.capture({ try self.checked(work) }, failed: failed, apply: { $0.show() })
    }
    func aside(work: @escaping () -> Then) {
        writer.read(
            { () -> Then? in
                let then = work()
                return then.cause == nil ? then : nil
            },
            apply: { $0.show() }
        )
    }
    func keep(work: @escaping () -> Then) {
        writer.keepAside {
            let then = work()
            return then.cause == nil ? then.show : nil
        }
    }
    func next(step: @escaping () -> Void) { writer.navigate(step) }
    func whenIdle(work: Idle?) {
        guard let work else { return writer.whenIdle(nil) }
        guard idles else { return }
        writer.whenIdle {
            work.prepare()
            return Self.reading(work)
        }
    }

    // Kotlin calls go on the serial worker. Build the callback outside MainActor
    // so Swift does not impose UI isolation on work.read or its result mapping.
    nonisolated private static func reading(_ work: Idle) -> Writer.Idle {
        { go in
            guard let then = work.read(go: Going(go)) else { return nil }
            return { then.show() }
        }
    }
    nonisolated func post(change: @escaping () -> Void) {
        nonisolated(unsafe) let run = change  // a Kotlin function, handed over once and called on the main queue
        DispatchQueue.main.async { run() }
    }
}

// Swift keeps names byte by byte and stores the place between the starts of the app.

extension Route {
    init(_ route: any VaultCore.Route) {
        switch route {
        case is RouteProblems: self = .problems
        case is RouteTrash: self = .trash
        case let project as RouteProject: self = .project(Exact(project.name))
        case let notes as RouteNotes:
            let name = Exact(notes.name)
            self = notes.folder.map { .shelf(name, folder: Exact($0.path), top: Exact($0.top)) } ?? .notes(name)
        case is RouteLoose: self = .loose
        case let folder as RouteFolder: self = .folder(Exact(folder.path))
        default: self = .inbox
        }
    }

    var core: any VaultCore.Route {
        switch self {
        case .inbox: RouteInbox.shared
        case .problems: RouteProblems.shared
        case .trash: RouteTrash.shared
        case .project(let name): RouteProject(name: name.text)
        case .notes(let name): RouteNotes(name: name.text, folder: nil)
        case .shelf(let name, let folder, let top): RouteNotes(name: name.text, folder: ProjectFolder(path: folder.text, top: top.text))
        case .loose: RouteLoose.shared
        case .folder(let path): RouteFolder(path: path.text)
        }
    }
}

extension Place {
    init(_ place: VaultCore.Place) {
        let pick: Pick? =
            switch place.pick {
            case let note as PickNote: .note(Exact(note.path))
            case let card as PickCard: .card(card.id)
            case let folder as PickFolder: .folder(Exact(folder.path))
            default: nil
            }
        self.init(route: Route(place.route), pick: pick, source: place.source)
    }

    var core: VaultCore.Place {
        let row: (any VaultCore.Pick)? =
            switch pick {
            case .note(let path): PickNote(path: path.text)
            case .card(let id): PickCard(id: id)
            case .folder(let path): PickFolder(path: path.text)
            case nil: nil
            }
        return VaultCore.Place(route: route.core, pick: row, source: source, from: nil, page: false)
    }
}
