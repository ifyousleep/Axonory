#!/bin/bash
# Draws Axonory.icns again. The build only copies it.
set -eu
cd "$(dirname "$0")"
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir "$work/Axonory.iconset"
xcrun swift - "$work/Axonory.iconset" <<'SWIFT'
import AppKit

func color(_ hex: Int) -> CGColor {
    CGColor(srgbRed: CGFloat(hex >> 16) / 255, green: CGFloat(hex >> 8 & 255) / 255, blue: CGFloat(hex & 255) / 255, alpha: 1)
}

func draw(_ pixels: Int, _ name: String) throws {
    let c = CGContext(data: nil, width: pixels, height: pixels, bitsPerComponent: 8, bytesPerRow: 0,
                      space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    // The grid of macOS: a plate of 824 in a canvas of 1024. The page is the one of the Android icon, 22 by 28.
    let unit = CGFloat(pixels) / 1024
    c.translateBy(x: 0, y: CGFloat(pixels)); c.scaleBy(x: unit, y: -unit)
    c.setFillColor(color(0x254947))
    c.addPath(CGPath(roundedRect: CGRect(x: 100, y: 100, width: 824, height: 824), cornerWidth: 185, cornerHeight: 185, transform: nil))
    c.fillPath()
    c.translateBy(x: 512 - 24 * 18, y: 512 - 24 * 18); c.scaleBy(x: 18, y: 18)
    func fill(_ hex: Int, _ points: [(Int, Int)]) {
        c.setFillColor(color(hex))
        c.addLines(between: points.map { CGPoint(x: $0.0, y: $0.1) }); c.closePath(); c.fillPath()
    }
    fill(0xEAF8EA, [(13, 10), (29, 10), (35, 16), (35, 38), (13, 38)])
    fill(0x6ADAB1, [(29, 10), (29, 16), (35, 16)])
    fill(0x254947, [(18, 21), (30, 21), (30, 24), (18, 24)])
    fill(0x254947, [(18, 28), (26, 28), (26, 31), (18, 31)])
    let png = NSBitmapImageRep(cgImage: c.makeImage()!).representation(using: .png, properties: [:])!
    try png.write(to: URL(fileURLWithPath: CommandLine.arguments[1] + "/" + name))
}

for size in [16, 32, 128, 256, 512] {
    try draw(size, "icon_\(size)x\(size).png")
    try draw(size * 2, "icon_\(size)x\(size)@2x.png")
}
SWIFT
iconutil -c icns "$work/Axonory.iconset" -o Axonory.icns
