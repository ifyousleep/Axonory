import SwiftUI
import VaultCore

typealias TrashHeld = StoreHolder<any TrashIntent, TrashState, any TrashLabel>

extension TrashHeld {
    convenience init(_ session: Session) {
        let writer = session.writer
        self.init(TrashStore(window: session.window)) {
            switch $0 {
            case let read as TrashLabelRead:
                if read.result.board == nil { writer.message = read.result.pending ? TextsKt.STILL_READING : read.result.message }
            case is TrashLabelChanged: writer.message = localized("File changed. Select it again.")
            default: break
            }
        }
    }

    func ask(_ version: Version?) { if let version { send(TrashIntentAsk(version: version)) } }
}

extension Editor {
    /// What the delete command takes: the open note or the selected card, once nothing in it is unsaved.
    var deletable: Version? {
        guard session.working, !busy else { return nil }
        switch session.place?.route {
        case .folder, .notes, .loose: return session.settledNote ? writer.doc?.version : nil
        case .inbox, .project:
            guard !writer.locked, case .card(let id) = session.place?.pick, let note = session.board?.note(id: id),
                !projects.locks(note)
            else { return nil }
            return note.version
        default: return nil
        }
    }
}
