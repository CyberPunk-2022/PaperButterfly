import AppKit
import Foundation

struct IconVariant {
    let filename: String
    let pixels: Int
}

let root = URL(fileURLWithPath: FileManager.default.currentDirectoryPath)
let outputDirectory = root
    .appendingPathComponent("PaperButterfly")
    .appendingPathComponent("Resources")
    .appendingPathComponent("Assets.xcassets")
    .appendingPathComponent("AppIcon.appiconset")

let variants = [
    IconVariant(filename: "AppIcon-20x20@2x.png", pixels: 40),
    IconVariant(filename: "AppIcon-20x20@3x.png", pixels: 60),
    IconVariant(filename: "AppIcon-29x29@2x.png", pixels: 58),
    IconVariant(filename: "AppIcon-29x29@3x.png", pixels: 87),
    IconVariant(filename: "AppIcon-40x40@2x.png", pixels: 80),
    IconVariant(filename: "AppIcon-40x40@3x.png", pixels: 120),
    IconVariant(filename: "AppIcon-60x60@2x.png", pixels: 120),
    IconVariant(filename: "AppIcon-60x60@3x.png", pixels: 180),
    IconVariant(filename: "AppIcon-20x20~ipad@1x.png", pixels: 20),
    IconVariant(filename: "AppIcon-20x20~ipad@2x.png", pixels: 40),
    IconVariant(filename: "AppIcon-29x29~ipad@1x.png", pixels: 29),
    IconVariant(filename: "AppIcon-29x29~ipad@2x.png", pixels: 58),
    IconVariant(filename: "AppIcon-40x40~ipad@1x.png", pixels: 40),
    IconVariant(filename: "AppIcon-40x40~ipad@2x.png", pixels: 80),
    IconVariant(filename: "AppIcon-76x76@1x.png", pixels: 76),
    IconVariant(filename: "AppIcon-76x76@2x.png", pixels: 152),
    IconVariant(filename: "AppIcon-83.5x83.5@2x.png", pixels: 167),
    IconVariant(filename: "AppIcon-1024x1024.png", pixels: 1024)
]

let iconURL = root.appendingPathComponent("Tools/PaperButterflyIcon.svg")
guard let artwork = NSImage(contentsOf: iconURL) else {
    throw CocoaError(.fileReadCorruptFile, userInfo: [NSURLErrorKey: iconURL])
}

for variant in variants {
    let pixels = variant.pixels
    let bounds = NSRect(x: 0, y: 0, width: pixels, height: pixels)
    guard let canvas = CGContext(
        data: nil,
        width: pixels,
        height: pixels,
        bitsPerComponent: 8,
        bytesPerRow: 0,
        space: CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB(),
        bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
    ) else {
        throw CocoaError(.fileWriteUnknown)
    }

    NSGraphicsContext.saveGraphicsState()
    let context = NSGraphicsContext(cgContext: canvas, flipped: false)
    NSGraphicsContext.current = context
    context.imageInterpolation = .high
    artwork.draw(in: bounds)
    NSGraphicsContext.restoreGraphicsState()

    guard
        let image = canvas.makeImage(),
        let png = NSBitmapImageRep(cgImage: image).representation(using: .png, properties: [:])
    else {
        throw CocoaError(.fileWriteUnknown)
    }
    try png.write(to: outputDirectory.appendingPathComponent(variant.filename))
}
