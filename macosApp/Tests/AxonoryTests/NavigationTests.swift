import Foundation
import Testing

@testable import Axonory

@Test func pathsRetainByteIdentityAfterRestoringNavigation() throws {
    let path = Exact("Cafe\u{301}.md")
    let place = Place(route: .folder(Exact("")), pick: .note(path), source: true)
    let restored = try JSONDecoder().decode(Place.self, from: JSONEncoder().encode(place))
    #expect(restored == place)
    #expect(restored.pick != .note(Exact("Café.md")))
}

@Test func sidebarRespectsManualVisibility() {
    var rule = SidebarRule()
    #expect(rule.resized(to: 600, visible: false) == nil)
    #expect(rule.resized(to: 1200, visible: false) == nil)
    #expect(rule.resized(to: 600, visible: true) == false)
    #expect(rule.resized(to: 1200, visible: false) == true)
}
