// swift-tools-version: 6.0
import Foundation
import PackageDescription

// Gradle builds VaultCore.framework outside this package. A binary target would need an XCFramework inside it and
// would not resolve before the first Gradle build. SwiftPM forbids unsafe flags to dependencies only, and this
// package is an application that nothing depends on.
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
                    "-framework", "AuthenticationServices",
                    "-framework", "Security",
                    "-Xlinker", "-dead_strip",
                ]),
            ]
        ),
        .testTarget(
            name: "AxonoryTests",
            dependencies: ["Axonory"],
            swiftSettings: [.unsafeFlags(["-F", frameworkPath])],
            linkerSettings: [.unsafeFlags([
                "-F", frameworkPath,
                "-framework", "VaultCore",
                "-framework", "AuthenticationServices",
                "-framework", "Security",
                "-Xlinker", "-dead_strip",
            ])]
        ),
    ]
)
