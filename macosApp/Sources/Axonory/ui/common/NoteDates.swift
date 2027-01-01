import SwiftUI
import VaultCore

extension NoteDate {
    /// A moment is shown in the zone of this Mac, a day and a local time as they were written.
    var text: String {
        var style = Date.FormatStyle(date: .abbreviated, time: precision == .day ? .omitted : .shortened)
        if precision != .moment { style.timeZone = .gmt }
        return Date(timeIntervalSince1970: Double(millis) / 1000).formatted(style)
    }
}

/// What a menu tells about a file: when it was written and last edited, and where it is. Dates that it does not name are left out.
struct FileFacts: View {
    let note: KnowledgeNote?
    let path: String

    var body: some View {
        Divider()
        if let created = note?.created { Text(verbatim: localized("Created: %@", created.text)) }
        if let updated = note?.updated { Text(verbatim: localized("Updated: %@", updated.text)) }
        Text(verbatim: path)
    }
}
