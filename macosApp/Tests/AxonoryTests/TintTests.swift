import Foundation
import Testing

@testable import Axonory

private func luminance(_ hex: Int) -> Double {
    let parts = [hex >> 16, hex >> 8, hex].map { part -> Double in
        let value = Double(part & 0xFF) / 255
        return value <= 0.04045 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * parts[0] + 0.7152 * parts[1] + 0.0722 * parts[2]
}

private func contrast(_ a: Int, _ b: Int) -> Double {
    let pair = [luminance(a), luminance(b)].sorted()
    return (pair[1] + 0.05) / (pair[0] + 0.05)
}

/// A tone is a text on its own soft fill and on the window. Increased contrast must raise it.
@Test func tonesAreReadable() {
    for (tone, soft) in [(Tint.attention, Tint.attentionSoft), (.danger, .dangerSoft)] {
        for (color, strong, fill, window) in [
            (tone.light, tone.strongLight, soft.light, 0xECECEC), (tone.dark, tone.strongDark, soft.dark, 0x323232),
        ] {
            #expect(contrast(color, fill) >= 4.5)
            #expect(contrast(color, window) >= 4.5)
            #expect(contrast(strong, fill) > contrast(color, fill))
        }
    }
}

/// The letter of the first priority is read on its own plate, and the dot of the impulse is seen on its disc.
@Test func filledSignsAreReadable() {
    let (letter, plate) = (Tint.first, Tint.firstPlate)
    #expect(contrast(letter.light, plate.light) >= 4.5 && contrast(letter.dark, plate.dark) >= 4.5)
    #expect(contrast(letter.strongLight, plate.strongLight) > contrast(letter.light, plate.light))
    #expect(contrast(letter.strongDark, plate.strongDark) > contrast(letter.dark, plate.dark))
    #expect(contrast(Tint.impulse.dot, Tint.impulse.plate) >= 4.5)
}

/// The letter tells projects apart, and the tint only helps.
@Test func lettersOfProjectsAreReadable() {
    for tint in ProjectTint.all {
        for (letter, strong, plate) in [
            (tint.letter.light, tint.letter.strongLight, tint.soft.light), (tint.letter.dark, tint.letter.strongDark, tint.soft.dark),
        ] {
            #expect(contrast(letter, plate) >= 4.5)
            #expect(contrast(strong, plate) > contrast(letter, plate))
        }
    }
}
