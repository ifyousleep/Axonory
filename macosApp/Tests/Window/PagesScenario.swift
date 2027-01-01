import SwiftUI
import VaultCore

/// Notes are read as pages: links lead on, the editor opens at the same place, and no file is changed.
@MainActor func pagesScenario() throws {
    let launch = editor.navigator.launchBrowser
    defer { editor.navigator.launchBrowser = launch }
    var sent = [URL]()
    editor.navigator.launchBrowser = { url, failed in
        sent.append(url)
        failed()
    }
    let folder = home.appendingPathComponent("pages")
    let steps = (1...120).map { "## Шаг \($0)\n\nСажаем **кедр** номер \($0) 🌲 и поливаем.\n" }.joined(separator: "\n")
    let files = [
        "Лес.md":
            "# Лес\n\nСм. [[Почва#Состав|состав]], [[Нет такой|пропажа]] и [сайт](https://example.invalid).\n\n"
            + "- [x] Выбрать место\n- [ ] Копать\n  1. глубже\n\n> Растёт\n> медленно.\n\n```\nlet a = 1\n\nlet b = 2\n```\n\n---\n\n"
            + steps,
        "Почва.md": "Песок. [[Лес]]\n\n\(String(repeating: "Строка о почве.\n\n", count: 80))## Состав\n\nГлина.\n",
        "Пусто.md": "",
    ]
    // The folder of a user, where other programs write, too.
    editor.vaults.select(.create(folder, copy: false))
    rest(editor)
    let vault = (editor.session.store as! WorkingBrowser).vault
    for (path, text) in files { _ = try vault.create(path: path, text: text).checked() }
    editor.navigator.reload()
    rest(editor)
    let shell = NSHostingController(rootView: Shell(editor: editor))
    shell.sceneBridgingOptions = .all
    let stage = NSWindow(contentViewController: shell)
    stage.setContentSize(NSSize(width: 1100, height: 620))
    stage.makeKeyAndOrderFront(nil)
    defer { stage.orderOut(nil) }
    @MainActor func open(_ path: String) {
        editor.navigator.go(Route.folder(Exact("")), note(path))
        rest(editor)
    }
    @MainActor func settle() { RunLoop.main.run(until: Date().addingTimeInterval(0.3)) }
    @MainActor func page() -> PageText.Field {
        spin { PlainText.note is PageText.Field && PlainText.note?.window != nil }
        settle()
        return PlainText.note as! PageText.Field
    }
    @MainActor func field() -> NSTextView {
        spin { PlainText.note.map { !($0 is PageText.Field) && $0.window != nil } ?? false }
        settle()
        return PlainText.note!
    }
    /// The first line that is seen.
    @MainActor func top(_ view: NSTextView) -> String {
        let text = view.string as NSString
        return text.substring(with: text.paragraphRange(for: NSRange(location: PlainText.top(view), length: 0)))
            .trimmingCharacters(in: CharacterSet(charactersIn: "# \n"))
    }
    @MainActor func click(_ name: String) {
        let view = page()
        let place = (view.string as NSString).range(of: name).location
        view.clicked(onLink: view.textStorage!.attribute(.link, at: place, effectiveRange: nil)!, at: place)
        rest(editor)
    }

    // An existing note is read. The signs are drawn, and the clipboard gets them back.
    open("Лес.md")
    var view = page()
    precondition(editor.notes.page != nil && !view.isEditable && view.isSelectable)
    precondition(view.string.hasPrefix("Лес\nСм. состав, пропажа") && !view.string.contains("**") && !view.string.contains("[["))
    view.selectAll(nil)
    let board = NSPasteboard(name: NSPasteboard.Name("axonory.test.\(UUID())"))
    defer { board.releaseGlobally() }
    precondition(view.writeSelection(to: board, types: view.writablePasteboardTypes))
    let copied = board.string(forType: .string)!
    precondition(
        copied.hasPrefix(
            "Лес\nСм. состав, пропажа и сайт.\n- [x] Выбрать место\n- [ ] Копать\n1. глубже\nРастёт\nмедленно.\nlet a = 1\n\nlet b = 2\n---\n"
        ),
        copied.prefix(300).debugDescription)
    precondition(!copied.contains("\u{FFFC}") && !copied.contains("\u{2028}") && !copied.contains("\u{202F}"))

    // A link that opens nothing says why, and the page stays.
    let forest = editor.session.place
    for name in ["пропажа", "сайт"] {
        click(name)
        precondition(editor.session.place == forest && !editor.writer.message.isEmpty && editor.session.depth == 0)
    }

    precondition(sent.map(\.absoluteString) == ["https://example.invalid"] && editor.writer.message.contains("browser"))

    let idn = MarkdownKt.markdown(source: "[Guide](https://пример.рф/?q=a|b)").first!.runs.first!.link!
    editor.navigator.follow(idn)
    precondition(sent.count == 2 && sent.last?.host == "xn--e1afmkfd.xn--p1ai" && sent.last?.query == "q=a%7Cb")
    editor.navigator.browseWeb("file:///tmp/x")
    precondition(sent.count == 2 && editor.writer.message.contains("unsupported"))

    // The editor opens at the line that was read, and the page returns to the line that was edited.
    let far = (view.string as NSString).range(of: "Шаг 60")
    PlainText.scroll(view, to: far.location)
    settle()
    precondition(top(view) == "Шаг 60", top(view))
    editor.notes.read(false)
    var text = field()
    precondition(editor.notes.page == nil && text.isEditable && top(text) == "Шаг 60", top(text))
    spin { stage.firstResponder === text }
    text.insertText("Заметка на полях. ", replacementRange: NSRange(location: NSNotFound, length: 0))
    rest(editor)
    precondition(editor.writer.draft.contains("Заметка на полях. ") && !editor.writer.clean)
    editor.notes.read(true)
    view = page()
    precondition(view.string.contains("Заметка на полях.") && top(view).contains("Шаг 60"), top(view))
    precondition(!editor.writer.clean, "Reading saves nothing")
    editor.notes.read(false)
    let again = field()
    precondition(again === text, "The editor must keep its undo history")
    text = again
    precondition(text.undoManager?.canUndo == true, "Nothing to undo")
    text.undoManager!.undo()
    rest(editor)
    precondition(editor.writer.clean && editor.writer.draft == files["Лес.md"])

    // The same shortcut for both ways, and Escape goes to the list from a page, too.
    editor.notes.read(true)
    view = page()
    precondition(stage.makeFirstResponder(view))
    view.keyDown(
        with: NSEvent.keyEvent(
            with: .keyDown, location: .zero, modifierFlags: [], timestamp: 0, windowNumber: stage.windowNumber, context: nil,
            characters: "\u{1B}", charactersIgnoringModifiers: "\u{1B}", isARepeat: false, keyCode: 53)!)
    spin { stage.firstResponder !== view }

    // The search goes through the page.
    PlainText.find(.showFindInterface)
    settle()
    precondition(view.enclosingScrollView!.isFindBarVisible)
    PlainText.find(.hideFindInterface)

    // A link leads to a part of another page and back to the line that was left.
    PlainText.scroll(view, to: (view.string as NSString).range(of: "Шаг 30").location)
    settle()
    let left = view.visibleRect.minY
    click("состав")
    spin { editor.session.landing == nil }
    view = page()
    precondition(editor.writer.doc?.id.path == "Почва.md" && editor.session.depth == 1)
    precondition(view.visibleRect.minY > 0 && view.visibleRect.maxY >= view.frame.height - 1, "The heading at the end is in sight")
    editor.navigator.back()
    rest(editor)
    view = page()
    precondition(editor.writer.doc?.id.path == "Лес.md" && editor.session.depth == 0)
    precondition(abs(view.visibleRect.minY - left) < 1, "\(view.visibleRect.minY) \(left)")

    // The header belongs to the editor. Without it the note is read again.
    editor.notes.toggleSource()
    rest(editor)
    precondition(editor.notes.page == nil && !editor.notes.readable)
    _ = field()
    editor.notes.toggleSource()
    rest(editor)
    _ = page()

    // Scrolling to the very top in reading mode scrolls the reused editor back to the top as well.
    editor.notes.read(false)
    text = field()
    PlainText.scroll(text, to: (text.string as NSString).range(of: "Шаг 60").location)
    settle()
    precondition(text.visibleRect.minY > 0)
    editor.notes.read(true)
    view = page()
    view.scroll(.zero)
    settle()
    precondition(view.visibleRect.minY == 0)
    editor.notes.read(false)
    text = field()
    precondition(text.visibleRect.minY == 0 && top(text) == "Лес", "\(text.visibleRect.minY) \(top(text))")
    editor.notes.read(true)
    _ = page()

    // Exact offset mapping across six long wiki links with short aliases.
    let wikiLinks = (1...6).map { "[[Очень длинное имя целевой заметки номер \($0) для проверки смещения|с\($0)]]" }.joined(separator: " ")
    let targetPhrase = "Целевая фраза после ссылок"
    let wikiSource = "\(wikiLinks) \(targetPhrase)"
    let wikiLayout = PageLayout(Details(id: "wiki", text: wikiSource, obstacle: nil, ways: LinkWays(), tooLong: false), size: 15)
    let expectedSrc = (wikiSource as NSString).range(of: targetPhrase).location
    let shownAt = (wikiLayout.text.string as NSString).range(of: targetPhrase).location
    precondition(expectedSrc >= 390, "\(expectedSrc)")
    precondition(wikiLayout.source(shownAt) == expectedSrc, "\(wikiLayout.source(shownAt)) != \(expectedSrc)")
    precondition(wikiLayout.shown(expectedSrc) == shownAt, "\(wikiLayout.shown(expectedSrc)) != \(shownAt)")

    // Another program has changed a file that nobody edits here. The page shows it, and the links are looked up again.
    try Data("Лес вырублен, [[Почва]].\n".utf8).write(to: folder.appendingPathComponent("Лес.md"))
    editor.navigator.reload()
    rest(editor)
    view = page()
    precondition(view.string.hasPrefix("Лес вырублен"))

    // Saving from Reading mode refreshes the page against the saved document (clearing the draft obstacle).
    editor.notes.read(false)
    let savedText = "Лес обновлён, [[Почва]].\n"
    editor.notes.edit(savedText, session: editor.notes.opened)
    rest(editor)
    editor.notes.read(true)
    _ = page()
    precondition(editor.notes.page?.obstacle == .draft)
    editor.notes.save()
    rest(editor)
    _ = page()
    precondition(editor.notes.page?.obstacle == nil)
    try Data(files["Лес.md"]!.utf8).write(to: folder.appendingPathComponent("Лес.md"))
    editor.navigator.reload()
    rest(editor)

    // The editor behind a page goes together with its note.
    weak var gone: NSTextView?
    autoreleasepool {
        open("Почва.md")
        _ = page()
        editor.notes.read(false)
        gone = field()
        editor.notes.read(true)
        _ = page()
        open("Лес.md")
        _ = page()
    }
    spin { gone == nil }

    // There is nothing to read in an empty note, and a new one is there to be written.
    open("Пусто.md")
    precondition(editor.notes.page == nil && !editor.notes.readable)
    _ = field()
    fill(.note) { $0.title = "Кора" }
    precondition(editor.notes.page == nil && editor.notes.readable && editor.writer.draft == "# Кора\n")
    editor.navigator.go(Route.folder(Exact("")), note("Почва.md"))
    rest(editor)
    precondition(editor.notes.page != nil)
    precondition(words(folder.appendingPathComponent("Почва.md")) == files["Почва.md"])

    // The demo has links between its files, too.
    let demo = app.appendingPathComponent("Demo")
    try disk.createDirectory(at: demo, withIntermediateDirectories: true)
    try Data("Pick [[Garden|the garden]].\n".utf8).write(to: demo.appendingPathComponent("Inbox.md"))
    try Data("# Garden\n".utf8).write(to: demo.appendingPathComponent("Garden.md"))
    editor.vaults.select(.demo)
    rest(editor)
    open("Inbox.md")
    click("the garden")
    precondition(editor.writer.doc?.id.path == "Garden.md" && editor.session.depth == 1 && editor.notes.page != nil)
    editor.navigator.back()
    rest(editor)
    precondition(editor.writer.doc?.id.path == "Inbox.md" && editor.session.depth == 0)
}
