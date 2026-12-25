import SwiftUI
import VaultCore

/// What is known about the newest text and its draft on the disk.
enum Keeping { case settled, writing, written, restored, failed }

private struct DraftError: Error {}

/** Only the newest draft waits for the disk. Older ones are replaced before they are written. */
private final class PendingDraft {
    typealias Value = (doc: VaultCore.Document, text: String, revision: Int)
    private let lock = NSLock()
    private var value: Value?
    func put(_ next: Value) { lock.withLock { value = next } }
    func take() -> Value? { lock.withLock { defer { value = nil }; return value } }
}

/// Set on one queue and read on another.
final class Flag {
    private let lock = NSLock()
    private var value = false
    var up: Bool {
        get { lock.withLock { value } }
        set { lock.withLock { value = newValue } }
    }
}

/// The single writer of the window together with the text it must not lose.
/// Every step runs on one queue, and a step that leaves the open note writes its draft first.
final class Writer: ObservableObject {
    @Published private(set) var doc: VaultCore.Document? {
        didSet { // the vault queue has nothing to do with the new session yet
            header = doc?.describe()
            stored = doc?.hasDraft ?? false
            compare()
        }
    }
    /// Properties of the open file. Nil for the demo and during a conflict.
    @Published private(set) var header: KnowledgeNote?
    @Published private(set) var draft = "" { didSet { compare() } }
    /// The text is the one in the file. Asked many times for every key, so it is compared only once.
    @Published private(set) var clean = true
    @Published private(set) var keeping = Keeping.settled
    /// The disk holds a draft of the open note.
    @Published private(set) var stored = false
    /// Why the text has not reached its file, although it is safe as a draft.
    @Published private(set) var unsaved: String?
    @Published var message = ""
    /// The message tells about a success, although no vault is open.
    @Published var parted = false
    @Published private(set) var busy = false
    /// Typing stays possible while a save runs.
    @Published private(set) var saving = false
    /// A thought is on its way to the Inbox and leaves the open note alone.
    @Published private(set) var capturing = false
    /// The disk has kept the window waiting long enough to say so.
    @Published private(set) var slow = false

    /// The vault that the waiting steps belong to. They are dropped with it.
    var vault: String?
    private var waiting: (() -> Void)?
    /// What the running step has done to the open note before the window knows it. Belongs to the vault queue.
    /// A settled conflict needs no draft any more.
    private var outcome: (doc: VaultCore.Document, settled: Bool)?
    private let pending = PendingDraft()

    /// Reading that nobody waits for. Made on the main thread, run on the queue, and nil when it had to make way.
    typealias Idle = (_ go: @escaping () -> Bool) -> (() -> Void)?
    private var idler: (() -> Idle?)?
    private var idles = 0, idling = false
    /// Somebody waits for the queue.
    private let wanted = Flag()
    /// Nothing is left to do, not even for nobody.
    var resting: Bool { !busy && !idling && idler == nil }

    private let queue = DispatchQueue(label: "vault", qos: .userInitiated)
    private var revision = 0
    private var strokes = 0

    /// VoiceOver says it. Tests listen instead.
    var speaks: (String) -> Void = { AccessibilityNotification.Announcement($0).post() }
    private var spoken = false

    init() {
        NotificationCenter.default.addObserver(forName: NSApplication.willTerminateNotification,
                                               object: nil, queue: nil) { [queue, wanted] _ in
            wanted.up = true
            queue.sync {}
        }
    }

    func announce(_ text: String) {
        spoken = true
        speaks(text)
    }

    private func compare() {
        let next = same(draft, doc?.body ?? "")
        if next != clean { clean = next }
        if next, unsaved != nil, doc?.conflict != true { unsaved = nil } // nothing is left to save
    }

    var idle: Bool { !busy || saving || capturing }
    /// The draft cannot be written, so leaving the editor needs an explicit choice.
    var stuck: Bool { keeping == .failed }
    var canSave: Bool { doc != nil && !busy && !clean && doc?.conflict != true }
    /// The open note holds something unresolved.
    var locked: Bool { doc != nil && (!clean || doc?.conflict == true) }

    // MARK: Queue

    /// Leaves the open note alone. Everything that closes or replaces it is a transition.
    func perform<T>(_ work: @escaping () throws -> T, failed: @escaping () -> Void = {},
                    apply: @escaping (T) -> Void) {
        guard !busy else { return }
        busy = true
        message = ""
        parted = false
        revision += 1
        let turn = revision
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
            if self.busy, self.revision == turn { self.slow = true }
        }
        wanted.up = true
        queue.async {
            self.outcome = nil
            let result = Result { try work() }
            DispatchQueue.main.async {
                self.busy = false
                self.slow = false
                self.saving = false
                self.capturing = false
                self.spoken = false
                switch result {
                case .success(let value): apply(value)
                case .failure(let error):
                    if error is DraftError {
                        self.lose()
                    } else if error is Refusal || (error as NSError).domain == "Vault" {
                        self.message = error.localizedDescription
                    } else if (error as? CocoaError)?.code == .fileWriteFileExists {
                        self.message = "Для экспорта выберите пустую папку."
                    } else {
                        self.message = "Проверьте доступ, имя, UTF-8 и черновик. Запись не подтверждена."
                    }
                    failed()
                }
                if !self.message.isEmpty, !self.spoken { self.announce(self.message) } // the window shows it as text only
                let next = self.waiting
                self.waiting = nil
                if !self.stuck { next?() }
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
        queue.async { [wanted] in
            let end = work { !wanted.up }
            DispatchQueue.main.async {
                self.idling = false
                if let end, !self.busy, self.idles == turn {
                    self.idler = nil
                    end()
                }
                self.rest()
            }
        }
    }

    /// A step beside the open note. Typing stays possible.
    func capture<T>(_ work: @escaping () throws -> T, apply: @escaping (T) -> Void) {
        guard !busy else { return }
        capturing = true
        perform(work, apply: apply)
    }

    /// Reads something that no step waits for.
    func read<T>(_ work: @escaping () -> T?, apply: @escaping (T) -> Void) {
        let from = vault
        wanted.up = true
        queue.async {
            guard let found = work() else { return }
            DispatchQueue.main.async { if self.vault == from { apply(found) } }
        }
    }

    /// Fast arrow keys select faster than the disk answers. Only the newest choice is carried out.
    func navigate(_ step: @escaping () -> Void) {
        guard busy else { return step() }
        let from = vault
        waiting = { if self.vault == from { step() } }
    }

    /// Runs a step after the choices that are still on their way.
    func afterwards(_ step: @escaping () -> Void) {
        guard busy else { return step() }
        let from = vault, first = waiting
        waiting = {
            guard self.vault == from else { return }
            first?()
            self.afterwards(step)
        }
    }

    func transition<T>(_ work: @escaping () throws -> T, failed: @escaping () -> Void = {},
                       apply: @escaping (T) -> Void) {
        guard !busy else { return }
        PlainText.finish()
        // A text without edits and without a draft has nothing to lose, even if the disk is out of reach.
        let old = clean && !stored && keeping == .settled ? nil : doc, text = draft
        var kept = old == nil
        func settle() {
            guard kept, old != nil else { return }
            if stuck || keeping == .writing { keeping = clean ? .settled : .written }
            stored = old?.hasDraft ?? false
            compare()
        }
        perform({
            guard old?.checkpoint(value: text) != false else { throw DraftError() }
            kept = true
            return try work()
        }, failed: { settle(); failed() }) { settle(); apply($0) }
    }

    /// The last chance to write the newest text. Waits for the vault queue, never for the main one,
    /// which may be busy with quitting itself.
    func leave() -> Bool {
        PlainText.finish()
        guard let doc, !clean || saving || stuck else { return true }
        let text = draft, late = busy
        wanted.up = true
        let ok = queue.sync { () -> Bool in
            guard late, let last = outcome else { return doc.checkpoint(value: text) }
            return last.settled || last.doc.checkpoint(value: text)
        }
        if !ok { lose() }
        return ok
    }

    private func lose() {
        keeping = .failed
        announce("Черновик не записан. Редактор остался открытым.")
    }

    // MARK: Text

    func show(_ next: VaultCore.Document?, _ notice: String) {
        doc = next
        draft = next?.initial ?? ""
        strokes += 1
        keeping = clean ? .settled : .restored
        unsaved = nil
        tell(notice)
    }

    /// The same text behind a newer session keeps its cursor. The window may hold its last copy, then it is written at once.
    func adopt(_ fresh: VaultCore.Document, writing: Bool) {
        doc = fresh
        unsaved = nil
        if writing { keep(fresh) }
        tell(fresh.notice?.text ?? "")
    }

    /// The window shows a conflict and a restored draft by itself.
    private func tell(_ notice: String) {
        let shown = doc?.version != nil && (doc?.conflict == true || !clean)
        message = shown ? "" : notice
        if doc?.conflict == true { announce(notice) }
    }

    func type(_ text: String) {
        guard let doc, idle, !same(text, draft) else { return }
        draft = text
        message = ""
        if !saving { keep(doc) } // otherwise the finished save does it
    }

    private func keep(_ doc: VaultCore.Document) {
        strokes += 1
        if !stuck { keeping = .writing }
        pending.put((doc, draft, strokes))
        wanted.up = true
        queue.async { [pending] in
            guard let next = pending.take() else { return }
            let ok = next.doc.checkpoint(value: next.text), stored = next.doc.hasDraft
            DispatchQueue.main.async {
                guard self.strokes == next.revision else { return }
                self.stored = stored
                self.compare() // the core may have finished an unconfirmed save
                if !ok, !self.stuck { self.announce("Черновик не записан") }
                self.keeping = !ok ? .failed : self.clean ? .settled : .written
            }
        }
    }

    func retry() { transition({}) { self.announce("Черновик записан") } }

    /// Around is read on the queue after the save, applied comes before the window learns about the text.
    func save<T>(around: @escaping () -> T, applied: @escaping (Outcome, T) -> Void) {
        guard !busy else { return }
        PlainText.finish()
        guard let doc, !clean, !doc.conflict else { return }
        let text = draft
        saving = true
        perform({ () -> (Outcome, T) in
            let result = doc.save(value: text)
            self.outcome = (result.document, false)
            return (result, around())
        }) { result, lists in
            let typed = !self.draft.utf8.elementsEqual(text.utf8)
            applied(result, lists)
            self.unsaved = nil
            if result.success {
                self.doc = result.document
                if !typed { self.draft = result.document.initial }
                self.keeping = .settled
                self.message = result.reply == .saved && !result.draftLeft ? "" : result.message
            } else {
                self.stored = result.document.hasDraft
                self.keeping = result.drafted ? .written : .failed
                if result.drafted, !doc.conflict { self.unsaved = result.message }
            }
            self.announce(result.message)
            if typed, let doc = self.doc { self.keep(doc) }
        }
    }

    /// One of the two ways out of a conflict. The choice itself decides about the draft.
    func settle<T>(keepMine: Bool, around: @escaping () -> T, applied: @escaping (Outcome, T) -> Void) {
        guard !busy else { return }
        PlainText.finish()
        guard let doc else { return }
        let text = draft
        perform({ () -> (Outcome, T) in
            let result = keepMine ? doc.saveCopy(value: text) : doc.acceptDisk()
            self.outcome = (result.document, result.success)
            return (result, around())
        }) { result, lists in
            applied(result, lists)
            if !result.success {
                self.unsaved = result.message
                if keepMine { self.keeping = result.drafted ? .written : .failed }
            }
            self.announce(result.message)
        }
    }
}
