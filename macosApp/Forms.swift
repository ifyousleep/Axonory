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

    var label: String { title.trimmingCharacters(in: .whitespaces) }
    var task: Bool { if case .task = kind { true } else { false } }
    /// Tasks and projects have a title, the others are only a file.
    var titled: Bool { if case .project = kind { true } else { task } }
    var isMove: Bool { if case .move = kind { true } else { false } }

    var name: String {
        if let custom { return custom }
        guard !label.isEmpty else { return "" }
        var name = (task ? (project.map { $0.text + " — " } ?? "") : "") + label
        name = VaultFolder.shared.portable(name: String(name.map { $0.isNewline ? "-" : $0 }))
        while name.utf8.count > 117 { name.removeLast() } // the core allows 120 bytes with .md
        return name.trimmingCharacters(in: .whitespaces) + ".md"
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
        if form.titled, !form.title.isEmpty {
            if form.label.isEmpty { title = "Введите название" }
            else if form.label.utf16.count > 1024 { title = "Не более 1024 символов" }
            else if form.label.unicodeScalars.contains(where: { $0.properties.generalCategory == .control }) {
                title = "Введите одну строку"
            } else if case .project = form.kind {
                if !Paths.shared.validName(name: form.label) { title = "В имени проекта нельзя / и \\" }
                else if board?.hasDescription(name: form.label) == true { title = "Проект с таким именем уже существует" }
            }
        }
        if form.task, board != nil {
            if let name = form.project {
                if receiving(name) == nil { project = "Проект не принимает задачи. Проверьте, что описание у него одно." }
            } else if receivers.isEmpty { project = "Сначала создайте проект с описанием" }
        }
        var file: String?, path = form.path
        let base = (path.components(separatedBy: "/").last ?? "").dropLast(3)
        if !path.isEmpty {
            if form.name.contains(where: { "/\\".contains($0) }) { file = "В имени файла нельзя / и \\" }
            else if base.isEmpty { file = "Введите имя файла" }
            else if form.custom != nil, base.last?.isWhitespace == true { file = "Уберите пробел перед .md" }
            else if Paths.shared.document(vault: form.vault, path: path) == nil {
                file = path.components(separatedBy: "/").last!.utf8.count > 120 ? "Имя файла слишком длинное" : "Недопустимое имя файла"
            } else if location != nil, form.custom != nil, !VaultFolder.shared.validName(name: form.name.trimmingCharacters(in: .whitespaces)) {
                file = "Имя не начинается с точки и не содержит \" * : < > ? |"
            } else if board?.containsPath(path: path) == true {
                if case .move(let version) = form.kind { path = version.address.path }
                // Only a new spelling of the same name may take its own place.
                if path.lowercased() != form.path.lowercased() || !form.isMove { file = "Этот путь занят. Измените имя файла." }
            }
        }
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
