import SwiftUI

/// Lists and scroll views on macOS 14 have no SwiftUI binding for their offset. Observe the enclosing clip view
/// once per view, without taking over its delegate, selection or keyboard handling.
@MainActor final class ScrollOffset: NSObject {
    private weak var clip: NSClipView?
    private var active = false
    private var remembered: CGFloat = 0

    // AppKit may adjust the origin during layout without posting a bounds notification.
    // The visible clip is the authority while it is attached.
    var offset: CGFloat {
        guard active, let clip, clip.window != nil, clip.bounds.height > 0 else { return remembered }
        return max(0, clip.bounds.minY)
    }

    func enter() { active = true }

    /// Only the given view lets go. Another one may have taken its place already.
    func leave(_ view: NSClipView) { if clip === view { leave() } }

    func leave() {
        remembered = offset
        active = false
        NotificationCenter.default.removeObserver(self, name: NSView.boundsDidChangeNotification, object: nil)
        clip = nil
    }

    /// The view goes to the remembered place, unless it is at a better one.
    func attach(_ view: NSClipView, moves: Bool = true) {
        guard active, clip !== view else { return }
        let center = NotificationCenter.default
        center.removeObserver(self, name: NSView.boundsDidChangeNotification, object: nil)
        remembered = offset
        clip = view
        if moves, remembered > 0 {
            var bounds = view.bounds
            bounds.origin.y = remembered
            view.scroll(to: view.constrainBoundsRect(bounds).origin)
            view.enclosingScrollView?.reflectScrolledClipView(view)
        }
        view.postsBoundsChangedNotifications = true
        center.addObserver(self, selector: #selector(scrolled), name: NSView.boundsDidChangeNotification, object: view)
    }

    @objc private func scrolled(_ notice: Notification) {
        guard active, let clip, clip.window != nil, clip.bounds.height > 0 else { return }
        remembered = max(0, clip.bounds.minY)
    }
}

/// A visible row gives us the native scroll view even when a section header is off screen.
struct ScrollProbe: NSViewRepresentable {
    let position: ScrollOffset

    final class Probe: NSView {
        weak var position: ScrollOffset?

        override func viewDidMoveToWindow() {
            super.viewDidMoveToWindow()
            DispatchQueue.main.async { [weak self] in
                guard let self, window != nil, let clip = enclosingScrollView?.contentView else { return }
                position?.attach(clip)
            }
        }

        override func hitTest(_ point: NSPoint) -> NSView? { nil }
    }

    func makeNSView(context: Context) -> Probe {
        let view = Probe()
        view.position = position
        return view
    }

    func updateNSView(_ view: Probe, context: Context) { view.position = position }
}
