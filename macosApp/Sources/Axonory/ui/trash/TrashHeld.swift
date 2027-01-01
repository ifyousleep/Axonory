import SwiftUI
import VaultCore

typealias TrashHeld = StoreHolder<any TrashIntent, TrashState, any TrashLabel>

extension TrashHeld {
    convenience init(_ session: Session) {
        let writer = session.writer
        self.init(
            TrashStore(window: session.window),
            {
                switch $0 {
                case let read as TrashLabelRead:
                    if read.result.board == nil { writer.message = read.result.pending ? TextsKt.STILL_READING : read.result.message }
                case is TrashLabelChanged: writer.message = localized("File changed. Select it again.")
                default: break
                }
            }, route: { held, intent, accept in held.route(intent, writer, accept) })
    }

    /// The core compares the revision of the entry itself and tells when it is gone.
    private func route(_ intent: any TrashIntent, _ writer: Writer, _ accept: @escaping (any TrashIntent) -> Void) {
        switch intent {
        case let ask as TrashIntentAsk: writer.command("ask deletion", ask.version.noteId) { accept(ask) }
        case let restore as TrashIntentRestore: writer.command("restore", restore.item.version.noteId) { accept(restore) }
        case is TrashIntentDelete:
            guard let asked = state.removing else { return accept(intent) }
            writer.command("delete", asked.version.noteId) { [self] in
                guard let now = state.removing else { return }  // cancelled meanwhile
                guard now.version == asked.version, now.target == asked.target else { return writer.refuse() }
                accept(intent)
            }
        case is TrashIntentPurge:
            guard let item = state.purging else { return accept(intent) }
            writer.command("purge", item.version.noteId) { [self] in
                // The alert has gone with its button, and its question with it. The answer was given for this entry only.
                if state.purging == nil { accept(TrashIntentAskPurge(item: item)) }
                guard state.purging?.version == item.version else { return writer.refuse() }
                accept(intent)
            }
        default: accept(intent)
        }
    }

    func ask(_ version: Version?) { if let version { send(TrashIntentAsk(version: version)) } }
}

extension Editor {
    func askDeletion(of version: Version?) { trash.ask(version) }
    /// The Delete key may follow an arrow before the disk has answered, and it means the new row.
    func askDeletion() {
        writer.command("ask deletion", fits: { self.deletable != nil }, { self.trash.ask(self.deletable) })
    }

    /// What the delete command takes: the open note or the selected card, once nothing in it is unsaved.
    var deletable: Version? {
        guard session.working, !held else { return nil }
        switch session.place?.route {
        case .folder, .notes, .shelf, .loose: return session.settledNote ? writer.doc?.version : nil
        case .inbox, .project:
            guard !writer.locked, case .card(let id) = session.place?.pick, let note = session.board?.note(id: id),
                !projects.locks(note)
            else { return nil }
            return note.version
        default: return nil
        }
    }
}
