import SwiftUI
import VaultCore

/// A project that has been kept in Obsidian: its cards lead to each other and back, and no file is changed.
@MainActor func linksScenario() throws {
    let folder = home.appendingPathComponent("obsidian")
    for (path, text) in ObsidianProject.shared.files where !path.hasSuffix(".png") {
        let url = folder.appendingPathComponent(path)
        try disk.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try Data(text.utf8).write(to: url)
    }
    editor.vaults.select(.folder(folder))
    rest(editor)
    let cedar = Exact(ObsidianProject.shared.NAME)
    editor.navigator.go(.project(cedar))
    rest(editor)
    func pick(_ path: String) -> Pick { .card(find(path).version.noteId) }
    let plan = Place(route: .project(cedar), pick: pick(ObsidianProject.shared.PLAN))
    let roots = Place(route: .project(cedar), pick: pick(ObsidianProject.shared.ROOTS))
    let shell = NSHostingController(rootView: Shell(editor: editor))
    shell.sceneBridgingOptions = .all
    let stage = NSWindow(contentViewController: shell)
    stage.setContentSize(NSSize(width: 1100, height: 520))
    stage.makeKeyAndOrderFront(nil)
    defer { stage.orderOut(nil) }
    editor.navigator.go(plan, focus: nil)
    rest(editor)

    func link(_ name: String) -> MarkdownLink {
        MarkdownKt.markdown(source: editor.session.details!.text).flatMap(\.runs).first { $0.link != nil && $0.text == name }!.link!
    }
    func follow(_ name: String) {
        editor.navigator.follow(link(name))
        rest(editor)
    }
    // Let the card be laid out and attach to its native clip view.
    func settle() { RunLoop.main.run(until: Date().addingTimeInterval(0.4)) }
    // Inspect the actual AppKit position, not just the value retained by the session.
    // This fixture has one long scroll view: the task description, not the sidebar or the backlog.
    func longClip(_ view: NSView) -> NSClipView? {
        if let clip = view as? NSClipView, let document = clip.documentView,
            document.frame.height > clip.bounds.height + 400
        {
            return clip
        }
        return view.subviews.lazy.compactMap(longClip).first
    }
    func cardClip() -> NSClipView {
        guard let content = stage.contentView, let clip = longClip(content) else {
            preconditionFailure("The long task card must have a native scroll view")
        }
        return clip
    }
    func constrained(_ offset: CGFloat, in clip: NSClipView) -> CGPoint {
        var bounds = clip.bounds
        bounds.origin.y = offset
        return clip.constrainBoundsRect(bounds).origin
    }
    func bottom(_ clip: NSClipView) -> CGFloat {
        constrained(clip.documentView!.frame.height + clip.bounds.height, in: clip).y
    }
    func scroll(to offset: CGFloat) {
        let clip = cardClip()
        clip.scroll(to: constrained(offset, in: clip))
        clip.enclosingScrollView?.reflectScrolledClipView(clip)
    }
    settle()

    // A heading further down comes into sight.
    precondition(editor.session.offset.offset == 0 && editor.session.depth == 0)
    follow("#Приёмка")
    spin { editor.session.landing == nil && editor.session.offset.offset > 200 }
    settle()
    precondition(abs(cardClip().bounds.minY - bottom(cardClip())) < 1, "The heading near the end is in sight")

    // Check an interior point, where a temporary status inset cannot change the maximum into a clamped position.
    // This still requires the exact native position when returning through the link trail.
    let left: CGFloat = 600
    scroll(to: left)
    spin { abs(editor.session.offset.offset - left) < 1 }
    precondition(abs(cardClip().bounds.minY - left) < 1)

    // Through two cards and back, each one where it was left.
    follow("Корни")
    settle()
    precondition(editor.session.place == roots && editor.session.depth == 1 && editor.session.offset.offset == 0)
    follow("Назад к плану")
    settle()
    precondition(editor.session.place == plan && editor.session.depth == 2 && editor.session.offset.offset == 0)
    editor.navigator.back()
    rest(editor)
    precondition(editor.session.place == roots && editor.session.depth == 1)
    // The source of a card is a side step.
    editor.navigator.flip()
    rest(editor)
    editor.navigator.flip()
    rest(editor)
    precondition(editor.session.place == roots && editor.session.depth == 1)
    editor.navigator.back()
    rest(editor)
    settle()
    precondition(editor.session.place == plan && editor.session.depth == 0)
    precondition(
        abs(editor.session.offset.offset - left) < 1 && abs(cardClip().bounds.minY - left) < 1,
        "Return to the same part of the card: \(cardClip().bounds.minY), \(left)")

    // A heading at the very end is limited by the actual viewport. If that viewport gets taller while the
    // card is away (for example when the status inset disappears), the old absolute offset may be impossible.
    // Make the change deterministic rather than relying on how fast the CI machine lays out a status message.
    stage.setContentSize(NSSize(width: 1100, height: 496))
    settle()
    follow("#Приёмка")
    spin { editor.session.landing == nil && editor.session.offset.offset > 200 }
    settle()
    let lower = cardClip().bounds.minY
    precondition(abs(lower - bottom(cardClip())) < 1)
    follow("Корни")
    stage.setContentSize(NSSize(width: 1100, height: 520))
    settle()
    editor.navigator.back()
    rest(editor)
    settle()
    precondition(editor.session.place == plan && editor.session.depth == 0)
    let limit = bottom(cardClip())
    precondition(lower > limit, "The larger viewport must have a smaller maximum: \(lower), \(limit)")
    precondition(abs(cardClip().bounds.minY - limit) < 1, "Return to the same end of the card: \(cardClip().bounds.minY), \(limit)")

    // Notes open their text in their own list.
    follow("Решения")
    precondition(editor.session.place?.route == .notes(cedar) && editor.writer.doc?.id.path == ObsidianProject.shared.NOTES)
    precondition(editor.writer.message == TextsKt.noSectionText(heading: "adr-1"))
    editor.navigator.back()
    rest(editor)
    follow("Полив")
    precondition(editor.session.place?.route == .loose && editor.writer.doc?.id.path == ObsidianProject.shared.KNOWLEDGE)
    editor.navigator.back()
    rest(editor)
    follow("мысль")
    precondition(editor.session.place?.route == .inbox && editor.session.lists.inbox.count == 1)
    editor.navigator.back()
    rest(editor)
    precondition(editor.session.place == plan && editor.writer.doc == nil && editor.writer.message.isEmpty)

    // What is not clear stays closed and says why.
    for (name, state) in [("Удалённая", LinkState.missing), ("README", .ambiguous), ("сайт", .external)] {
        follow(name)
        let way = editor.session.details!.way(link: link(name))
        precondition(way.state == state && way.sign != nil && editor.session.place == plan && !editor.writer.message.isEmpty)
    }
    // Another row of the list is no way back.
    follow("Корни")
    editor.navigator.go(plan.route, plan.pick)
    rest(editor)
    precondition(editor.session.depth == 0)
    // Nor does another card take over where the first one was left.
    settle()
    follow("#Приёмка")
    spin { editor.session.landing == nil && editor.session.offset.offset > 200 }
    follow("Корни")
    editor.navigator.go(.project(cedar), pick(ObsidianProject.shared.SOIL))
    rest(editor)
    settle()
    precondition(editor.session.depth == 0 && editor.session.offset.offset == 0)

    for (path, text) in ObsidianProject.shared.files where !path.hasSuffix(".png") {
        let now = try Data(contentsOf: folder.appendingPathComponent(path))
        precondition(now == Data(text.utf8), path)
    }
}
