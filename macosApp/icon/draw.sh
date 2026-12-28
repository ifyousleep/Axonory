#!/bin/bash
# Draws Axonory.icns again. The build only copies it.
set -euo pipefail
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
    // The grid of macOS: a plate of 824 in a canvas of 1024.
    let unit = CGFloat(pixels) / 1024
    c.translateBy(x: 0, y: CGFloat(pixels)); c.scaleBy(x: unit, y: -unit)
    c.setFillColor(color(0x2447C4))
    c.addPath(CGPath(roundedRect: CGRect(x: 100, y: 100, width: 824, height: 824), cornerWidth: 185, cornerHeight: 185, transform: nil))
    c.fillPath()
    // The mark of docs/design/branding/axonory.svg on its grid of 108. The plate shows the middle 72, as an Android launcher does.
    let scale = 824.0 / 72
    c.translateBy(x: 512 - 54 * scale, y: 512 - 54 * scale); c.scaleBy(x: scale, y: scale)
    c.setStrokeColor(color(0xFFFFFF)); c.setLineWidth(9.5); c.setLineCap(.round); c.setLineJoin(.round)
    c.move(to: CGPoint(x: 36, y: 74)); c.addLine(to: CGPoint(x: 51.2, y: 37.2))
    c.addQuadCurve(to: CGPoint(x: 56.8, y: 37.2), control: CGPoint(x: 54, y: 30.6))
    c.addLine(to: CGPoint(x: 72, y: 74)); c.strokePath()
    c.setFillColor(color(0xFFB98A))
    c.fillEllipse(in: CGRect(x: 54 - 6.4, y: 66 - 6.4, width: 12.8, height: 12.8))
    let png = NSBitmapImageRep(cgImage: c.makeImage()!).representation(using: .png, properties: [:])!
    try png.write(to: URL(fileURLWithPath: CommandLine.arguments[1] + "/" + name))
}

// Nothing below 64 pixels: macOS does not recognise the plate in such a small image and puts it into a grey frame.
// Without them it makes the small sizes from a larger one.
try draw(64, "icon_32x32@2x.png")
for size in [128, 256, 512] {
    try draw(size, "icon_\(size)x\(size).png")
    try draw(size * 2, "icon_\(size)x\(size)@2x.png")
}
SWIFT
iconutil -c icns "$work/Axonory.iconset" -o Axonory.icns
