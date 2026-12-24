#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
./gradlew :shared:linkDebugFrameworkMacosArm64
app=macosApp/build/SecondBrain.app
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources/Demo"
cp fixtures/*.md "$app/Contents/Resources/Demo/"
cp macosApp/Info.plist "$app/Contents/"
xcrun swiftc -parse-as-library -target arm64-apple-macos14.0 \
    -F shared/build/bin/macosArm64/debugFramework -framework VaultCore \
    macosApp/*.swift -o "$app/Contents/MacOS/SecondBrain"
codesign --force --sign - "$app"
if [[ "${1:-}" == test ]]; then
    xcrun swiftc -target arm64-apple-macos14.0 \
        -F shared/build/bin/macosArm64/debugFramework -framework VaultCore \
        macosApp/DemoFile.swift macosApp/LocalVault.swift macosApp/PrivateFiles.swift macosApp/tests/main.swift -o macosApp/build/FileTest
    macosApp/build/FileTest
fi
