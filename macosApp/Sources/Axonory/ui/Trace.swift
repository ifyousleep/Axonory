import SwiftUI

/// Temporary: tells CI what happens to the keyboard of a card.
@MainActor enum Trace {
    static var on = false
    static let begun = Date()
    static func log(_ text: String) {
        guard on else { return }
        let ms = Int(Date().timeIntervalSince(begun) * 1000)
        FileHandle.standardError.write(Data("TRACE \(ms) \(text)\n".utf8))
    }
    static func name(_ view: AnyObject?) -> String {
        guard let view else { return "nil" }
        let id = UInt(bitPattern: ObjectIdentifier(view).hashValue) % 100_000
        return "\(type(of: view))#\(id)"
    }
}
