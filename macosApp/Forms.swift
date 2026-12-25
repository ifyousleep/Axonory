import Foundation
import VaultCore

/// One form for a new task, project or note and for moving a note.
/// It keeps its vault, version and key: the window may show something else by now, and a retry must not make a twin.
struct Form: Identifiable {
    enum Kind { case task, project, note, move(Version) }
    let kind: Kind
    let vault: String
    let id = UUID().uuidString.lowercased()
    var title = ""
    var project: Exact?
    var priority: Priority?
    var folder = Exact("")
    /// The file name typed by the user. Until then it follows the title.
    var custom: String?

    var label: String { CardRules.shared.label(title: title) }
    var task: Bool { if case .task = kind { true } else { false } }
    /// Tasks and projects have a title, the others are only a file.
    var titled: Bool { if case .project = kind { true } else { task } }
    var isMove: Bool { if case .move = kind { true } else { false } }

    var name: String {
        custom ?? CardRules.shared.suggestedName(title: title, project: task ? project?.text : nil)
    }

    var path: String {
        var file = name.trimmingCharacters(in: .whitespaces)
        if !file.isEmpty, !file.lowercased().hasSuffix(".md") { file += ".md" }
        return file.isEmpty ? "" : Paths.shared.child(folder: folder.text, name: file)
    }
}

/// Every folder of the vault, for the forms.
func allFolders(_ store: Browser) -> [Exact] {
    var result = [Exact("")], next = 0
    while next < result.count {
        let folder = result[next].text
        next += 1
        for item in (try? store.list(folder)) ?? [] where item.directory {
            result.append(Exact(Paths.shared.child(folder: folder, name: item.name)))
        }
    }
    return result.sorted { $0.text.localizedStandardCompare($1.text) == .orderedAscending }
}
