import SwiftUI
import VaultCore

/// Reading and editing replace the text view of a card. The keyboard, the place in the text and undo go on.
@MainActor func cardTextScenario() throws {
    let folder = home.appendingPathComponent("cards")
    editor.vaults.select(.create(folder, copy: false))
    rest(editor)
    let vault = (editor.session.store as! WorkingBrowser).vault
    let steps = (1...120).map { "## Шаг \($0)\n\nСажаем **кедр** номер \($0) 🌲 и поливаем.\n" }.joined(separator: "\n")
    let file = "---\ntype: task\ntitle: Кедр\nproject: Лес\nstatus: open\nсвоё: [а, б]  # да\n---\n# Кедр\n\n\(steps)"
        .replacingOccurrences(of: "\n", with: "\r\n")
    _ = try vault.create(path: "Лес.md", text: "---\ntype: project\nproject: Лес\n---\n").checked()
    let task = try vault.create(path: "Кедр.md", text: file).checked().document!.version!.noteId
    @MainActor func bytes() -> String {
        undated(String(decoding: try! Data(contentsOf: folder.appendingPathComponent("Кедр.md")), as: UTF8.self))
    }
    editor.navigator.reload()
    rest(editor)
    editor.navigator.go(.project(Exact("Лес")), .card(task))
    rest(editor)
    @MainActor func window() -> NSWindow {
        let shell = NSHostingController(rootView: Shell(editor: editor))
        shell.sceneBridgingOptions = .all
        let window = NSWindow(contentViewController: shell)
        window.isReleasedWhenClosed = false
        window.setContentSize(NSSize(width: 1100, height: 620))
        window.makeKeyAndOrderFront(nil)
        return window
    }
    @MainActor func destroy(_ window: NSWindow) {
        window.orderOut(nil)
        window.contentViewController = nil
        window.close()
    }
    @MainActor func settle() { RunLoop.main.run(until: Date().addingTimeInterval(0.3)) }
    @MainActor func top(_ view: NSTextView) -> String {
        let text = view.string as NSString
        return text.substring(with: text.paragraphRange(for: NSRange(location: PlainText.top(view), length: 0)))
            .trimmingCharacters(in: CharacterSet(charactersIn: "# \n"))
    }

    // A window that was put away is still alive and shows the same card. It neither takes a request nor gets the keyboard for it.
    let old = window()
    spin { PlainText.note is PageText.Field && PlainText.note?.window === old }
    settle()
    let hidden = PlainText.note!
    old.orderOut(nil)
    let stage = window()
    defer { destroy(stage) }
    /// The text in the window, once it is a page or an editor.
    @MainActor func shown(page: Bool) -> NSTextView {
        spin { PlainText.note.map { ($0 is PageText.Field) == page && $0.window === stage } ?? false }
        settle()
        return PlainText.note!
    }
    _ = shown(page: true)
    precondition(hidden.window === old && PlainText.note !== hidden)
    precondition(old.makeFirstResponder(nil))
    for _ in 0..<3 {
        editor.navigator.focus(.list)
        spin { stage.firstResponder is NSTableView }
        settle()
        editor.navigator.focus(.detail)
        spin { stage.firstResponder === PlainText.note }
        settle()
        precondition(PlainText.typing && PlainText.note?.window === stage && old.firstResponder !== hidden)
        precondition(editor.session.wanted == nil)
    }
    destroy(old)
    settle()

    // The command of ⌘E, while the keyboard is in the text that goes away. The editor opens at the line that was read.
    var view = shown(page: true)
    PlainText.scroll(view, to: (view.string as NSString).range(of: "Шаг 60").location)
    settle()
    precondition(top(view) == "Шаг 60", top(view))
    precondition(stage.makeFirstResponder(view))
    editor.navigator.flip()
    rest(editor)
    var text = shown(page: false)
    spin { stage.firstResponder === text }
    precondition(PlainText.typing && text.isEditable && top(text) == "Шаг 60", top(text))
    let before = editor.writer.draft

    // A property changes next to the text. The same view goes on with its cursor and its way back.
    let line = (text.string as NSString).range(of: "Шаг 60")
    text.setSelectedRange(NSRange(location: NSMaxRange(line), length: 0))
    text.insertText(" и полив", replacementRange: NSRange(location: NSNotFound, length: 0))
    rest(editor)
    let caret = text.selectedRange()
    precondition(caret.location == NSMaxRange(line) + 8 && !editor.writer.clean)
    editor.projects.set(editor.projects.task!, status: .active)
    rest(editor)
    let changed = file.replacingOccurrences(of: "status: open", with: "status: in-progress")
    let added = changed.replacingOccurrences(of: "## Шаг 60\r\n", with: "## Шаг 60 и полив\r\n")
    precondition(bytes().utf8.elementsEqual(added.utf8))
    precondition(PlainText.note === text && text.selectedRange() == caret && editor.writer.clean)
    precondition(text.undoManager?.canUndo == true, "Nothing to undo")
    text.undoManager!.undo()
    rest(editor)
    precondition(editor.writer.draft == before && !editor.writer.clean)

    // The way back saves the text and returns to the same line, again with the keyboard.
    precondition(stage.makeFirstResponder(text))
    editor.navigator.flip()
    rest(editor)
    view = shown(page: true)
    spin { stage.firstResponder === view }
    precondition(PlainText.typing && editor.writer.doc == nil && top(view) == "Шаг 60", top(view))
    precondition(bytes().utf8.elementsEqual(changed.utf8))

    // The keyboard stays where the user takes it afterwards.
    editor.navigator.flip()
    rest(editor)
    text = shown(page: false)
    spin { stage.firstResponder === text }
    precondition(stage.makeFirstResponder(nil))
    settle()
    precondition(stage.firstResponder !== text, "The text has taken the keyboard back")
    editor.navigator.flip()
    rest(editor)
    view = shown(page: true)
    spin { stage.firstResponder === view }

    // Even right after the text has got it.
    @MainActor func menus(_ view: NSView) -> [PopUp.Button] { (view as? PopUp.Button).map { [$0] } ?? view.subviews.flatMap(menus) }
    editor.navigator.flip()
    spin { PlainText.typing && PlainText.note?.isEditable == true && menus(stage.contentView!).contains(where: \.isEnabled) }
    let menu = menus(stage.contentView!).first(where: \.isEnabled)!
    precondition(stage.makeFirstResponder(menu))
    settle()
    precondition(stage.firstResponder === menu, "The text has taken the keyboard back")

    // Looking at the files again asks for nothing, so it leaves the keyboard alone.
    editor.navigator.reload()
    rest(editor)
    settle()
    precondition(stage.firstResponder !== PlainText.note, "The text has taken the keyboard at a refresh")

    // The whole file has another view, too. Nothing is written for a look at it.
    editor.notes.toggleSource()
    rest(editor)
    text = shown(page: false)
    spin { stage.firstResponder === text }
    precondition(undated(text.string) == changed.replacingOccurrences(of: "\r\n", with: "\n"))

    // A save dates the source on the screen. The cursor stays with its words, and the way back stays, too.
    let source = text.string
    let past = source.replacingOccurrences(of: "updated: '[^']+'", with: "updated: '2026-01-01T00:00:00Z'", options: .regularExpression)
    try Data(past.replacingOccurrences(of: "\n", with: "\r\n").utf8).write(to: folder.appendingPathComponent("Кедр.md"))
    editor.navigator.reload()
    rest(editor)
    text = shown(page: false)
    spin { text.string == past }
    let word = (text.string as NSString).range(of: "Шаг 60")
    text.setSelectedRange(NSRange(location: NSMaxRange(word), length: 0))
    text.insertText("!", replacementRange: NSRange(location: NSNotFound, length: 0))
    editor.notes.save()
    rest(editor)
    settle()
    precondition(PlainText.note === text && !text.string.contains("2026-01-01T") && text.string == editor.writer.draft)
    precondition(text.selectedRange() == NSRange(location: NSMaxRange(word) + 1, length: 0) && editor.writer.clean)
    precondition(text.undoManager?.canUndo == true, "The date has taken the history away")
    text.undoManager!.undo()
    rest(editor)
    precondition(undated(text.string) == undated(past) && !text.string.contains("2026-01-01T"))
    editor.notes.save()
    rest(editor)
    precondition(editor.writer.header?.updated?.precision == .moment && editor.writer.header?.created?.text.isEmpty == false)
    editor.notes.toggleSource()
    rest(editor)
    text = shown(page: false)
    spin { stage.firstResponder === text }
    precondition(text.string == before && bytes().utf8.elementsEqual(changed.utf8))
}
