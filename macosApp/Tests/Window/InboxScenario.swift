import SwiftUI
import VaultCore

/// Thoughts are captured byte by byte and filed one after another.
@MainActor func inboxScenario() throws {
    // A thought is stored byte by byte. The open note keeps its text view and its unsaved text.
    editor.navigator.go(folder(""), note("b.md"))
    rest(editor)
    type("бета и правка", editor)
    let session = editor.notes.opened
    let thought = "  Йод и и\u{306}од 🌱👩‍👩‍👧\r\n---\n\"кавычки\" -- и [[Тропа]]\n\n"
    let header = "---\ntype: note\nstatus: inbox\n---\n"
    editor.inbox.composing = true
    editor.inbox.thought = thought
    editor.inbox.capture()
    editor.notes.edit("бета и новая правка", session: session)
    rest(editor)
    precondition(editor.inbox.thought.isEmpty && !editor.inbox.composing && editor.inbox.refusal == nil)
    let written = try String(contentsOf: stored("[[Тропа]]", first), encoding: .utf8)
    precondition(undated(written).utf8.elementsEqual((header + thought).utf8) && written.contains("\ncreated: '"))
    precondition(editor.notes.opened == session && editor.writer.draft == "бета и новая правка" && editor.writer.keeping == .written)
    precondition(editor.session.files.contains { $0.name.hasPrefix("Inbox-") } && editor.session.board?.inbox.count == 1)
    editor.notes.save()
    rest(editor)

    // A refused capture keeps the text, and the repeated one leaves a single record.
    try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
    editor.inbox.thought = "вторая"
    editor.inbox.capture()
    editor.inbox.composing = false  // Esc while it is being sent
    rest(editor)
    precondition(editor.inbox.thought == "вторая" && editor.inbox.composing && editor.inbox.repeating)
    precondition(editor.inbox.refusal?.path == nil && editor.inbox.refusal?.present == false)
    try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
    editor.inbox.capture()
    rest(editor)
    precondition(editor.inbox.thought.isEmpty && !editor.inbox.composing && editor.inbox.refusal == nil)
    precondition(editor.session.board?.inbox.filter { $0.text == "вторая" }.count == 1)

    // A note changed outside is found on the way back to the app. It stops the capture and is named.
    let beta = try stored("бета и новая правка", first)
    let kept = try Data(contentsOf: beta)
    try Data("чужая".utf8).write(to: beta)
    editor.navigator.look()
    rest(editor)
    precondition(editor.session.failure?.path == "b.md" && editor.session.board == nil)
    editor.inbox.thought = "третья"
    editor.inbox.capture()
    rest(editor)
    precondition(editor.inbox.thought == "третья" && editor.inbox.refusal?.path == "b.md" && editor.session.failure?.path == "b.md")
    try kept.write(to: beta)
    editor.inbox.capture()
    rest(editor)
    precondition(editor.inbox.thought.isEmpty && editor.session.board?.inbox.count == 3 && editor.session.failure == nil)

    // Hiding the panel keeps the text. Writable vault switch preserves each vault's thought draft separately.
    editor.inbox.composing = true
    editor.inbox.thought = "не отправлено"
    editor.inbox.composing = false
    rest(editor)
    let thoughtDraft = index.appendingPathComponent("thought.draft")
    precondition(disk.fileExists(atPath: thoughtDraft.path))
    editor.vaults.select(.working(second))
    rest(editor)
    precondition(editor.session.vault == second && editor.inbox.thought.isEmpty && !editor.inbox.composing)
    editor.vaults.select(.working(first))
    rest(editor)
    precondition(editor.session.vault == first && editor.inbox.thought == "не отправлено" && editor.inbox.composing)

    // When the draft cannot be flushed, switching asks before discarding it.
    editor.inbox.thought = "только в панели"
    try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
    var asked = 0
    editor.inbox.discards = {
        asked += 1
        return false
    }
    editor.vaults.select(.working(second))
    rest(editor)
    precondition(asked == 1 && editor.session.vault == first && editor.inbox.thought == "только в панели" && editor.inbox.composing)
    precondition(!editor.inbox.leavesThought())
    editor.inbox.discards = { true }
    precondition(editor.inbox.leavesThought())
    try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
    editor.inbox.thought = "перед удалением"
    rest(editor)
    editor.trash.ask(editor.projects.description(Exact("Двор")))
    rest(editor)
    precondition(editor.trash.state.removing != nil && editor.asking)
    editor.vaults.select(.working(second))
    rest(editor)
    precondition(editor.session.vault == second && editor.inbox.thought.isEmpty && !editor.inbox.composing)
    precondition(!editor.asking)  // the question was about a note of the first vault
    editor.vaults.select(.working(first))
    rest(editor)
    precondition(editor.inbox.thought == "перед удалением" && editor.inbox.composing)
    editor.inbox.forget()
    rest(editor)
    precondition(!disk.fileExists(atPath: thoughtDraft.path) && editor.inbox.thought.isEmpty && !editor.inbox.composing)

    // Three thoughts in a row. The form moves on by itself and remembers the project.
    @MainActor func rows() -> [String] { editor.session.board!.inbox.map(\.expected.noteId) }
    let queue = rows()
    editor.navigator.go(.inbox, .card(queue[0]))
    rest(editor)
    precondition(
        editor.projects.receivers == [Exact("Двор"), Exact("Огород")] || editor.projects.receivers == [Exact("Огород"), Exact("Двор")])
    precondition(editor.inbox.review(queue[0]).project == nil && editor.inbox.command(for: queue[0]) == nil)
    let texts = Dictionary(uniqueKeysWithValues: editor.session.board!.inbox.map { ($0.expected.noteId, $0.text) })
    precondition(
        queue.allSatisfy {
            let title = editor.inbox.review($0).title
            return !title.isEmpty && !title.contains("\n") && texts[$0]!.contains(title) && editor.inbox.reviews[$0] == nil
        })
    editor.inbox.triage(queue[0])
    rest(editor)
    precondition(rows() == queue)
    let former = editor.session.board!.note(id: queue[0])!.path
    let own = app.appendingPathComponent("Working/\(first)/\(queue[0]).md")
    let bytes = undated(try String(contentsOf: own, encoding: .utf8))
    editor.inbox.reviews[queue[0]] = Review(project: Exact("Огород"), title: "Первая задача ", priority: .high)
    editor.inbox.reviews[queue[1]] = Review(kind: .note, project: Exact("Огород"), title: "Заметка", priority: .low)
    editor.inbox.triage(queue[0])
    rest(editor)
    precondition(rows() == Array(queue[1...]) && editor.session.place?.pick == .card(queue[1]) && editor.session.wanted == .detail)
    precondition(
        editor.session.moved?.id == queue[0] && editor.session.moved?.project == Exact("Огород") && editor.session.moved?.task == true
            && editor.inbox.reviews[queue[0]] == nil)
    let task = editor.session.board!.note(id: queue[0])!
    precondition(task.type == "task" && task.title == "Первая задача" && task.priority == .high && task.project == "Огород")
    precondition(task.path == "Огород — Первая задача.md" && task.version.noteId == queue[0])

    // The filing is taken back: the same text and name, the same fields, and the next entry keeps its own.
    precondition(editor.inbox.canUndo)
    editor.inbox.undo()
    rest(editor)
    precondition(rows() == queue && editor.session.place?.pick == .card(queue[0]) && editor.session.wanted == .detail)
    let back = editor.session.board!.note(id: queue[0])!
    precondition(back.path == former && back.type == "note" && back.title == nil && back.project == nil && back.priority == nil)
    let restored = undated(try String(contentsOf: own, encoding: .utf8))
    precondition(restored.utf8.elementsEqual(bytes.utf8))
    precondition(editor.inbox.review(queue[0]).title == "Первая задача " && editor.inbox.review(queue[0]).priority == .high)
    precondition(editor.inbox.review(queue[1]).title == "Заметка" && !editor.inbox.canUndo && editor.session.moved == nil)
    editor.inbox.triage(queue[0])
    rest(editor)

    // A refused write leaves the task and the way back. Hiding the notice ends it.
    try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
    editor.inbox.undo()
    rest(editor)
    try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
    precondition(editor.inbox.canUndo && rows() == Array(queue[1...]) && editor.writer.message.hasPrefix("Triage not undone"))
    editor.navigator.hideMoved()
    precondition(!editor.inbox.canUndo)
    editor.navigator.go(.inbox, .card(queue[1]))
    rest(editor)

    // The record changed after it was shown: nothing is written, the fields stay, the next attempt works.
    let row = editor.session.board!.inbox[0].expected
    _ = try core.rename(version: row, path: "Дом/мысль.md").checked()
    editor.inbox.triage(queue[1])
    rest(editor)
    precondition(editor.session.trouble?.id == queue[1] && editor.session.place?.pick == .card(queue[1]))
    precondition(editor.inbox.review(queue[1]).title == "Заметка" && rows().contains(queue[1]))
    editor.inbox.triage(queue[1])
    rest(editor)
    let filed = editor.session.board!.note(id: queue[1])!
    precondition(editor.session.trouble == nil && filed.type == "note" && filed.priority == nil && filed.path == "Дом/мысль.md")

    // An unsaved draft of the record stops the command. The keyboard stays with the kept fields.
    editor.inbox.reviews[queue[2]] = Review(project: Exact("Двор"), title: "С черновиком")
    var original = ""
    try leaveDraft(editor.session.board!.note(id: queue[2])!.path) {
        original = $0
        return $0 + "правка"
    }
    editor.navigator.go(.inbox, .card(queue[2]))
    rest(editor)
    editor.navigator.focused()
    editor.inbox.triage(queue[2])
    rest(editor)
    precondition(
        editor.session.trouble?.id == queue[2] && editor.session.wanted == .detail && editor.inbox.review(queue[2]).title == "С черновиком")
    editor.navigator.reveal(queue[2])
    rest(editor)
    precondition(editor.writer.draft == original + "правка")
    // Text put back while a thought is being sent does not leave the old draft behind.
    editor.inbox.thought = "четвёртая"
    editor.inbox.capture()
    editor.notes.edit(original, session: editor.notes.opened)
    rest(editor)
    precondition(editor.writer.clean && editor.writer.doc?.hasDraft == false && editor.inbox.thought.isEmpty)
    editor.navigator.go(.inbox)
    rest(editor)

    // A record filed behind the window's back is reported as gone, not as a wrong title.
    let fourth = editor.session.board!.inbox.first { $0.text == "четвёртая" }!.expected
    editor.navigator.go(.inbox, .card(fourth.noteId))
    rest(editor)
    editor.inbox.reviews[fourth.noteId] = Review(project: Exact("Двор"), title: "Дважды")
    let aside = editor.inbox.command(for: fourth.noteId)!
    precondition(Stranger(store: core.store).run(command: aside).message.isEmpty)
    editor.inbox.triage(fourth.noteId)
    rest(editor)
    precondition(
        editor.session.place == Place(route: .inbox) && editor.session.trouble == nil && editor.inbox.reviews[fourth.noteId] == nil)
    precondition(editor.writer.message.hasPrefix("Entry is no longer"))
    editor.navigator.go(.inbox, .card(queue[2]))
    rest(editor)
    editor.inbox.reviews[queue[2]] = nil

    // A refused write keeps the fields as well.
    precondition(editor.session.place?.pick == .card(queue[2]) && editor.inbox.review(queue[2]).project == Exact("Огород"))
    // The file name follows the title until the user types another one. A taken or impossible name stops the form.
    editor.inbox.reviews[queue[2]] = Review(project: Exact("Двор"), title: "Последняя")
    let final = editor.session.board!.inbox.first { $0.expected.noteId == queue[2] }!
    precondition(
        editor.inbox.name(for: final) == "Двор — Последняя.md" && editor.inbox.command(for: queue[2])?.path == "Двор — Последняя.md")
    for bad in ["огород — первая задача", "а/б"] {
        editor.inbox.reviews[queue[2]]!.name = bad
        precondition(editor.inbox.nameProblem(for: final) != nil && editor.inbox.command(for: queue[2]) == nil)
    }
    editor.inbox.reviews[queue[2]]!.name = "Совсем последняя"
    try disk.setAttributes([.posixPermissions: 0o500], ofItemAtPath: index.path)
    editor.inbox.triage(queue[2])
    rest(editor)
    try disk.setAttributes([.posixPermissions: 0o700], ofItemAtPath: index.path)
    precondition(rows() == [queue[2]] && editor.inbox.review(queue[2]).title == "Последняя")
    editor.navigator.focused()
    editor.inbox.triage(queue[2])
    rest(editor)
    precondition(rows().isEmpty && editor.session.place == Place(route: .inbox) && editor.session.wanted == .list)
    precondition(editor.session.board!.note(id: queue[2])!.path == "Совсем последняя.md")
    for id in queue {
        let file = try String(contentsOf: index.appendingPathComponent(id + ".md"), encoding: .utf8)
        precondition(file.utf8.count > texts[id]!.utf8.count && Array(file.utf8.suffix(texts[id]!.utf8.count)) == Array(texts[id]!.utf8))
    }

    // A project is created without leaving the entry. Its form stays, and the title comes from the first line.
    editor.inbox.thought = "# Поставить теплицу\nдо мая"
    editor.inbox.capture()
    rest(editor)
    let seedling = rows()[0]
    editor.navigator.go(.inbox, .card(seedling))
    rest(editor)
    var chosen = editor.inbox.review(seedling)
    precondition(chosen.title == "Поставить теплицу")
    chosen.priority = .low
    editor.inbox.reviews[seedling] = chosen
    editor.forms.proposeProject(for: seedling)
    rest(editor)
    precondition(editor.forms.form?.isProject == true && editor.forms.form?.entry == seedling)
    editor.forms.form?.title = "Теплица"
    precondition(editor.forms.form?.entry == seedling)
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    precondition(editor.forms.form == nil && editor.session.place == Place(route: .inbox, pick: .card(seedling)))
    chosen = editor.inbox.review(seedling)
    precondition(chosen.project == Exact("Теплица") && chosen.title == "Поставить теплицу" && chosen.priority == .low)
    editor.inbox.triage(seedling)
    rest(editor)
    precondition(
        rows().isEmpty && editor.session.board!.note(id: seedling)!.path == "Теплица — Поставить теплицу.md"
            && editor.session.board!.note(id: seedling)!.project == "Теплица")

    // A technical name is replaced only when the user agrees. The list shows words in any case.
    let nameless = "Inbox-" + UUID().uuidString.lowercased() + ".md"
    let origin = try core.create(path: nameless, text: "\n## Старая мысль\nтекст").checked().document!.version!.noteId
    editor.navigator.go(.folder(Exact("")))
    rest(editor)
    precondition(editor.session.files.first { $0.name == nameless }?.heading == "Старая мысль")
    editor.navigator.go(.folder(Exact("")), .note(Exact(nameless)))
    rest(editor)
    editor.forms.move()
    rest(editor)
    precondition(
        editor.forms.form?.path == "Старая мысль.md" && editor.forms.ready(editor.forms.form!) && editor.writer.doc?.id.path == nameless)
    editor.forms.submit(editor.forms.form!)
    rest(editor)
    precondition(
        editor.writer.doc?.id.path == "Старая мысль.md" && editor.writer.doc?.version?.noteId == origin
            && editor.writer.draft == "\n## Старая мысль\nтекст")
    editor.forms.move()
    rest(editor)
    precondition(editor.forms.form?.path == "Старая мысль.md" && !editor.forms.ready(editor.forms.form!))
    editor.forms.form = nil
    editor.navigator.go(.inbox)
    rest(editor)
}
