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
    defaultLocalization: "en",
    platforms: [.macOS(.v14)],
    products: [
        .executable(name: "Axonory", targets: ["Axonory"]),
    ],
    targets: [
        .executableTarget(
            name: "Axonory",
            resources: [.process("Resources")],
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
        .testTarget(
            name: "AxonoryTests",
            dependencies: ["Axonory"],
            swiftSettings: [.unsafeFlags(["-F", frameworkPath])],
            linkerSettings: [.unsafeFlags(["-F", frameworkPath, "-framework", "VaultCore"])]
        ),
    ]
)
