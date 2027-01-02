import SwiftUI
import VaultCore

/// What the views and the menus ask the window for.
@MainActor
final class Navigator {
    private let session: Session
    private let writer: Writer

    init(_ session: Session) { (self.session, writer) = (session, session.writer) }

    func go(_ route: Route, _ pick: Pick? = nil, focus: Column? = nil) {
        // The same row again leaves the source open.
        let place = session.place
        go(Place(route: route, pick: pick, source: place?.source == true && place?.route == route && place?.pick == pick), focus: focus)
    }

    func go(_ next: Place, focus: Column?) { session.send(WindowIntentGo(place: next.core, focus: focus)) }

    /// Among the notes of a project its folder opens there, and anywhere else among the files.
    func open(folder: Exact) {
        if let place = session.state.place, let project = place.project {
            go(Place(place.entering(project: project, folder: folder.text)), focus: .list)
        } else {
            go(.folder(folder), focus: .list)
        }
    }

    /// From a folder of a project to the list with its row.
    func leaveFolder() {
        guard case .shelf(let project, let folder, let top) = session.place?.route else { return }
        let up = ProjectFolder(path: folder.text, top: top.text).up
        go(up.map { .shelf(project, folder: Exact($0.path), top: Exact($0.top)) } ?? .notes(project), .folder(folder), focus: .list)
    }

    /// Ask for the browser independently of any app registered for this particular site.
    var launchBrowser: (URL, @escaping @MainActor @Sendable () -> Void) -> Void = { url, failed in
        let workspace = NSWorkspace.shared
        guard let scheme = url.scheme, let generic = URL(string: "\(scheme)://example.invalid"),
            let browser = workspace.urlForApplication(toOpen: generic)
        else { return failed() }
        workspace.open([url], withApplicationAt: browser, configuration: NSWorkspace.OpenConfiguration()) {
            @Sendable _, error in
            if error != nil { Task { @MainActor in failed() } }
        }
    }

    func browseWeb(_ address: String) {
        let failed: @MainActor @Sendable () -> Void = { [weak self] in
            self?.writer.message = LinkWay(state: .web, note: nil, paths: []).obstacle(name: "")
        }
        guard let url = URL(string: address), url.scheme == "https" || url.scheme == "http", url.host?.isEmpty == false else {
            writer.message = LinkWay(state: .external, note: nil, paths: []).obstacle(name: "")
            return
        }
        launchBrowser(url, failed)
    }

    /// Where a link in the text of the open card or page leads.
    func follow(_ link: MarkdownLink) {
        if let address = link.webUrl { return browseWeb(address) }
        let place = session.place
        writer.command(
            "follow", link.description(), fits: { [session] in session.place == place },
            { [session] in
                session.send(WindowIntentFollow(link: link))
            })
    }

    /// The card or page shows the part that a link has asked for.
    func landed() { session.send(WindowIntentLanded.shared) }

    /// To the card or page whose link has led here.
    func back() {
        writer.afterwards { [session] in
            if let card = session.state.place?.linked { session.send(WindowIntentGo(place: card, focus: .detail)) }
        }
    }

    /// The other side of the open row. During a short step it waits for the row that is on its way.
    func flip() { writer.afterwards { [session] in session.send(WindowIntentFlip.shared) } }
    /// The side that was asked for, however often the switch was pressed meanwhile.
    func flip(to source: Bool) {
        writer.afterwards { [session] in
            if let place = session.place, place.source != source { session.send(WindowIntentFlip.shared) }
        }
    }
    var flips: Bool { !writer.slow && session.flips }

    /// Menu commands return to the last place of a section.
    func open(section: Int) { session.send(WindowIntentTurn(area: section == 1 ? .inbox : section == 2 ? .projects : .files)) }

    /// The folders leave the sidebar. The window goes back to the projects if it shows one of them.
    func closeFiles() { session.send(WindowIntentCloseFiles.shared) }

    /// Opens the file behind a card.
    func reveal(_ id: String) {
        if let path = session.board?.note(id: id)?.path { session.send(WindowIntentReveal(path: path)) }
    }

    /// Opens a file that needs attention among the others of its folder.
    func open(_ problem: ProblemRow) { session.send(WindowIntentReveal(path: problem.path)) }

    /// The unsaved text of a note, in its own list when it has one.
    func open(text note: KnowledgeNote) { session.send(WindowIntentGo(place: session.state.text(note: note), focus: .detail)) }

    func reload() { writer.command("reload") { [session] in session.send(WindowIntentReload.shared) } }
    /// Closes the open text although its draft cannot be written.
    func discard() {
        let path = writer.doc?.id.path
        writer.command(
            "close", stuck: true, fits: { [writer] in writer.doc?.id.path == path },
            { [session] in
                session.send(WindowIntentDiscard.shared)
            })
    }

    func decideFiles(_ offer: FileOffer, add: Bool) {
        writer.command(
            "files", fits: { [session] in session.offer === offer },
            { [session] in
                session.send(WindowIntentDecideFiles(offer: offer, add: add))
            })
    }
    /// Looks for edits from outside after the user may have been in another app.
    func look() { session.send(WindowIntentLook(returned: true)) }
    func stop() { session.send(WindowIntentStop.shared) }
    func resume() { session.send(WindowIntentResume.shared) }

    func expand(_ folder: Exact, _ open: Bool) { session.send(WindowIntentExpand(folder: folder.text, open: open)) }
    func filter(_ tag: String?) { session.send(WindowIntentFilter(tag: tag)) }
    func focus(_ column: Column) { session.focus(column) }
    /// The window has given the keyboard to the column.
    func focused() { session.focus(nil) }
    func hideMoved() { session.send(WindowIntentQuiet.shared) }
}
