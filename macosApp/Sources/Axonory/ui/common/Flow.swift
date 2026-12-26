import SwiftUI

/// Buttons in a row that continues on the next line.
struct Flow: Layout {
    var spacing = Space.s

    private func places(_ width: Double, _ views: Subviews) -> (size: CGSize, points: [CGPoint]) {
        var points = [CGPoint]()
        var x = 0.0
        var y = 0.0
        var height = 0.0
        var right = 0.0
        for view in views {
            let size = view.sizeThatFits(.unspecified)
            if x > 0, x + size.width > width { (x, y, height) = (0, y + height + spacing, 0) }
            points.append(CGPoint(x: x, y: y))
            right = max(right, x + size.width)
            height = max(height, size.height)
            x += size.width + spacing
        }
        return (CGSize(width: right, height: y + height), points)
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        places(proposal.width ?? .infinity, subviews).size
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (view, point) in zip(subviews, places(bounds.width, subviews).points) {
            view.place(at: CGPoint(x: bounds.minX + point.x, y: bounds.minY + point.y), proposal: .unspecified)
        }
    }
}
