// swift-tools-version:6.2
import PackageDescription

// On Linux `Crypto` is Swift Crypto on BoringSSL. On Darwin the same product re-exports CryptoKit of the system.
let package = Package(
    name: "bridge",
    platforms: [.macOS(.v14)],
    dependencies: [.package(url: "https://github.com/apple/swift-crypto.git", exact: "5.4.0")],
    targets: [
        .executableTarget(name: "bridge", dependencies: [.product(name: "Crypto", package: "swift-crypto")])
    ]
)
