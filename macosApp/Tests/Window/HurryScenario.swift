import SwiftUI
import VaultCore

/// What is pressed or typed while a short step runs. The controls look ready then, so nothing may get lost, be done twice
/// or reach another note. Every part names itself, and all of them are reported together.
@MainActor func hurryScenario() throws {
    editor = start()
    editor.writer.speaks = { _ in }
    let place = home.appendingPathComponent("hurry")
    editor.vaults.select(.create(place, copy: false))
    rest(editor)
    let vault = editor.session.vault!
    let roof = Route.project(Exact("Roof"))
    fill(.project) { $0.title = "Roof" }
    for title in ["Nails", "Tiles", "Beams"] { fill(.task) { ($0.title, $0.project, $0.priority) = (title, Exact("Roof"), .medium) } }
    for title in ["Plan", "Costs"] { fill(.note) { ($0.title, $0.project) = (title, Exact("Roof")) } }

    let host = NSHostingController(rootView: Shell(editor: editor))
    host.sceneBridgingOptions = .all
    let stage = NSWindow(contentViewController: host)
    stage.isReleasedWhenClosed = false
    stage.setContentSize(NSSize(width: 1180, height: 740))
    stage.makeKeyAndOrderFront(nil)
    defer {
        stage.orderOut(nil)
        stage.contentViewController = nil
        stage.close()
    }
    let hand = Hand(stage)

    /// A short step of something else. The window does not show it, and the core would drop another one.
    func hurry(_ time: TimeInterval = 0.12, _ change: @escaping () -> Void = {}) {
        editor.writer.perform({ Thread.sleep(forTimeInterval: time) }, apply: change)
        precondition(editor.busy && !editor.writer.slow)
    }
    /// The commands that waited are over, too.
    func settle() {
        for _ in 0..<3 {
            rest(editor)
            RunLoop.main.run(until: Date().addingTimeInterval(0.03))
        }
        rest(editor)
    }
    func go(_ route: Route, _ pick: Pick? = nil) {
        editor.navigator.go(route, pick)
        settle()
    }
    func row(_ title: String) -> KnowledgeNote? {
        let board = editor.session.board!
        return (board.openTasks + board.doneTasks).compactMap { board.note(id: $0.change.expected.noteId) }.first {
            $0.displayTitle == title
        }
    }
    func card(_ title: String) { go(roof, .card(row(title)!.version.noteId)) }
    func disk(_ path: String) -> String { (try? String(contentsOf: place.appendingPathComponent(path), encoding: .utf8)) ?? "" }
    func trash() -> [Trashed] { editor.session.trash ?? [] }
    func quiet(_ window: NSWindow) { spin { window.sheets.isEmpty } }

    var here = ""
    var broken = [String]()
    func part(_ name: String, _ run: () throws -> Void) throws {
        here = name
        quiet(stage)
        try run()
        settle()
    }
    func expect(_ good: Bool, _ what: String, line: UInt = #line) {
        guard !good else { return }
        broken.append("\(here), \(line): \(what)")
        FileHandle.standardError.write(Data((broken.last! + "\n").utf8))
    }

    // MARK: Deletion and the trash

    let beams = row("Beams")!.path
    try part("Delete") {
        card("Beams")
        editor.trash.ask(row("Beams")!.version)
        settle()
        spin { !stage.sheets.isEmpty }
        // Cancel comes after the confirmation and before the step: the last word counts.
        hurry()
        hand.press("Move to Trash")
        editor.trash.send(TrashIntentKeep.shared)
        settle()
        expect(row("Beams") != nil, "A cancelled deletion must not happen")
        quiet(stage)
        editor.trash.ask(row("Beams")!.version)
        settle()
        spin { !stage.sheets.isEmpty }
        hurry()
        hand.press("Move to Trash")
        settle()
        expect(row("Beams") == nil, "The confirmed deletion is lost")
        if row("Beams") != nil { editor.trash.send(TrashIntentDelete.shared) }
        settle()
        quiet(stage)
    }

    try part("Restore") {
        go(.trash)
        go(.trash, .card(trash()[0].version.noteId))
        hurry()
        hand.press("Restore")
        hand.press("Restore")
        settle()
        expect(trash().isEmpty, "Restore is lost")
        expect(editor.writer.message.contains("Restored"), "The second press must not look like a failure: \(editor.writer.message)")
        expect(disk(beams).contains("Beams"), "The file is not back")
        go(roof)
        expect(row("Beams") != nil, "The task is not back")
    }

    try part("Purge") {
        fill(.task) { ($0.title, $0.project) = ("Waste", Exact("Roof")) }
        settle()
        editor.trash.ask(row("Waste")!.version)
        settle()
        editor.trash.send(TrashIntentDelete.shared)
        settle()
        quiet(stage)
        go(.trash)
        go(.trash, .card(trash()[0].version.noteId))
        hand.press("Delete Permanently…")
        spin { !stage.sheets.isEmpty }
        hurry()
        hand.press("Delete Permanently")
        quiet(stage)
        settle()
        expect(trash().isEmpty, "The confirmed erasing is lost")
        expect(editor.trash.state.purging == nil, "The question has come back")
    }

    // MARK: Inbox

    func think(_ text: String) {
        editor.inbox.thought = text
        editor.inbox.capture()
        settle()
    }
    func entry(_ text: String) -> String? { editor.session.lists.inbox.first { $0.text.contains(text) }?.expected.noteId }

    try part("Triage") {
        think("Buy a ladder")
        think("Call the neighbour")
        let ladder = entry("ladder")!
        let neighbour = entry("neighbour")!
        go(.inbox, .card(ladder))
        editor.inbox.reviews[ladder] = Review(kind: .task, project: Exact("Roof"), title: "Ladder")
        settle()
        hurry()
        hand.press("Create Task")
        hand.press("Create Task")
        settle()
        expect(entry("ladder") == nil, "Triage is lost")
        expect(entry("neighbour") == neighbour, "Another entry was filed")

        // The way back from the strip above the list.
        if entry("ladder") != nil { editor.inbox.triage(ladder) }
        settle()
        hurry()
        hand.press("Undo")
        settle()
        expect(entry("ladder") != nil, "Undo of a triage is lost")
        if entry("ladder") == nil { editor.inbox.undo() }
        settle()

        // The fields that were seen are not the ones that would be used.
        let back = entry("ladder")!
        go(.inbox, .card(back))
        editor.inbox.reviews[back] = Review(kind: .task, project: Exact("Roof"), title: "Ladder")
        hurry { editor.inbox.reviews[back] = Review(kind: .note, project: Exact("Roof"), title: "Something else") }
        editor.inbox.triage(back)
        settle()
        expect(entry("ladder") != nil, "An entry was filed with fields that nobody has confirmed")
        expect(!editor.writer.message.isEmpty, "Nobody is told that the entry was not filed")

        // An arrow has chosen the next entry before the command.
        go(.inbox, .card(neighbour))
        editor.inbox.reviews[neighbour] = Review(kind: .task, project: Exact("Roof"), title: "Neighbour")
        hurry()
        editor.navigator.go(.inbox, .card(back))
        editor.inbox.triage(neighbour)
        settle()
        expect(entry("ladder") != nil && entry("neighbour") != nil, "A command has reached an entry that is not open")
        expect(!editor.writer.message.isEmpty, "Nobody is told about the entry that was left")
    }

    try part("Capture") {
        editor.inbox.thought = "Third thought"
        hurry()
        editor.inbox.capture()
        editor.inbox.capture()
        settle()
        expect(editor.session.lists.inbox.filter { $0.text.contains("Third") }.count == 1, "The thought is lost or doubled")
        editor.inbox.thought = ""
        settle()
    }

    // MARK: Cards

    try part("Undo of a card") {
        card("Tiles")
        editor.projects.set(row("Nails")!, status: .active)
        settle()
        expect(row("Nails")?.status == .active, "The status")
        hurry()
        hand.press("Undo")
        settle()
        expect(row("Nails")?.status == .open, "Undo of a status is lost")
    }

    try part("Reload") {
        go(.notes(Exact("Roof")))
        card("Tiles")
        let path = row("Tiles")!.path
        try Data((disk(path) + "\nFrom outside\n").utf8).write(to: place.appendingPathComponent(path))
        hurry()
        editor.navigator.reload()
        editor.navigator.reload()
        settle()
        expect(editor.session.details?.text.contains("From outside") == true, "Reload is lost")
        editor.navigator.reload()
        settle()
    }

    try part("Drafts of a card") {
        let path = row("Tiles")!.path
        try leaveDraft(path) { $0 + "\nkept words" }
        editor.navigator.reload()
        settle()
        card("Tiles")
        hurry()
        hand.press("Save")
        settle()
        expect(disk(path).contains("kept words"), "Save of a draft is lost")
        if !disk(path).contains("kept words") { editor.drafts.save(row("Tiles")!) }
        settle()

        try leaveDraft(path) { $0 + "\nuseless words" }
        editor.navigator.reload()
        settle()
        hand.press("Discard Changes…")
        spin { !stage.sheets.isEmpty }
        hurry()
        hand.press("Discard Changes")
        quiet(stage)
        settle()
        expect(!editor.drafted.contains(row("Tiles")!.version.noteId), "The confirmed discarding is lost")
        if editor.drafted.contains(row("Tiles")!.version.noteId) {
            editor.drafts.ask(row("Tiles")!)
            editor.discardDraft()
        }
        settle()
        expect(!disk(path).contains("useless"), "The discarded text is in the file")
    }

    // MARK: The editor

    func field() -> NSTextView { PlainText.note! }
    let anywhere = NSRange(location: NSNotFound, length: 0)
    /// A real text view of the window takes the letters, as from the keyboard.
    func key(_ text: String) { for sign in text { field().insertText(String(sign), replacementRange: anywhere) } }
    func paper(_ title: String) -> KnowledgeNote {
        let known = editor.session.lists.notes(nil).flatMap(\.rows).map(\.note)
        let found = known.first { $0.path.hasSuffix(title + ".md") }
        precondition(found != nil, "\(known.map(\.path))")
        return found!
    }
    func open(_ title: String) {
        go(.notes(Exact("Roof")))
        go(.notes(Exact("Roof")), .card(paper(title).version.noteId))
        editor.notes.read(false)
        settle()
        spin { editor.notes.page == nil && PlainText.note.map { !($0 is PageText.Field) && $0.isEditable && $0.window === stage } == true }
        stage.makeFirstResponder(field())
        field().setSelectedRange(NSRange(location: field().string.utf16.count, length: 0))
    }
    func body(_ title: String) -> String { disk(paper(title).path) }

    try part("Typing") {
        open("Plan")
        key("one ")
        settle()
        let view = field()
        hurry()
        key("two ")
        expect(view.string.hasSuffix("one two "), "Letters are refused: \(view.string.debugDescription)")
        view.undoManager?.undo()
        view.undoManager?.redo()
        settle()
        key("three")
        settle()
        expect(field() === view && view.string.hasSuffix("one two three"), "The view: \(view.string.debugDescription)")
        expect(editor.writer.draft.hasSuffix("one two three"), "The text: \(editor.writer.draft.debugDescription)")
        expect(view.selectedRange().location == view.string.utf16.count, "The cursor has moved")

        // The same when the step turns out to be long, and a command that waits comes after the letters.
        hurry(0.5)
        key(" four")
        editor.notes.save()
        settle()
        expect(view.string.hasSuffix("three four"), "The view after a long step: \(view.string.debugDescription)")
        expect(body("Plan").contains("one two three four"), "The save has missed the last letters: \(body("Plan"))")
        expect(view.isEditable, "The text is still closed")
        expect(view.undoManager?.canUndo == true, "The way back to earlier edits is gone")
        if !editor.writer.clean { editor.notes.save() }
        settle()
    }

    try part("The first letter and a save") {
        open("Plan")
        expect(editor.writer.clean, "Nothing to save yet")
        hurry()
        key("!")
        expect(editor.writer.canSave, "The save of the first letters is not offered")
        editor.notes.save()
        settle()
        expect(body("Plan").hasSuffix("four!") || body("Plan").contains("four!"), "The first letter is not saved")
        if !editor.writer.clean { editor.notes.save() }
        settle()
    }

    try part("A second save") {
        open("Plan")
        key(" first")
        editor.notes.save()
        precondition(editor.writer.saving)
        key(" second")
        editor.notes.save()
        settle()
        expect(body("Plan").contains("first second") && editor.writer.clean, "The letters after a save wait for a third one")
    }

    try part("A source typed on during a save") {
        open("Plan")
        editor.notes.toggleSource()
        settle()
        spin { PlainText.note?.string == editor.writer.draft && PlainText.note?.isEditable == true }
        let former = "updated: '2020-01-01T00:00:00Z'"
        @MainActor func date() {
            let text = field().string as NSString
            field().insertText(former, replacementRange: text.range(of: "updated: .*", options: .regularExpression))
            field().setSelectedRange(NSRange(location: field().string.utf16.count, length: 0))
        }
        date()
        editor.notes.save()
        settle()
        expect(body("Plan").contains(former), "The date of the user is not saved")

        key(" one")
        editor.notes.save()
        precondition(editor.writer.saving)
        key(" two")
        // The save comes back in the middle of an unfinished input.
        field().setMarkedText("zhong", selectedRange: NSRange(location: 5, length: 0), replacementRange: anywhere)
        settle()
        field().unmarkText()
        settle()
        expect(!body("Plan").contains(former) && body("Plan").hasSuffix(" one"), "The save has no date: \(body("Plan"))")
        expect(editor.writer.draft == body("Plan") + " twozhong", "The text: \(editor.writer.draft)")
        expect(field().string == editor.writer.draft, "The view and the text differ")
        expect(field().selectedRange().location == field().string.utf16.count, "The cursor")

        // The same with nothing else typed on.
        key(" three")
        editor.notes.save()
        precondition(editor.writer.saving)
        field().setMarkedText("wen", selectedRange: NSRange(location: 3, length: 0), replacementRange: anywhere)
        settle()
        field().unmarkText()
        settle()
        expect(editor.writer.draft == body("Plan") + "wen", "The unfinished input: \(editor.writer.draft)")
        expect(field().string == editor.writer.draft, "The view and the unfinished input differ")

        // The new date is on the screen, so the former one is an edit.
        date()
        let mine = editor.writer.draft
        editor.notes.save()
        settle()
        expect(body("Plan") == mine && editor.writer.draft == mine, "The date of the user is replaced: \(body("Plan"))")
        editor.notes.toggleSource()
        settle()
    }

    try part("Signs") {
        open("Plan")
        // A letter that joins the one before it, a sign of several scalars and an unfinished input.
        key("e")
        settle()
        let view = field()
        hurry()
        view.insertText("\u{301}🧑‍🚀й", replacementRange: anywhere)
        view.setMarkedText("nihao", selectedRange: NSRange(location: 5, length: 0), replacementRange: anywhere)
        settle()
        expect(view.hasMarkedText(), "The unfinished input is cut off")
        view.unmarkText()
        settle()
        expect(editor.writer.draft.utf8.elementsEqual(view.string.utf8), "The view and the text differ")
        expect(editor.writer.draft.unicodeScalars.suffix(11).elementsEqual("e\u{301}🧑‍🚀йnihao".unicodeScalars), "The signs")
        // Something from the middle goes, too.
        view.setSelectedRange((view.string as NSString).range(of: "nihao"))
        hurry()
        view.deleteBackward(nil)
        settle()
        expect(!editor.writer.draft.contains("nihao") && field() === view, "A deletion is lost")
        editor.notes.save()
        settle()
    }

    try part("Typing while the header appears") {
        for source in [true, false] {
            open("Plan")
            if !source {
                editor.notes.toggleSource()
                settle()
            }
            expect(editor.writer.doc?.source == !source, "The side of the file")
            spin { PlainText.note?.string == editor.writer.draft && PlainText.note?.isEditable == true }
            field().setSelectedRange(NSRange(location: field().string.utf16.count, length: 0))
            editor.notes.toggleSource()
            precondition(editor.busy)
            key(source ? "north" : "south")
            settle()
            expect(editor.writer.doc?.source == source, "The header")
            expect(editor.writer.draft.hasSuffix(source ? "north" : "south"), "The letters are lost: \(editor.writer.draft.suffix(20))")
            expect(editor.writer.draft.hasPrefix("---") == source, "The header is mixed up")
            editor.notes.save()
            settle()
            if source {
                editor.notes.toggleSource()
                settle()
            }
        }
        expect(body("Plan").components(separatedBy: "type: note").count == 2, "One header")
    }

    try part("Typing while a card is closed") {
        card("Tiles")
        editor.navigator.flip(to: true)
        settle()
        spin { PlainText.note.map { !($0 is PageText.Field) && $0.isEditable } == true }
        field().setSelectedRange(NSRange(location: field().string.utf16.count, length: 0))
        key("saved")
        settle()
        editor.navigator.flip(to: false)
        precondition(editor.busy)
        key(" later")
        settle()
        let path = row("Tiles")!.path
        expect(editor.writer.doc == nil && editor.session.details?.obstacle == .draft, "The card does not tell about its text")
        expect(disk(path).contains("saved") && !disk(path).contains("later"), "The file has only what was there before")
        editor.navigator.flip(to: true)
        settle()
        expect(editor.writer.draft.hasSuffix("saved later"), "The letters are lost: \(editor.writer.draft.suffix(20))")
        editor.notes.save()
        settle()
    }

    try part("Commands for an open note") {
        // Another note comes first. Neither its name nor its header was meant.
        open("Plan")
        hurry { editor.navigator.go(.notes(Exact("Roof")), .card(paper("Costs").version.noteId)) }
        editor.forms.move()
        editor.notes.toggleSource()
        settle()
        expect(editor.forms.form == nil && editor.writer.doc?.source == false, "A command has reached another note")
        expect(!editor.writer.message.isEmpty, "Nobody is told about the note that was left")
        editor.forms.form = nil

        // The question was about another text than the one that is there now.
        open("Plan")
        key("asked")
        settle()
        hurry()
        editor.notes.discard()
        key(" and more")
        settle()
        expect(editor.writer.draft.hasSuffix("asked and more"), "A text was given up that nobody was asked about")
        expect(!editor.writer.message.isEmpty, "Nobody is told that the text is still there")
        editor.notes.discard()
        settle()
    }

    try part("Typing before the end") {
        open("Plan")
        hurry()
        key("goodbye")
        var allowed: Bool?
        _ = Termination().request(editor) { allowed = $0 }
        spin { allowed != nil }
        expect(allowed == true, "The app stays")
        let draft = try core.read(path: paper("Plan").path).checked().document!
        expect(draft.hasDraft && draft.initial.hasSuffix("goodbye"), "The last letters are gone with the app")
        editor.notes.discard()
        settle()
    }

    try part("Typing while another note comes") {
        open("Costs")
        let costs = paper("Costs")
        let plan = paper("Plan")
        let old = editor.writer.draft
        editor.navigator.go(.notes(Exact("Roof")), .card(plan.version.noteId))
        precondition(editor.busy)
        key("tail")
        settle()
        spin { editor.writer.doc?.version?.noteId == plan.version.noteId }
        settle()
        expect(!editor.writer.draft.contains("tail"), "The letters have reached another note")
        expect(!body("Plan").contains("tail"), "The letters are in the file of another note")
        let said = editor.writer.message
        go(.notes(Exact("Roof")), .card(costs.version.noteId))
        expect(editor.writer.draft == old + "tail", "The letters are lost: \(editor.writer.draft.debugDescription)")
        expect(!said.isEmpty, "Nobody is told where the letters are")
        editor.notes.discard()
        settle()

        // The note that is left is saved on the way, and its header gets a date.
        editor.notes.toggleSource()
        settle()
        spin { PlainText.note?.string == editor.writer.draft && PlainText.note?.isEditable == true }
        field().setSelectedRange(NSRange(location: field().string.utf16.count, length: 0))
        key(" saved")
        settle()
        editor.navigator.go(.notes(Exact("Roof")), .card(plan.version.noteId))
        precondition(editor.busy)
        key(" tail")
        settle()
        spin { editor.writer.doc?.version?.noteId == plan.version.noteId }
        settle()
        expect(body("Costs").hasSuffix(" saved") && body("Costs").contains("updated: "), "The note that was left is not saved")
        go(.notes(Exact("Roof")), .card(costs.version.noteId))
        expect(editor.writer.draft.hasSuffix(" saved tail"), "The letters are lost: \(editor.writer.draft.debugDescription)")
        editor.notes.discard()
        settle()
    }

    try part("Discarding") {
        open("Costs")
        key("nonsense")
        settle()
        editor.notes.discarding = true
        spin { !stage.sheets.isEmpty }
        hurry()
        hand.press("Discard Changes")
        quiet(stage)
        settle()
        expect(editor.writer.clean && !editor.writer.draft.contains("nonsense"), "The confirmed discarding is lost")
        if !editor.writer.clean { editor.notes.discard() }
        settle()

        // Another note has come: its text was not in the question.
        let costs = editor.writer.doc!.id.path
        key("own words")
        settle()
        hurry { editor.navigator.go(folder(""), note("Plan.md")) }
        editor.notes.discard()
        settle()
        go(folder(""), note(costs))
        expect(editor.writer.draft.contains("own words"), "The draft of a note that was left is gone")
        editor.notes.discard()
        settle()
    }

    try part("A conflict") {
        open("Costs")
        key("mine")
        settle()
        let path = editor.writer.doc!.id.path
        try Data((disk(path) + "\ntheirs\n").utf8).write(to: place.appendingPathComponent(path))
        editor.navigator.reload()
        settle()
        expect(editor.writer.doc?.conflict == true, "There is no conflict")
        let count = try FileManager.default.contentsOfDirectory(atPath: place.path).count
        hurry()
        hand.press("Save My Text Separately")
        hand.press("Save My Text Separately")
        settle()
        expect(editor.writer.doc?.conflict == false, "The way out of a conflict is lost")
        expect(try! FileManager.default.contentsOfDirectory(atPath: place.path).count == count + 1, "One copy")
        if editor.writer.doc?.conflict == true { editor.notes.settle(keepMine: true, session: editor.notes.opened) }
        settle()
    }

    try part("Reading") {
        open("Plan")
        hurry()
        editor.notes.read(true)
        settle()
        expect(editor.notes.page != nil, "The switch to reading is lost")
        editor.notes.read(false)
        settle()
    }

    // MARK: Forms, search and links

    try part("A form") {
        editor.forms.propose(.task, title: "Never")
        settle()
        spin { !stage.sheets.isEmpty }
        hurry()
        hand.press("Cancel")
        settle()
        expect(editor.forms.form == nil, "Cancel is lost")
        editor.forms.form = nil
        quiet(stage)
        expect(row("Never") == nil, "A cancelled form was sent")
    }

    try part("Search") {
        go(roof)
        editor.search.open()
        editor.search.type("Nails")
        spin { editor.search.state.fresh && editor.search.hits.contains { $0.title == "Nails" } }
        let hit = editor.search.hits.first { $0.title == "Nails" }!
        hurry()
        editor.search.select(hit)
        settle()
        expect(!editor.search.isOpen && editor.session.place?.pick == .card(hit.version.noteId), "The hit is lost")
        if editor.search.isOpen { editor.search.close() }
        settle()
    }

    try part("Links") {
        let path = row("Nails")!.path
        try Data((disk(path) + "\n[[\(row("Tiles")!.path.dropLast(3))]]\n").utf8).write(to: place.appendingPathComponent(path))
        editor.navigator.reload()
        settle()
        card("Nails")
        let link = MarkdownKt.markdown(source: editor.session.details!.text).flatMap(\.runs).first { $0.link != nil }!.link!
        hurry()
        editor.navigator.follow(link)
        settle()
        expect(editor.session.place?.pick == .card(row("Tiles")!.version.noteId), "The link is lost")
        if editor.session.depth == 0 { editor.navigator.follow(link) }
        settle()
        hurry()
        editor.navigator.back()
        settle()
        expect(editor.session.place?.pick == .card(row("Nails")!.version.noteId), "The way back is lost")
    }

    // MARK: A draft that cannot be written

    try part("A stuck draft") {
        open("Plan")
        let index = app.appendingPathComponent("Folders/" + vault)
        try FileManager.default.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
        key("unwritten")
        spin { editor.writer.stuck }
        try FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
        hurry()
        hand.press("Retry Draft Save")
        settle()
        expect(!editor.writer.stuck && editor.writer.stored, "The retry is lost")
        editor.notes.discard()
        settle()
    }

    // MARK: Vaults

    func enter(_ folder: URL) {
        editor.vaults.select(.open(folder))
        settle()
    }
    /// Every way into the text while it still looks ready. The old vault is on its way out and could not keep it.
    func press(_ view: NSTextView) {
        let before = view.string
        precondition(editor.busy && !editor.vaults.held && view.window === stage && view.isEditable)
        view.insertText("TAIL-924", replacementRange: anywhere)
        expect(view.string == before, "The field takes letters that nobody can keep")
        view.setMarkedText("nihao", selectedRange: NSRange(location: 5, length: 0), replacementRange: anywhere)
        expect(view.string == before && !view.hasMarkedText(), "The field takes an unfinished input")
        view.deleteBackward(nil)
        expect(view.string == before, "The field deletes")
        view.undoManager?.undo()
        expect(view.string == before, "The field takes an edit back")
        view.undoManager?.redo()
        expect(view.string == before, "The field repeats an edit")
    }

    try part("Typing while the vault changes") {
        let other = home.appendingPathComponent("hurry-other")
        editor.vaults.select(.create(other, copy: false))
        settle()
        let second = editor.session.vault!
        expect(second != vault, "The other vault is not open")
        fill(.project) { $0.title = "Roof" }
        fill(.note) { ($0.title, $0.project) = ("Shed", Exact("Roof")) }

        // Both vaults remember Roof's notes. Check the restored selection before open() can repair it.
        let shed = paper("Shed").version.noteId
        let shedText = editor.writer.draft
        @MainActor func selected(_ id: String) -> NSTableView? {
            expect(editor.session.place?.route == .notes(Exact("Roof")), "The project changed")
            expect(editor.session.place?.pick == .card(id) && editor.writer.doc?.version?.noteId == id, "Another note is open")
            let list = stage.firstResponder as? NSTableView
            // The description and one section heading precede this project's notes.
            let rows = editor.session.lists.notes(nil).flatMap(\.rows)
            let index = rows.firstIndex { $0.note.version.noteId == id }
            expect(list?.numberOfRows == rows.count + 2 && list?.selectedRow == index.map { $0 + 2 }, "Wrong list focus or selection")
            return list
        }

        enter(place)
        open("Plan")
        let plan = paper("Plan").version.noteId
        let pending = editor.writer.draft + " first"
        key(" first")
        expect(editor.writer.keeping == .writing, "The edit must still be pending")
        let view = field()
        editor.vaults.select(.open(other))
        press(view)
        settle()
        expect(editor.session.vault == second, "The other vault does not come")
        let otherList = selected(shed)
        expect(editor.writer.clean && editor.writer.draft == shedText, "Plan's draft reached Shed")
        enter(place)
        expect(editor.session.vault == vault && selected(plan) !== otherList, "Roof reused the other vault's list")
        expect(editor.writer.draft == pending, "Plan's draft was not restored")
        open("Plan")
        expect(editor.writer.draft.hasSuffix(" first") && editor.writer.message.isEmpty, "The text: \(editor.writer.draft.suffix(30))")

        // Behind another step. What was typed before the switch goes along.
        hurry()
        key(" waiting")
        editor.vaults.select(.open(other))
        key(" too")
        editor.writer.ownership { Thread.sleep(forTimeInterval: 0.1) }  // the switch waits for it, so it cannot be over too soon
        spin { editor.writer.leaving }
        press(field())
        settle()
        enter(place)
        open("Plan")
        expect(editor.writer.draft.hasSuffix(" first waiting too"), "The text behind a step: \(editor.writer.draft.suffix(30))")

        // The other vault does not open. The text is still here and can be edited again.
        editor.vaults.select(.open(home.appendingPathComponent("hurry-nowhere")))
        press(field())
        settle()
        expect(editor.session.vault == vault && field().isEditable, "The old vault is gone")
        key(" again")
        settle()
        expect(editor.writer.draft.hasSuffix(" too again") && field().string == editor.writer.draft, "The text stays closed")
        editor.notes.save()
        settle()

        // The open vault is removed.
        enter(other)
        open("Shed")
        // Every copy with words of the notes leaves the Mac, a draft stays.
        let local = try VaultFiles.folderDrafts().appendingPathComponent(second)
        for name in VaultFolder.shared.derived + ["kept.draft"] {
            try Data("words".utf8).write(to: local.appendingPathComponent(name))
        }
        editor.vaults.askRemoval(second)
        settle()
        spin { !stage.sheets.isEmpty }
        editor.vaults.remove(editor.vaults.loss!)
        press(field())
        settle()
        expect(!editor.vaults.ids.contains(second) && editor.session.vault == nil, "The selected vault remains")
        expect(editor.session.place == nil && editor.writer.doc == nil, "Shed is still selected")
        let kept = Set(try FileManager.default.contentsOfDirectory(atPath: local.path))
        expect(kept.contains("kept.draft") && kept.isDisjoint(with: VaultFolder.shared.derived), "Words of the notes stay: \(kept)")
        enter(place)
        expect(editor.session.vault == vault, "The way back is lost")
        _ = selected(plan)
        expect(editor.writer.draft == pending + " waiting too again", "The saved text was lost")
    }

    try part("Another vault") {
        // Something waits for the old vault while another one comes. It must not be done there, nor silently.
        card("Beams")
        editor.trash.ask(row("Beams")!.version)
        settle()
        editor.trash.send(TrashIntentDelete.shared)
        settle()
        quiet(stage)
        go(.trash)
        let gone = trash()[0]
        editor.vaults.select(.sample)
        precondition(editor.busy)
        editor.trash.send(TrashIntentRestore(item: gone))
        settle()
        spin { editor.session.vault != vault }
        settle()
        expect(!editor.writer.message.isEmpty, "Nobody is told about the other vault")
        let sample = editor.session.vault!

        // The confirmed removal of a vault.
        editor.vaults.askRemoval(sample)
        settle()
        spin { !stage.sheets.isEmpty }
        hurry()
        hand.press("Delete Permanently")
        quiet(stage)
        settle()
        expect(!editor.vaults.ids.contains(sample), "The confirmed removal of a vault is lost")
        if editor.vaults.ids.contains(sample) {
            editor.vaults.askRemoval(sample)
            settle()
            editor.vaults.remove(editor.vaults.loss!)
        }
        settle()
        editor.vaults.select(.open(place))
        settle()
        go(.trash)
        expect(trash().count == 1, "The entry of the old vault was touched")
    }
    precondition(broken.isEmpty, "\n" + broken.joined(separator: "\n"))
}
