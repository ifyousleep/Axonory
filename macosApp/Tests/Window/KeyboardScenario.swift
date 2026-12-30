import SwiftUI
import VaultCore

/// The keyboard and VoiceOver follow the user through menus and lists.
@MainActor func keyboardScenario() throws {
    // The switch between reading and editing is clicked while a menu of the card has the keyboard. The window must live through it.
    @MainActor func all<T: NSView>(_ type: T.Type, in view: NSView) -> [T] {
        (view as? T).map { [$0] } ?? view.subviews.flatMap { all(type, in: $0) }
    }
    // It runs away from the main thread, so it must not belong to the main actor.
    let frozen: @Sendable () -> Void = { fatalError("The window has frozen") }
    let watchdog = DispatchWorkItem(block: frozen)
    DispatchQueue.global().asyncAfter(deadline: .now() + 20, execute: watchdog)
    editor = start()
    editor.vaults.select(.sample)
    rest(editor)
    editor.navigator.go(
        .project(Exact(editor.session.board!.projects.first!)), .card(editor.session.board!.openTasks.first!.change.expected.noteId))
    rest(editor)
    let host = NSHostingController(rootView: Shell(editor: editor))
    host.sceneBridgingOptions = .all
    let stage = NSWindow(contentViewController: host)
    stage.isReleasedWhenClosed = false
    stage.setContentSize(NSSize(width: 1180, height: 740))
    stage.makeKeyAndOrderFront(nil)
    @MainActor func flip(to index: Int) {
        var control: NSSegmentedControl?
        spin {
            control = all(NSSegmentedControl.self, in: stage.contentView!.superview!).first {
                $0.segmentCount == 2 && $0.label(forSegment: 1) == "Editing"
            }
            return control?.isEnabled == true
        }
        control!.selectedSegment = index
        control!.sendAction(control!.action, to: control!.target)
        spin { editor.writer.idle && editor.session.place?.source == (index == 1) }
    }
    for index in 0..<4 {
        spin {
            all(PopUp.Button.self, in: stage.contentView!).count > 1
                && all(PopUp.Button.self, in: stage.contentView!).allSatisfy(\.isEnabled)
        }
        let menu = all(PopUp.Button.self, in: stage.contentView!)[index % 2]
        precondition(stage.makeFirstResponder(menu) && stage.firstResponder === menu)
        // The keyboard goes on in the text, and the properties stay above it.
        flip(to: 1)
        precondition(editor.writer.doc != nil)
        spin { PlainText.typing && PlainText.note?.isEditable == true }
        precondition(menu.window === stage)
        flip(to: 0)
        spin { PlainText.typing && PlainText.note is PageText.Field }
    }

    // A slow step disables the menus until it ends. The keyboard must come back to the same menu, not go to the sidebar.
    // The command that is pressed meanwhile is carried out after it.
    for index in 0..<2 {
        let menus = { all(PopUp.Button.self, in: stage.contentView!) }
        spin { menus().count > 1 && menus().allSatisfy(\.isEnabled) }
        let menu = menus()[index]
        precondition(stage.makeFirstResponder(menu))
        var off = false
        let task = editor.projects.task!
        editor.writer.perform({ Thread.sleep(forTimeInterval: 0.6) }, apply: {})
        if index == 0 {
            editor.projects.set(task, status: task.status == .active ? .blocked : .active)
        } else {
            editor.projects.set(task, priority: task.priority == .medium ? .low : .medium)
        }
        spin {
            if !menu.isEnabled {
                off = true
                precondition(stage.firstResponder === stage, "The keyboard has gone to another control")
            }
            return editor.writer.idle && off && menu.isEnabled
        }
        precondition(stage.firstResponder === menu, "The keyboard has left the card")
        rest(editor)
        spin { editor.projects.task!.status != task.status || editor.projects.task!.priority != task.priority }
        precondition(stage.firstResponder === menu && menu.isEnabled, "A short command must leave the menu alone")
    }
    stage.orderOut(nil)
    stage.contentViewController = nil
    stage.close()

    // The same without SwiftUI: AppKit offers the keyboard of a disabled control to the next one, which must not get it.
    let menu = PopUp.Button(frame: NSRect(x: 0, y: 40, width: 100, height: 24), pullsDown: false)
    let neighbour = PopUp.Button(frame: NSRect(x: 0, y: 0, width: 100, height: 24), pullsDown: false)
    let desk = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 200, height: 100), styleMask: .titled, backing: .buffered, defer: false)
    desk.autorecalculatesKeyViewLoop = false
    for view in [menu, neighbour] { desk.contentView!.addSubview(view) }
    (menu.nextKeyView, neighbour.nextKeyView) = (neighbour, menu)
    precondition(desk.makeFirstResponder(menu))
    menu.isEnabled = false
    spin { !menu.isEnabled }
    precondition(desk.firstResponder === desk, "The keyboard has gone to the next control")
    menu.isEnabled = true
    spin { menu.isEnabled }
    precondition(desk.firstResponder === menu)
    watchdog.cancel()

    // VoiceOver hears every result once, and a step after fast arrows waits for the newest row.
    var heard: [String] = []
    editor.writer.speaks = { heard.append($0) }
    editor.navigator.go(folder("Нет такой папки"))
    rest(editor)
    precondition(!editor.writer.message.isEmpty && heard == [editor.writer.message])
    heard = []
    editor.vaults.select(.folder(source))
    rest(editor)
    editor.navigator.go(folder(""))
    rest(editor)
    let items = editor.session.files.map { $0.directory ? Pick.folder(Exact($0.name)) : note($0.name) }
    precondition(items.count > 2)
    var entered: Pick?
    editor.navigator.go(folder(""), items[0])
    editor.navigator.go(folder(""), items[1])
    editor.navigator.go(folder(""), items[2])
    editor.writer.afterwards { entered = editor.session.place?.pick }
    precondition(entered == nil)
    rest(editor)
    spin { entered != nil }
    precondition(entered == items[2])
}
