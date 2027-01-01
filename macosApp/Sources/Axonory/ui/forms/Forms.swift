import Foundation
import VaultCore

/// The shared form with names that Swift does not mix up.
struct Form: Identifiable {
    enum Kind {
        case task, project, note, folder
        case move(Version)
    }
    private var form: VaultCore.Form
    init(_ form: VaultCore.Form) { self.form = form }
    var core: VaultCore.Form { form }

    private mutating func set(title: String? = nil, project: String?, priority: Priority?, folder: String? = nil, custom: String?) {
        form = VaultCore.Form(
            kind: form.kind, vault: form.vault, id: form.id, title: title ?? form.title, project: project,
            priority: priority, folder: folder ?? form.folder, custom: custom, assign: form.assign, path: form.path,
            entry: form.entry)
    }

    var id: String { form.id }
    var vault: String { form.vault }
    var title: String {
        get { form.title }
        set { set(title: newValue, project: form.project, priority: form.priority, custom: form.custom) }
    }
    var project: Exact? {
        get { form.project.map(Exact.init) }
        set { set(project: newValue?.text, priority: form.priority, custom: form.custom) }
    }
    var priority: Priority? {
        get { form.priority }
        set { set(project: form.project, priority: newValue, custom: form.custom) }
    }
    var folder: Exact {
        get { Exact(form.folder) }
        set { set(project: form.project, priority: form.priority, folder: newValue.text, custom: form.custom) }
    }
    /// The file name typed by the user. Until then it follows the title.
    var custom: String? {
        get { form.custom }
        set { set(project: form.project, priority: form.priority, custom: newValue) }
    }

    var kind: Kind {
        switch form.kind {
        case let move as FormKindMove: .move(move.version)
        case is FormKindTask: .task
        case is FormKindProject: .project
        case is FormKindFolder: .folder
        default: .note
        }
    }
    var task: Bool { form.kind is FormKindTask }
    var isProject: Bool { form.kind is FormKindProject }
    var isFolder: Bool { form.kind is FormKindFolder }
    var isMove: Bool { form.kind is FormKindMove }
    /// The note that goes to the new project right after its creation.
    var assign: String? { form.assign }
    /// The entry of the Inbox that waits for the new project.
    var entry: String? { form.entry }
    var name: String { form.name }
    var path: String { form.target }
}

extension Form.Kind {
    var core: any FormKind {
        switch self {
        case .task: FormKindTask.shared
        case .project: FormKindProject.shared
        case .note: FormKindNote.shared
        case .folder: FormKindFolder.shared
        case .move(let version): FormKindMove(version: version)
        }
    }
}
