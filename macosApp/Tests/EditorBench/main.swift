import AppKit
import SwiftUI
import VaultCore

/// Stands in for the app itself, which has its own entry point.
enum Axonory { static let window = "vault" }

private func millis(_ duration: Duration) -> Double {
    let parts = duration.components
    return Double(parts.seconds) * 1_000 + Double(parts.attoseconds) / 1_000_000_000_000_000
}

private func format(_ value: Double) -> String {
    let rounded = (value * 100).rounded() / 100
    return "\(rounded)"
}

private func percentile(_ sorted: [Double], _ p: Double) -> Double {
    guard !sorted.isEmpty else { return 0 }
    let index = min(sorted.count - 1, Int((Double(sorted.count - 1) * p).rounded()))
    return sorted[index]
}

private func report(_ label: String, _ samples: [Double]) {
    let sorted = samples.sorted()
    let median = percentile(sorted, 0.5)
    let p95 = percentile(sorted, 0.95)
    let worst = sorted.last ?? 0
    print("\(label): \(format(median)) / \(format(p95)) / \(format(worst)) ms (n=\(samples.count))")
}

private func spin(_ done: () -> Bool) {
    let limit = Date().addingTimeInterval(20)
    while !done() {
        precondition(Date() < limit, "Timed out waiting for async highlight")
        RunLoop.main.run(until: Date().addingTimeInterval(0.002))
    }
}

@MainActor private func findField(_ view: NSView) -> NSTextView? {
    view as? NSTextView ?? view.subviews.lazy.compactMap(findField).first
}

@MainActor private func runBenchmark(rounds: Int, blocks: Int) {
    let clock = ContinuousClock()
    let part = "## Шаг\n\nСажаем **кедр** и поливаем.\n\n"
    let baseText = String(repeating: part, count: blocks)
    let partLength = part.utf16.count
    let anywhere = NSRange(location: NSNotFound, length: 0)
    let size = 20.0
    var text = baseText
    var marks: Mark?
    let window = NSWindow(
        contentRect: NSRect(x: 0, y: 0, width: 760, height: 400),
        styleMask: [], backing: .buffered, defer: true)
    defer { window.orderOut(nil) }

    func makeRoot() -> PlainText {
        PlainText(
            text: Binding(get: { text }, set: { text = $0 }),
            label: "Bench",
            page: Page(size: size, source: false, mark: marks) { marks = $0 }
        ) {}
    }

    func openFresh() -> NSTextView {
        text = baseText
        marks = nil
        window.contentView = NSHostingView(rootView: makeRoot())
        window.contentView?.layoutSubtreeIfNeeded()
        let view = findField(window.contentView!)!
        window.makeFirstResponder(view)
        RunLoop.main.run(until: Date().addingTimeInterval(0.02))
        return view
    }

    func checkBold(_ words: String, in view: NSTextView) -> Bool {
        let location = (view.string as NSString).range(of: words).location
        guard location != NSNotFound, let font = view.textStorage?.attribute(.font, at: location, effectiveRange: nil) as? NSFont else {
            return false
        }
        return font.fontDescriptor.symbolicTraits.contains(.bold)
    }

    // Warm up AppKit, TextKit, and CoreText once before measuring.
    var view = openFresh()
    view.setSelectedRange(NSRange(location: 0, length: 0))
    for key in ["*", "*", "а", "*", "*", "\n"] {
        view.insertText(key, replacementRange: anywhere)
        RunLoop.main.run(until: Date().addingTimeInterval(0.005))
    }
    spin { checkBold("а**", in: view) }
    for step in 1...20 {
        let target = min((view.string as NSString).length - 1, step * partLength * max(1, blocks / 22) + 20)
        view.setSelectedRange(NSRange(location: target, length: 0))
    }

    print("blocks: \(blocks), bytes: \(baseText.utf8.count / 1_024) KiB, rounds: \(rounds). Median / p95 / max, ms")
    var before = rusage()
    getrusage(RUSAGE_SELF, &before)
    let wallStart = clock.now

    // 1. Open and dress (full Painter pass on the entire note).
    var dressSamples = [Double]()
    let dressView = NSTextView(usingTextLayoutManager: false)
    dressView.string = baseText
    for _ in 0..<rounds {
        let elapsed = clock.measure {
            Painter().dress(dressView, size: size, source: false, at: NSRange(location: 0, length: 0))
        }
        dressSamples.append(millis(elapsed))
    }
    report("open and dress", dressSamples)

    // 2. Keystroke on the main thread (must stay fast while highlighting runs asynchronously).
    var keySamples = [Double]()
    for _ in 0..<rounds {
        view = openFresh()
        view.setSelectedRange(NSRange(location: 0, length: 0))
        for key in ["*", "*", "а", "*", "*", "\n"] {
            let elapsed = clock.measure {
                view.insertText(key, replacementRange: anywhere)
            }
            keySamples.append(millis(elapsed))
            RunLoop.main.run(until: Date().addingTimeInterval(0.005))
        }
        spin { checkBold("а**", in: view) }
    }
    report("keystroke (main thread)", keySamples)

    // 3. Cursor move in AppKit (20 jumps per round across the long note).
    view = openFresh()
    var moveSamples = [Double]()
    let stride = partLength * max(1, blocks / 22)
    let length = (view.string as NSString).length
    for _ in 0..<rounds {
        for step in 1...20 {
            let target = min(length - 1, step * stride + 20)
            let elapsed = clock.measure {
                view.setSelectedRange(NSRange(location: target, length: 0))
            }
            moveSamples.append(millis(elapsed))
        }
    }
    report("cursor move (AppKit)", moveSamples)

    // 4. Pure Highlighter diff cost for a cursor move (isolates Swift highlighter from CoreText layout).
    let markup = Highlighter.read(baseText, source: false)
    let farRange = NSRange(location: max(0, length - partLength), length: 0)
    var diffSamples = [Double]()
    var lastRange = NSRange(location: 0, length: 0)
    var lastStretches = Highlighter.stretches(markup, at: lastRange)
    for round in 0..<rounds {
        let nextRange = round % 2 == 0 ? farRange : NSRange(location: 0, length: 0)
        var changedCount = 0
        let elapsed = clock.measure {
            let nextStretches = Highlighter.stretches(markup, at: nextRange)
            changedCount = Highlighter.changes(from: lastStretches, to: nextStretches, edited: 0..<0, shift: 0).count
            lastStretches = nextStretches
        }
        lastRange = nextRange
        precondition(changedCount >= 0 && lastRange.location >= 0)
        diffSamples.append(millis(elapsed))
    }
    report("cursor diff (Highlighter)", diffSamples)

    var after = rusage()
    getrusage(RUSAGE_SELF, &after)
    let wall = clock.now - wallStart
    func cpu(_ u: rusage) -> Double {
        Double(u.ru_utime.tv_sec + u.ru_stime.tv_sec) + Double(u.ru_utime.tv_usec + u.ru_stime.tv_usec) / 1_000_000
    }
    print(
        "CPU: \(format(cpu(after) - cpu(before))) s of \(format(millis(wall) / 1_000)) s, "
            + "peak memory: \(after.ru_maxrss / 1_048_576) MiB")
}

let arguments = CommandLine.arguments.dropFirst().compactMap(Int.init)
let rounds = max(1, arguments.first ?? 15)
let blocks = max(100, arguments.dropFirst().first ?? 2_000)

MainActor.assumeIsolated {
    runBenchmark(rounds: rounds, blocks: blocks)
}
