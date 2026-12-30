import SwiftUI
import VaultCore

/// How a thought should be filed.
struct Review {
    var kind = Classification.task
    var project: Exact?
    var title = ""
    var priority: Priority?
    /// The file name typed by the user. Until then it follows the title.
    var name: String?
    /// The title that the core proposed. Until the user types another one it follows the text.
    private var proposed = ""

    init(kind: Classification = .task, project: Exact? = nil, title: String = "", priority: Priority? = nil, name: String? = nil) {
        (self.kind, self.project, self.title, self.priority, self.name) = (kind, project, title, priority, name)
    }
    init(_ review: VaultCore.Review) {
        self.init(
            kind: review.kind, project: review.project.map(Exact.init), title: review.title, priority: review.priority, name: review.name)
        proposed = review.proposed
    }
    var core: VaultCore.Review {
        VaultCore.Review(kind: kind, project: project?.text, title: title, priority: priority, name: name, proposed: proposed)
    }
}

/// An unconfirmed capture, in words.
struct Unsent {
    let reason: String
    /// The note that keeps the vault from being read.
    let path: String?
    /// The Inbox already holds a note with the key of this thought.
    let present: Bool
}

typealias InboxHeld = StoreHolder<any InboxIntent, InboxState, any InboxLabel>

/// Thoughts: writing them down in the panel and filing them from the Inbox. The panel itself belongs to the platform.
@MainActor
@Observable final class InboxController {
    let store: InboxStore
    private let session: Session
    private let writer: Writer
    @ObservationIgnored private var held: InboxHeld!

    /// Told about every assignment, so that a repeated ⌘N brings the open panel back to the keyboard.
    @ObservationIgnored var composed: (Bool) -> Void = { _ in }
    /// The panel has the keyboard, so commands for the note and the card behind it must wait.
    var typing = false
    /// The panel returns by itself and must not take the keyboard.
    @ObservationIgnored var quiet = false

    init(_ session: Session) {
        (self.session, writer) = (session, session.writer)
        store = InboxStore(window: session.window)
        held = InboxHeld(store) { [weak self] in self?.tell($0) }
    }

    private var state: InboxState { held.state }
    /// The window is gone.
    func end() { held.close() }

    /// The capture panel is open. The text lives in memory only and outlasts the panel.
    var composing: Bool {
        get { state.thought.open }
        set {
            held.send(InboxIntentCompose(open: newValue))
            composed(newValue)
        }
    }
    var thought: String {
        get { state.thought.text }
        set { held.send(InboxIntentType(text: newValue)) }
    }
    var refusal: Unsent? {
        state.thought.unsent.map { unsent in
            let failure = unsent.result.flatMap { $0.board == nil && !$0.pending ? $0 : nil }
            return Unsent(
                reason: failure?.message
                    ?? (unsent.present
                        ? localized("This thought may already be saved. Check Inbox. Retrying will not create a duplicate.")
                        : localized("Check Inbox before retrying. Changing the text will submit it as a new thought.")),
                path: failure?.problem?.path, present: unsent.present)
        }
    }
    var canCapture: Bool { session.working && !writer.capturing && !writer.slow && !state.thought.blank }
    /// The same text goes again under the same key, so it cannot become a duplicate.
    var repeating: Bool { state.thought.repeating }

    /// The thought in the panel lives in memory only.
    func leavesThought() -> Bool {
        guard !state.thought.blank else { return true }
        if discards() { return true }
        composing = !state.thought.blank  // it may have been sent behind the question
        return false
    }

    /// Asks before the text is lost. Tests answer for the user.
    @ObservationIgnored var discards: @MainActor () -> Bool = {
        let alert = NSAlert()
        alert.messageText = localized("Thought Not Sent to Inbox")
        alert.informativeText = localized("Its text will be discarded if you continue.")
        alert.addButton(withTitle: localized("Stay"))
        alert.addButton(withTitle: localized("Don’t Save")).hasDestructiveAction = true
        return alert.runModal() == .alertSecondButtonReturn
    }

    func forget() {
        held.send(InboxIntentDrop.shared)
        composed(false)
    }

    /// Snapshot on the main actor. Only the vault queue may run the returned operation.
    func thoughtWrite() -> () -> Bool {
        let blank = state.thought.blank
        guard session.working else { return { blank } }
        let text = state.thought.text
        return { [window = session.window] in window.keepThought(text: text) || blank }
    }

    /// Switching vaults requires the old thought to be durable before the switch.
    func flush() -> Bool {
        PlainText.finish()
        return writer.flush(thoughtWrite())
    }

    /// Another vault was chosen. A thought typed after that stays in the panel.
    func giveUp() { held.send(InboxIntentGiveUp.shared) }
    /// The shared store has updated the thought state for the newly entered vault.
    func entered() { composed(composing) }

    func capture() { writer.command("capture") { [held] in held?.send(InboxIntentCapture.shared) } }
    /// Files the thought and moves on to the next one.
    /// After a short step it must still be the same entry with the same fields.
    func triage(_ id: String) {
        let seen = command(for: id)
        writer.command(
            "triage", id,
            fits: { [self] in
                session.place == Place(route: .inbox, pick: .card(id)) && !writer.locked && seen != nil && command(for: id) == seen
            }, { [held] in held?.send(InboxIntentFile(id: id)) })
    }

    /// The notice about the entry that was filed last can also take the filing back.
    var canUndo: Bool { state.undoes(moved: session.state.moved) }
    func undo() {
        let filed = state.filed
        writer.command(
            "undo triage", fits: { [self] in canUndo && state.filed === filed && !writer.locked },
            { [held] in
                held?.send(InboxIntentUndo.shared)
            })
    }

    private func tell(_ label: any InboxLabel) {
        switch label {
        case is InboxLabelCaptured:
            if !composing { composed(false) }
            writer.announce(localized("Added to Inbox"))
        case let lost as InboxLabelUncaptured:
            if lost.hidden {  // hidden meanwhile, so the keyboard is needed elsewhere
                quiet = true
                composed(true)
            }
            writer.announce(localized("Entry Not Confirmed"))
        case let filed as InboxLabelFiled: writer.announce(TextsKt.filedText(task: filed.task, project: filed.project, bare: false))
        case let back as InboxLabelReturned:
            let text = TextsKt.returnedText(name: back.name)
            writer.succeed(back.name == nil ? "" : text)
            writer.announce(text)
        case let kept as InboxLabelUnreturned:
            writer.message = TextsKt.unreturnedText(refused: kept.refused, again: kept.again)
            writer.announce(writer.message)
        case let unfiled as InboxLabelUnfiled:
            if unfiled.unread {
                writer.message = localized("Entry not triaged. Fields kept.")
            } else if unfiled.gone {
                writer.message = localized("Entry is no longer in Inbox. It may already be triaged; check the project.")
            } else if writer.doc == nil {
                writer.message = ""
            }  // the source has no place for the reason
            writer.announce(localized("Entry Not Triaged"))
        default: break
        }
    }

    // Kept for every row until it leaves the Inbox.

    @MainActor struct Reviews {
        fileprivate let held: InboxHeld
        subscript(id: String) -> Review? {
            get { held.state.reviews[id].map(Review.init) }
            nonmutating set { held.send(InboxIntentEdit(id: id, review: newValue?.core)) }
        }
    }
    var reviews: Reviews { Reviews(held: held) }

    private var sorting: Sorting { Sorting(window: session.state, inbox: state) }
    func review(_ id: String) -> Review { Review(sorting.review(id: id)) }
    /// The name that the file will have.
    func name(for row: InboxRow) -> String { sorting.name(row: row) }
    func nameProblem(for row: InboxRow) -> String? { sorting.flaw(row: row)?.text }
    /// Nil while something is missing.
    func command(for id: String) -> Triage? { sorting.command(id: id) }
}
