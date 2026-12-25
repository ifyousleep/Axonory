// swift-tools-version: 6.0
import Foundation
import PackageDescription

let frameworkPath = URL(fileURLWithPath: #filePath)
    .deletingLastPathComponent()
    .deletingLastPathComponent()
    .appendingPathComponent("shared/build/bin/macosArm64/debugFramework")
    .path

let package = Package(
    name: "Axonory",
    platforms: [.macOS(.v14)],
    products: [
        .executable(name: "Axonory", targets: ["Axonory"]),
    ],
    targets: [
        .executableTarget(
            name: "Axonory",
            path: ".",
            exclude: [
                "tests",
                "build",
                "icon",
                "Resources",
                "Info.plist",
                "build.sh",
                "bench.sh",
            ],
            swiftSettings: [
                .unsafeFlags([
                    "-F", frameworkPath,
                ]),
            ],
            linkerSettings: [
                .unsafeFlags([
                    "-F", frameworkPath,
                    "-framework", "VaultCore",
                ]),
            ]
        ),
    ]
)
