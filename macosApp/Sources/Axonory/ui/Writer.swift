import SwiftUI
@preconcurrency import VaultCore
import os

/// What is known about the newest text and its draft on the disk.
enum Keeping { case settled, writing, written, restored, failed }

private struct DraftError: Error {}

/// Bounded transfer wrapper for crossing the Kotlin/ObjC non-Sendable boundary onto the serial vault queue.
private struct UncheckedBox<T>: @unchecked Sendable {
    let value: T
}

/// Only this queue can touch the Kotlin session, including during synchronous shutdown.
private final class SerialWrites: @unchecked Sendable {
    private let queue: DispatchQueue
    private let storage = EditorWrites()
    init(_ queue: DispatchQueue) { self.queue = queue }
    var writes: EditorWrites {
        dispatchPrecondition(condition: .onQueue(queue))
        return storage
    }
}

/// Set on one queue and read on another.
final class Flag: Sendable {
    private let state = OSAllocatedUnfairLock(initialState: false)
    var up: Bool {
        get { state.withLock { $0 } }
        set { state.withLock { $0 = newValue } }
    }
}

/// Monotonic counter shared safely between the main actor and the serial vault queue.
private final class Counter: Sendable {
    private let state = OSAllocatedUnfairLock(initialState: 0)
    func next() -> Int {
        state.withLock {
            $0 += 1
            return $0
        }
    }
    var value: Int { state.withLock { $0 } }
}

extension Writer.Typed {
    /// The one place where the text was changed, counted from its end: a header in front of the text may come or go.
    /// Scalars, because a letter may join the one before it, and Swift treats different Unicode forms as equal.
    private var edit: (tail: Int, cut: Int, new: [Unicode.Scalar]) {
        let (old, new) = (Array(base.unicodeScalars), Array(text.unicodeScalars))
        let shorter = min(old.count, new.count)
        let head = (0..<shorter).first { old[$0] != new[$0] } ?? shorter
        let tail = (0..<(shorter - head)).first { old[old.count - 1 - $0] != new[new.count - 1 - $0] } ?? shorter - head
        return (tail, old.count - head - tail, Array(new[head..<(new.count - tail)]))
    }

    private static func string(_ signs: some Sequence<Unicode.Scalar>) -> String {
        String(String.UnicodeScalarView(signs))
    }

    /// The letters that were added.
    var letters: String { Self.string(edit.new) }

    /// The same edit in the text that the note has now: the same one, with the header shown or hidden, or with the date of a save.
    /// Nil when the note has become another one.
    func onto(_ now: String) -> String? {
        if same(now, base) { return text }
        let edit = edit
        let (old, new) = (Array(base.unicodeScalars), Array(now.unicodeScalars))
        let common = min(old.count, new.count)
        if edit.tail + edit.cut <= common, old.suffix(common) == new.suffix(common) {
            return Self.string(new.dropLast(edit.tail + edit.cut) + edit.new + new.suffix(edit.tail))
        }
        // Only the headers differ, and not where the letters are.
        let text = Self.body(base)
        guard text < old.count, text == Self.body(now), old.suffix(text) == new.suffix(text) else { return nil }
        let head = (0..<common).first { old[$0] != new[$0] } ?? common
        let tail = (0..<(common - head)).first { old[old.count - 1 - $0] != new[new.count - 1 - $0] } ?? common - head
        let start = old.count - edit.tail - edit.cut
        if start + edit.cut <= head { return Self.string(new[..<start] + edit.new + new[(start + edit.cut)...]) }
        guard edit.tail + edit.cut <= tail else { return nil }
        return Self.string(new.dropLast(edit.tail + edit.cut) + edit.new + new.suffix(edit.tail))
    }

    /// How many scalars follow the header.
    private static func body(_ text: String) -> Int {
        let start = text.utf16.index(text.startIndex, offsetBy: Int(HeaderKt.bodyStart(text: text)))
        return text.unicodeScalars.distance(from: start, to: text.endIndex)
    }
}

/// The single writer of the window together with the text it must not lose.
/// Every step runs on one queue, and a step that leaves the open note writes its draft first.
@MainActor
@Observable final class Writer {
    private(set) var doc: VaultCore.Document? {
        get {
            _ = turns
            return session
        }
        set {  // the vault queue has nothing to do with the new session yet
            session = newValue
            turns += 1
            seen = newValue.map(Trouble.init)
            header = newValue?.describe()
            stored = newValue?.hasDraft ?? false
            compare()
        }
    }
    @ObservationIgnored private var session: VaultCore.Document?
    /// The core changes a session in place, which a view would not notice.
    private var turns = 0
    @ObservationIgnored private var seen: Trouble?
    private struct Trouble: Equatable {
        let conflict: Bool, missing: Bool
        init(_ doc: VaultCore.Document) { (conflict, missing) = (doc.conflict, doc.missing) }
    }
    /// Properties of the open file. Nil for the demo and during a conflict.
    private(set) var header: KnowledgeNote?
    private(set) var draft = "" { didSet { compare() } }
    /// The text is the one in the file. Asked many times for every key, so it is compared only once.
    private(set) var clean = true
    /// Nothing is written yet.
    private(set) var blank = true
    /// Too much for a page to read.
    private(set) var long = false
    private var state = EditorState.companion.empty() {
        didSet {
            let next = stuck || unsaved != nil
            if next != failing { failing = next }
        }
    }
    /// The text could not be written. Views of other notes follow this instead of every key.
    private(set) var failing = false
    var keeping: Keeping {
        if state.unwritten { return .failed }
        switch state.phase {
        case .restored: return .restored
        case .draft: return .written
        case .writing, .changed: return .writing
        default: return .settled
        }
    }
    /// The disk holds a draft of the open note.
    private(set) var stored = false
    /// Why the text has not reached its file, although it is safe as a draft.
    var unsaved: String? { state.trouble == .conflict ? nil : state.failure?.message }
    var message = "" { didSet { if succeeded { succeeded = false } } }
    /// The message tells about something that has been done. Every other one asks for attention.
    private(set) var succeeded = false
    private(set) var busy = false
    /// Typing stays possible while a save runs.
    private(set) var saving = false
    /// A thought is on its way to the Inbox and leaves the open note alone.
    private(set) var capturing = false
    /// The open vault is on its way out. Its last copy of the text is taken, and nobody may write there after it is handed over,
    /// so the text view refuses every change at once. Asked by the view itself, because nothing looks different meanwhile.
    @ObservationIgnored private(set) var leaving = false
    /// The disk has kept the window waiting long enough to say so. Until then the controls look as they did:
    /// most steps end within a few frames, and turning everything grey and back would flash.
    private(set) var slow = false

    /// The vault that the waiting steps belong to. They are dropped with it.
    @ObservationIgnored var vault: String?
    @ObservationIgnored private var later = [Later]()
    /// Steps that were refused or dropped. The place is still the same after them, but a list or a switch has already
    /// marked what was clicked, so the views with a choice read this and mark the old one again.
    private(set) var refusals = 0

    enum Order {
        /// Every one is carried out, in its turn.
        case command
        /// Only the newest of them that no command separates.
        case choice
        /// A question to the user. It is asked once, however often its command was pressed.
        case question
        /// Edits that follow each other are handed over at once, because the first one of them starts the next step.
        case edit
    }
    private struct Later {
        let vault: String?
        let order: Order
        var name: [String]?
        /// The way out of a draft that cannot be written. Everything else is dropped then.
        var stuck = false
        var steps: [() -> Void]
    }
    /// The command whose step is running. Pressed again it is still the same command.
    @ObservationIgnored private var running: (name: [String], turn: Int)?

    /// What was typed while a step was running. The step has taken its copy of the text before, so this comes right after it.
    struct Typed {
        let doc: VaultCore.Document
        let vault: String?
        /// The text that the letters were added to.
        let base: String
        var text: String
    }
    private var typed: Typed?
    /// The step has brought another note. The letters belong to the one that was left.
    @ObservationIgnored var left: (Typed) -> Void = { _ in }
    /// What the running step has done to the open note before the window knows it. Belongs to the vault queue.
    /// A settled conflict needs no draft any more.
    private let worker: SerialWrites

    /// Reading that nobody waits for. Made on the main thread, run on the queue, and nil when it had to make way.
    typealias Idle = (_ go: @escaping () -> Bool) -> (() -> Void)?
    @ObservationIgnored private var idler: (() -> Idle?)?
    @ObservationIgnored private var idles = 0
    @ObservationIgnored private var idling = false
    /// Somebody waits for the queue.
    private let wanted = Flag()
    private let keptCounter = Counter()
    @ObservationIgnored private var keptPending = 0
    /// Nothing is left to do, not even for nobody.
    var resting: Bool { !busy && !idling && idler == nil && keptPending == 0 }

    private let queue: DispatchQueue
    @ObservationIgnored private var revision = 0
    private let strokes = Counter()
    @ObservationIgnored private var slowTask: Task<Void, Never>?

    /// VoiceOver says it. Tests listen instead.
    @ObservationIgnored var speaks: (String) -> Void = { AccessibilityNotification.Announcement($0).post() }
    @ObservationIgnored private var spoken = false

    /// Tests run a queue of their own by hand.
    init(_ queue: DispatchQueue = DispatchQueue(label: "vault", qos: .userInitiated)) {
        self.queue = queue
        worker = SerialWrites(queue)
    }

    isolated deinit { slowTask?.cancel() }

    func succeed(_ text: String) {
        message = text
        succeeded = !text.isEmpty
    }

    func announce(_ text: String) {
        spoken = true
        speaks(text)
    }

    private func compare() {
        let next = same(draft, doc?.body ?? "")
        if next != clean { clean = next }
        let empty = !draft.contains { !$0.isWhitespace }
        if empty != blank { blank = empty }
        let much = draft.utf16.count > Int(ReaderKt.PAGE_LIMIT)
        if much != long { long = much }
        if next, unsaved != nil, doc?.conflict != true { state = state.clearFailure() }  // nothing is left to save
    }

    /// The core may go on with the same session under another revision or find a conflict in it.
    private func follow() {
        if let session, seen != Trouble(session) {
            seen = Trouble(session)
            turns += 1
        }
        guard let doc, doc.conflict ? header != nil : header?.version != doc.version else { return }
        header = doc.describe()
    }

    var idle: Bool { !busy || saving || capturing }
    /// The work area looks ready. What is typed or pressed during a short step is still checked by idle and busy.
    var open: Bool { !slow || saving || capturing }
    /// The draft cannot be written, so leaving the editor needs an explicit choice.
    var stuck: Bool { state.unwritten }
    var canSave: Bool { doc != nil && !slow && (!clean || typed != nil) && doc?.conflict != true }
    /// The open note holds something unresolved.
    var locked: Bool { doc != nil && (!clean || doc?.conflict == true) }

    // MARK: Queue

    /// Leaves the open note alone. Everything that closes or replaces it is a transition.
    func perform<T>(
        _ work: @escaping () throws -> T, failed: @escaping () -> Void = {},
        apply: @escaping (T) -> Void
    ) {
        guard !busy else { return }
        busy = true
        if !message.isEmpty { message = "" }
        revision += 1
        let turn = revision
        slowTask?.cancel()
        slowTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(300))
            guard !Task.isCancelled, let self, self.busy, self.revision == turn else { return }
            self.slow = true
        }
        wanted.up = true
        let workBox = UncheckedBox(value: work)
        let failBox = UncheckedBox(value: failed)
        let applyBox = UncheckedBox(value: apply)
        queue.async {
            self.worker.writes.begin()
            let resultBox = UncheckedBox(value: Result { try workBox.value() })
            DispatchQueue.main.async {
                self.slowTask?.cancel()
                self.slowTask = nil
                self.busy = false
                if self.slow { self.slow = false }
                if self.saving { self.saving = false }
                if self.capturing { self.capturing = false }
                self.leaving = false
                self.spoken = false
                switch resultBox.value {
                case .success(let value): applyBox.value(value)
                case .failure(let error):
                    self.refusals += 1
                    if error is DraftError {
                        self.lose()
                    } else if error is Refusal || (error as NSError).domain == "Vault" {
                        self.message = error.localizedDescription
                    } else if (error as? CocoaError)?.code == .fileWriteFileExists {
                        self.message = localized("Choose an empty folder for export.")
                    } else {
                        self.message = localized("Check permissions, filename, UTF-8 encoding, and draft. Write not confirmed.")
                    }
                    failBox.value()
                }
                self.land()
                if !self.message.isEmpty, !self.spoken { self.announce(self.message) }  // the window shows it as text only
                self.proceed()
                self.rest()
            }
        }
    }

    /// The work runs whenever the queue is free. Once go is false it returns as soon as it can and starts again later.
    /// What it returns in the end is run on the main thread. A newer work replaces it, nil only stops it.
    func whenIdle(_ make: (() -> Idle?)?) {
        idler = make
        idles += 1
        wanted.up = true
        rest()
    }

    private func rest() {
        guard !busy, !idling, let work = idler?() else { return }
        idling = true
        wanted.up = false
        let turn = idles
        let workBox = UncheckedBox(value: work)
        queue.async { [wanted] in
            let endBox = UncheckedBox(value: workBox.value { !wanted.up })
            DispatchQueue.main.async {
                self.idling = false
                if let end = endBox.value, !self.busy, self.idles == turn {
                    self.idler = nil
                    end()
                }
                self.rest()
            }
        }
    }

    /// A step beside the open note. Typing stays possible.
    func capture<T>(_ work: @escaping () throws -> T, failed: @escaping () -> Void = {}, apply: @escaping (T) -> Void) {
        guard !busy else { return }
        capturing = true
        perform(work, failed: failed, apply: apply)
    }

    /// Reads something that no step waits for.
    func read<T>(_ work: @escaping () -> T?, apply: @escaping (T) -> Void) {
        let from = vault
        wanted.up = true
        let workBox = UncheckedBox(value: work)
        let applyBox = UncheckedBox(value: apply)
        keptPending += 1
        queue.async {
            let foundBox = UncheckedBox(value: workBox.value())
            DispatchQueue.main.async {
                self.keptPending -= 1
                if let found = foundBox.value, self.vault == from { applyBox.value(found) }
            }
        }
    }

    /// Runs the latest durable background write on the vault queue without blocking typing.
    func keepAside(_ work: @escaping () -> (() -> Void)?) {
        let turn = keptCounter.next()
        keptPending += 1
        wanted.up = true
        let workBox = UncheckedBox(value: work)
        queue.async { [keptCounter] in
            let end = keptCounter.value == turn ? workBox.value() : nil
            let endBox = UncheckedBox(value: end)
            DispatchQueue.main.async {
                self.keptPending -= 1
                if keptCounter.value == turn { endBox.value?() }
            }
        }
    }

    /// One snapshot step yields to queued edits. Only detached buffers may use the background queue.
    func archive<T>(detached: Bool = false, _ work: @escaping () throws -> T, then: @escaping (Result<T, Error>) -> Void) {
        let task = UncheckedBox(value: work)
        let reply = UncheckedBox(value: then)
        let target = detached ? DispatchQueue.global(qos: .userInitiated) : queue
        target.async {
            let result = UncheckedBox(value: Result { try task.value() })
            DispatchQueue.main.async { reply.value(result.value) }
        }
    }

    func ownership(_ work: @escaping () -> Void) {
        let box = UncheckedBox(value: work)
        queue.async { box.value() }
    }

    /// Waits until all queued writes on the vault queue have finished.
    func drain() {
        wanted.up = true
        queue.sync {}
    }

    /// Runs a synchronous durable write on the vault queue, after everything already queued.
    func flush<T>(_ work: @escaping () -> T) -> T {
        wanted.up = true
        let box = UncheckedBox(value: work)
        return queue.sync { box.value() }
    }

    /// Fast arrow keys select faster than the disk answers. Only the newest choice is carried out.
    func navigate(_ step: @escaping () -> Void) { afterwards(.choice, step) }
    /// A choice is waiting, so what is selected now will soon be left.
    var choosing: Bool { later.contains { $0.order == .choice } }

    /// Runs a step after the choices that are still on their way. So does a command that is pressed during a short step,
    /// which has left its control as it was.
    func afterwards(_ order: Order = .command, _ step: @escaping () -> Void) {
        guard busy else { return step() }
        switch order {
        case .command: break
        case .choice: if later.last?.order == .choice { later.removeLast() }
        case .question: later.removeAll { $0.order == .question }
        case .edit:
            if later.last?.order == .edit, later.last?.vault == vault {
                later[later.count - 1].steps.append(step)
                return
            }
        }
        later.append(Later(vault: vault, order: order, steps: [step]))
    }

    /// A command with a target of its own. During a short step it waits, because a second step would be dropped.
    /// It is carried out only if it still means what the user has seen, and otherwise the user is told.
    /// The name stands for the command together with its target: pressed twice it is one command.
    /// Again: the running step has not seen what was typed after it, so the same command follows it once more.
    func command(
        _ name: String..., stuck: Bool = false, again: Bool = false, fits: @escaping () -> Bool = { true }, _ step: @escaping () -> Void
    ) {
        guard busy else { return run(name, step) }
        if !again, let running, running.turn == revision, running.name == name { return }
        guard !later.contains(where: { $0.name == name && $0.vault == vault }) else { return }
        let checked = { [unowned self] in if fits() { run(name, step) } else { refuse() } }
        later.append(Later(vault: vault, order: .command, name: name, stuck: stuck, steps: [checked]))
    }

    private func run(_ name: [String], _ step: () -> Void) {
        step()
        if busy { running = (name, revision) }
    }

    /// The command was pressed for something that a step has changed or taken away meanwhile.
    func refuse() {
        refusals += 1
        message = localized("Command not carried out: what it was meant for has changed or is no longer open. Try again.")
        announce(message)
    }

    /// The next steps that wait, until one of them keeps the queue busy again.
    private func proceed() {
        if stuck, later.contains(where: { !$0.stuck }) {
            if later.contains(where: { !$0.stuck && $0.order != .choice }) {
                message = localized("Draft not saved. Editor remained open.")
                announce(message)
            }
            later.removeAll { !$0.stuck }
            refusals += 1
        }
        while !busy, !later.isEmpty {
            let next = later.removeFirst()
            if next.vault == vault {
                for step in next.steps { step() }
            } else if next.order != .choice {
                refuse()  // it was meant for the vault that is closed now
            }
        }
    }

    /// Leaving: the step takes the vault away together with the note.
    func transition<T>(
        leaving: Bool = false, _ work: @escaping () throws -> T, failed: @escaping () -> Void = {},
        apply: @escaping (T) -> Void
    ) {
        guard !busy else { return }
        PlainText.finish()
        land()
        self.leaving = leaving
        _ = strokes.next()
        // A text without edits and without a draft has nothing to lose, even if the disk is out of reach.
        let old = clean && !stored && keeping == .settled ? nil : doc
        let text = draft
        let hadNoOld = old == nil
        func settle(kept: Bool) {
            guard kept, let old else { return }
            stored = old.hasDraft
            state = state.confirmed(doc: old, clean: clean)
            follow()
            compare()
        }
        perform(
            {
                if let old, !self.worker.writes.checkpoint(document: old, text: text, duringWrite: false) { throw DraftError() }
                return try work()
            },
            failed: {
                settle(kept: hadNoOld)
                failed()
            },
            apply: {
                settle(kept: true)
                apply($0)
            }
        )
    }

    /// A command can replace the document or vault. Let its main-queue callback run before taking a snapshot.
    func afterWrites(_ done: @escaping @MainActor @Sendable () -> Void) {
        wanted.up = true
        queue.async { DispatchQueue.main.async { done() } }
    }

    /// The number of the step that is running or was the last.
    var turn: Int { revision }
    /// Includes edits during a pending save and commands that change the document without typing.
    var generation: [Int] { [revision, turns, strokes.value, keptCounter.value] }

    /// Queue the last checkpoint behind pending saves. A resolved conflict must not regain its old draft.
    func leave(also: @escaping () -> Bool = { true }, completion: @escaping @MainActor @Sendable (Bool, Bool) -> Void) {
        PlainText.finish()
        let needed = !clean || saving || stuck || stored || keeping == .writing
        let document = UncheckedBox(value: needed ? doc : nil)
        let thought = UncheckedBox(value: also)
        let text = draft
        let late = busy
        let version = generation
        wanted.up = true
        queue.async {
            let sent = thought.value()
            let ok =
                document.value.map {
                    self.worker.writes.checkpoint(document: $0, text: text, duringWrite: late)
                } ?? true
            DispatchQueue.main.async {
                if !ok, version == self.generation { self.lose() }
                completion(ok, sent)
            }
        }
    }

    private func lose() {
        state = state.rejected(leaving: true)
        announce(localized("Draft not saved. Editor remained open."))
    }

    // MARK: Text

    func show(_ next: VaultCore.Document?, _ notice: String) {
        doc = next
        draft = next?.initial ?? ""
        _ = strokes.next()
        state = next.map { EditorState.companion.opened(doc: $0) } ?? EditorState.companion.empty()
        tell(notice)
    }

    /// The same text behind a newer session keeps its cursor. The window may hold its last copy, then it is written at once.
    func adopt(_ fresh: VaultCore.Document, writing: Bool) {
        doc = fresh
        // A command may have saved the text on its way.
        let saved = !writing && clean && !stored && !fresh.conflict
        state = saved ? EditorState.companion.opened(doc: fresh) : state.clearFailure()
        if writing { keep(fresh) }
        tell(fresh.notice?.text ?? "")
    }

    /// The window shows a conflict and a restored draft by itself.
    private func tell(_ notice: String) {
        let shown = doc?.version != nil && (doc?.conflict == true || !clean)
        message = shown ? "" : notice
        if doc?.conflict == true { announce(notice) }
    }

    /// What the text view shows.
    var shown: String { typed?.text ?? draft }

    /// The text view shows it already. A step in between must not swallow it, and it cannot change what the step has begun with.
    func follow(_ text: String) {
        guard !idle, let doc else { return type(text) }
        typed = Typed(doc: typed?.doc ?? doc, vault: typed?.vault ?? vault, base: typed?.base ?? draft, text: text)
    }

    /// The letters of the last step reach their note before anything else begins.
    func land() {
        guard !busy, let typed else { return }
        self.typed = nil
        let id = typed.doc.version?.noteId
        let same = id == nil ? doc?.id.path == typed.doc.id.path : doc?.version?.noteId == id
        guard vault == typed.vault, same, let text = typed.onto(draft) else { return left(typed) }
        let said = (message, succeeded)
        type(text)
        if !said.0.isEmpty { (message, succeeded) = said }  // the step has just told about itself
    }

    func type(_ text: String) {
        guard let doc, idle, !same(text, draft) else { return }
        draft = text
        state = state.typed()
        message = ""
        keep(doc)
    }

    private func keep(_ doc: VaultCore.Document) {
        let rev = strokes.next()
        let text = draft
        let duringWrite = saving
        if !duringWrite { state = state.writing() }
        wanted.up = true
        let docBox = UncheckedBox(value: doc)
        queue.async { [strokes] in
            guard strokes.value == rev else { return }
            let target = self.worker.writes.target(document: docBox.value, duringWrite: duringWrite)
            let ok = self.worker.writes.checkpoint(document: docBox.value, text: text, duringWrite: duringWrite)
            let stored = target.hasDraft
            let targetBox = UncheckedBox(value: target)
            DispatchQueue.main.async {
                guard strokes.value == rev else { return }
                self.stored = stored
                self.follow()
                self.compare()  // the core may have finished an unconfirmed save
                if !ok, !self.stuck { self.announce(localized("Draft not saved")) }
                self.state = ok ? self.state.confirmed(doc: targetBox.value, clean: self.clean) : self.state.rejected(leaving: false)
            }
        }
    }

    func retry() { transition({}, apply: { self.announce(localized("Draft saved")) }) }

    /// Around is read on the queue after the save, applied runs once the saved document and text are in place.
    func save<T>(around: @escaping () -> T, applied: @escaping (Outcome, T) -> Void) {
        guard !busy else { return }
        PlainText.finish()
        land()
        guard let doc, !clean, !doc.conflict else { return }
        let text = draft
        let saveRev = strokes.next()
        saving = true
        state = state.saving()
        perform(
            { () -> (Outcome, T) in
                let result = self.worker.writes.save(document: doc, text: text)
                return (result, around())
            },
            apply: { result, lists in
                @MainActor func dated() -> String {
                    let latest = self.draft.utf8.elementsEqual(text.utf8)
                    return latest ? result.document.initial : result.document.rebase(typed: self.draft)
                }
                if result.success, !same(dated(), self.draft) {
                    // An unfinished input would bring the old date back later. It was typed during the save, too.
                    self.saving = true
                    PlainText.finish()
                    self.saving = false
                }
                let typed = !self.draft.utf8.elementsEqual(text.utf8)
                self.state = self.state.finished(outcome: result, latest: !typed)
                if result.success {
                    self.doc = result.document
                    // From now on the editor shows the date of the save, and a date in it is what the user wants.
                    let (shown, next) = (self.draft, dated())
                    if !same(next, shown) {
                        PlainText.redate(shown, as: next)
                        self.draft = next
                        if typed || self.strokes.value != saveRev, let doc = self.doc { self.keep(doc) }
                    }
                    self.message = result.reply == .saved && !result.draftLeft ? "" : result.message
                } else {
                    self.stored = result.document.hasDraft
                    self.follow()
                }
                applied(result, lists)
                self.announce(result.message)
            }
        )
    }

    /// Back to the saved text. It is given up even when it could not be written as a draft.
    func discard<T>(around: @escaping () -> T, applied: @escaping (Outcome, T) -> Void) {
        guard !busy else { return }
        PlainText.finish()
        land()
        guard let doc else { return }
        _ = strokes.next()
        perform(
            { () -> (Outcome, T) in
                let result = self.worker.writes.discard(document: doc)
                return (result, around())
            },
            apply: { result, lists in
                applied(result, lists)
                if !result.success {
                    self.message = result.document.conflict ? "" : result.message
                    self.keep(doc)  // the text stays, and writing it again shows a conflict that was found on the way
                }
                self.announce(result.message)
            }
        )
    }

    /// One of the two ways out of a conflict. The choice itself decides about the draft.
    func settle<T>(keepMine: Bool, around: @escaping () -> T, applied: @escaping (Outcome, T) -> Void) {
        guard !busy else { return }
        PlainText.finish()
        land()
        guard let doc else { return }
        let text = draft
        _ = strokes.next()
        perform(
            { () -> (Outcome, T) in
                let result = self.worker.writes.resolve(document: doc, text: text, keepMine: keepMine)
                return (result, around())
            },
            apply: { result, lists in
                applied(result, lists)
                if !result.success {
                    self.message = result.message
                    self.state = self.state.settled(outcome: result, copied: keepMine ? text : nil)
                }
                self.announce(result.message)
            }
        )
    }
}
