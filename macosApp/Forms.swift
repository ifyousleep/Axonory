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

extension Editor {
    /// What stops the form, next to the field it is about. The core checks everything again.
    func problems(in form: Form) -> (title: String?, project: String?, file: String?) {
        guard made(form) == nil else { return (nil, nil, nil) } // the file is there, nothing to correct
        var title: String?, project: String?
        if form.titled {
            title = CardRules.shared.titleFlaw(title: form.title, project: !form.task, board: board)?.text
        }
        if form.task, board != nil {
            if let name = form.project {
                if receiving(name) == nil { project = "Проект не принимает задачи. Проверьте, что описание у него одно." }
            } else if receivers.isEmpty { project = "Сначала создайте проект с описанием" }
        }
        // The folder has its own field here, so a separator can only be a mistake.
        if form.name.contains(where: { "/\\".contains($0) }) { return (title, project, "В имени файла нельзя / и \\") }
        var moving: Version?
        if case .move(let version) = form.kind { moving = version }
        let file = CardRules.shared.pathFlaw(vault: form.vault, path: form.path, strict: true, portable: location != nil,
                                             board: board, moving: moving)?.text
        return (title, project, file)
    }

    func ready(_ form: Form) -> Bool {
        let problems = problems(in: form)
        guard made(form) == nil, problems.title == nil, problems.project == nil, problems.file == nil, !form.path.isEmpty else { return false }
        switch form.kind {
        case .task: return !form.label.isEmpty && form.priority != nil && form.project.flatMap(receiving) != nil
        case .project: return !form.label.isEmpty
        case .note: return true
        case .move(let version): return !version.address.path.utf8.elementsEqual(form.path.utf8)
        }
    }
}
