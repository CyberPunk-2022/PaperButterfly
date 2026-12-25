// swift-tools-version: 6.0

import PackageDescription

let package = Package(
    name: "PaperButterflyCore",
    platforms: [
        .iOS(.v18),
        .macOS(.v15)
    ],
    products: [
        .library(name: "PaperButterflyCore", targets: ["PaperButterflyCore"])
    ],
    targets: [
        .target(name: "PaperButterflyCore", resources: [.process("Resources"), .copy("Skills")]),
        .testTarget(
            name: "PaperButterflyCoreTests",
            dependencies: ["PaperButterflyCore"]
        )
    ]
)
