import SwiftUI

/// A List on macOS 14 has no SwiftUI binding for its scroll offset. Observe the enclosing clip view
/// once per list, without taking over its delegate, selection or keyboard handling.
@MainActor final class BacklogPosition: NSObject {
    private weak var clip: NSClipView?
    private var active = false
    private(set) var offset: CGFloat = 0

    func enter() { active = true }

    func leave() {
        active = false
        NotificationCenter.default.removeObserver(self, name: NSView.boundsDidChangeNotification, object: nil)
        clip = nil
    }

    func attach(_ view: NSClipView) {
        guard active, clip !== view else { return }
        let center = NotificationCenter.default
        center.removeObserver(self, name: NSView.boundsDidChangeNotification, object: nil)
        clip = view
        if offset > 0 {
            var bounds = view.bounds
            bounds.origin.y = offset
            view.scroll(to: view.constrainBoundsRect(bounds).origin)
            view.enclosingScrollView?.reflectScrolledClipView(view)
        }
        view.postsBoundsChangedNotifications = true
        center.addObserver(self, selector: #selector(scrolled), name: NSView.boundsDidChangeNotification, object: view)
    }

    @objc private func scrolled(_ notice: Notification) {
        guard active, let clip, clip.window != nil, clip.bounds.height > 0 else { return }
        offset = max(0, clip.bounds.minY)
    }
}

/// A visible row gives us the native scroll view even when a section header is off screen.
struct BacklogScrollProbe: NSViewRepresentable {
    let position: BacklogPosition

    final class Probe: NSView {
        weak var position: BacklogPosition?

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
