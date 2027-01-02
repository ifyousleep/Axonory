import SwiftUI
import VaultCore

@MainActor let disk = FileManager.default
// Foundation can spell the same temporary directory as either /var or /private/var.
let home = URL(fileURLWithPath: ProcessInfo.processInfo.environment["CFFIXED_USER_HOME"]!).resolvingSymlinksInPath()
let support = try! FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
let app = support.appendingPathComponent(Bundle.main.bundleIdentifier!)

/// Stands in for the app itself, which has its own entry point.
enum Axonory { static let window = "vault" }

func spin(file: StaticString = #fileID, line: UInt = #line, _ done: () -> Bool) {
    let limit = Date().addingTimeInterval(20)
    while !done() {
        precondition(Date() < limit, "Timed out", file: file, line: line)
        RunLoop.main.run(until: Date().addingTimeInterval(0.005))
    }
}
/// Waits for the current step, the queued one and the draft.
@MainActor func rest(_ editor: Editor, file: StaticString = #fileID, line: UInt = #line) {
    spin(file: file, line: line) { !editor.busy && editor.writer.keeping != .writing }
    RunLoop.main.run(until: Date().addingTimeInterval(0.02))
    spin(file: file, line: line) { editor.writer.resting }
}
@MainActor func stopEditor() {
    editor?.close()
    editor?.writer.drain()
    editor = nil
}

@MainActor func start() -> Editor {
    stopEditor()
    let editor = Editor()
    rest(editor)
    return editor
}
func note(_ path: String) -> Pick { .note(Exact(path)) }
func folder(_ path: String) -> Route { .folder(Exact(path)) }
@MainActor func type(_ text: String, _ editor: Editor) {
    editor.notes.edit(text, session: editor.notes.opened)
    rest(editor)
}
/// What the end of the process or a refused write leaves behind. The editor itself saves its text on the way out.
@MainActor func leaveDraft(_ path: String, _ change: (String) -> String) throws {
    let open = try core.read(path: path).checked().document!
    precondition(open.checkpoint(value: change(open.body)))
}
/// The stored copy of a note, found by its text.
@MainActor func stored(_ text: String, _ vault: String) throws -> URL {
    let root = app.appendingPathComponent("Working/" + vault)
    return try disk.contentsOfDirectory(at: root, includingPropertiesForKeys: nil).first {
        !VaultFolder.shared.registry(name: $0.lastPathComponent)
            && !VaultFolder.shared.derived.contains($0.lastPathComponent)
            && (try? String(contentsOf: $0, encoding: .utf8))?.contains(text) == true
    }!
}

/// What the user has written in a file. The vault dates a note on its own, in the header.
func words(_ file: URL) -> String { Note(original: String(decoding: try! Data(contentsOf: file), as: UTF8.self)).body }
/// A file without the dates of the vault. All its other bytes are as they were.
func undated(_ text: String) -> String {
    let date = "(?m)^(created|updated): '[0-9TZ:.-]+'\\r?\\n"
    return text.replacingOccurrences(of: date, with: "", options: .regularExpression)
}

// What one scenario leaves to the next.
@MainActor var editor: Editor!
/// The imported vault and the demo that was added after it.
@MainActor var first = ""
@MainActor var second = ""
/// The private files of the first vault.
@MainActor var index: URL!
@MainActor var core: WorkingVault { (editor.session.store as! WorkingBrowser).vault }
/// A task that several scenarios change.
@MainActor var water = ""
/// The last task of its project.
@MainActor var alone = ""
@MainActor let garden = Exact("Огород")
@MainActor let yard = Exact("Двор")

@MainActor func crash(_ mode: String, after delay: TimeInterval) throws {
    stopEditor()
    let child = Process()
    let pipe = Pipe()
    child.executableURL = Bundle.main.executableURL
    child.arguments = [mode]
    child.standardOutput = pipe
    try child.run()
    precondition(String(decoding: pipe.fileHandleForReading.availableData, as: UTF8.self) == "ready\n")
    Thread.sleep(forTimeInterval: delay)
    kill(child.processIdentifier, SIGKILL)
    child.waitUntilExit()
    precondition(child.terminationReason == .uncaughtSignal)
}

let source = home.appendingPathComponent("source")
let files = [
    "a.md": "альфа", "b.md": "бета", "c.md": "гамма", "Озеро.md": "занято", "Дом/Глубже/d.md": "дельта",
    "Сад/Спорная.md": "---\ntype: task\nproject: Сад\nstatus: неизвестно\n---\nспорная",
    "Огород.md": "---\ntype: project\nproject: Огород\n---\n", "Двор.md": "---\ntype: project\nproject: Двор\n---\n",
    "Сад/Полив.md": "---\ntype: task\nproject: Сад\nstatus: open\n---\nполив",
]

@MainActor func fill(_ kind: Form.Kind, _ change: (inout Form) -> Void) {
    editor.forms.propose(kind)
    spin { editor.forms.form != nil && !editor.busy }
    var form = editor.forms.form!
    change(&form)
    editor.forms.submit(form)
    rest(editor)
    precondition(editor.forms.form == nil, editor.forms.refused ?? "")
}

@MainActor func find(_ path: String) -> KnowledgeNote {
    (editor.session.board!.openTasks + editor.session.board!.doneTasks).compactMap {
        editor.session.board!.note(id: $0.change.expected.noteId)
    }.first { $0.path == path }!
}

@MainActor func text(_ path: String) throws -> String {  // the committed file, found in the vault by the core
    let id = (try core.read(path: path).checked().document!.version!).noteId
    return String(decoding: try Data(contentsOf: index.appendingPathComponent(id + ".md")), as: UTF8.self)
}

/// Presses the controls that are really on the screen. They are found as VoiceOver finds them.
@MainActor struct Hand {
    let window: NSWindow

    init(_ window: NSWindow) {
        self.window = window
        // SwiftUI builds its tree only for somebody who asks for it.
        _ = NSApplication.shared.perform(
            NSSelectorFromString("accessibilitySetValue:forAttribute:"), with: NSNumber(true), with: "AXEnhancedUserInterface" as NSString)
    }

    private func ask(_ node: NSObject, _ name: String) -> Any? {
        let selector = NSSelectorFromString(name)
        if node.responds(to: selector), let result = node.perform(selector) { return result.takeUnretainedValue() }
        // Native outline rows can expose their children only through the attribute API.
        let attribute = NSSelectorFromString("accessibilityAttributeValue:")
        guard node.responds(to: attribute) else { return nil }
        return node.perform(attribute, with: "AX" + name.dropFirst("accessibility".count))?.takeUnretainedValue()
    }
    private func words(_ node: NSObject) -> [String] {
        ["accessibilityLabel", "accessibilityTitle"].compactMap {
            let found = ask(node, $0)
            return found as? String ?? (found as? NSAttributedString)?.string
        }
    }
    private func nodes(_ node: NSObject) -> [NSObject] {
        [node] + ((ask(node, "accessibilityChildren") as? [NSObject]) ?? []).flatMap(nodes)
    }

    /// Every sheet and alert above the window comes first.
    private var roots: [NSObject] {
        window.sheets.flatMap { sheet in Hand(sheet).roots } + [window.contentView!]
    }

    func hasValue(_ value: String, for label: String) -> Bool {
        roots.lazy.flatMap(nodes).contains { words($0).contains(label) && ask($0, "accessibilityValue") as? String == value }
    }

    /// Plain text has its words in its value or in its label, whichever SwiftUI chose.
    func shows(_ text: String) -> Bool {
        roots.lazy.flatMap(nodes).contains { ask($0, "accessibilityValue") as? String == text || words($0).contains(text) }
    }

    func button(_ title: String) -> NSObject? {
        roots.lazy.flatMap(nodes).first {
            (ask($0, "accessibilityRole") as? String).map { $0 == "AXButton" } == true && words($0).contains(title)
        }
    }

    func press(_ title: String, file: StaticString = #fileID, line: UInt = #line) {
        var found: NSObject?
        spin(file: file, line: line) {
            found = button(title)
            return found != nil
        }
        let ready = found!.value(forKey: "accessibilityEnabled") as? Bool ?? true
        precondition(ready, "\(title) is disabled", file: file, line: line)
        _ = found!.perform(NSSelectorFromString("accessibilityPerformPress"))
    }
}
