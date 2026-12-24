#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
./gradlew checkBoundaries :shared:linkDebugFrameworkMacosArm64
app=macosApp/build/Axonory.app
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources/Demo"
cp fixtures/*.md "$app/Contents/Resources/Demo/"
mkdir -p "$app/Contents/Resources/ru.lproj"
cp macosApp/Info.plist "$app/Contents/"
compile() { xcrun swiftc -target arm64-apple-macos14.0 -F shared/build/bin/macosArm64/debugFramework -framework VaultCore "$@"; }
compile -parse-as-library macosApp/{,files/}*.swift -o "$app/Contents/MacOS/Axonory" & jobs=($!)
if [[ "${1:-}" == test ]]; then
    # Independent programs, so they compile at the same time.
    compile macosApp/files/{DemoFile,LocalVault,PrivateFiles,FolderFiles}.swift macosApp/Place.swift macosApp/tests/main.swift \
        -o macosApp/build/FileTest & jobs+=($!)
    plist=macosApp/build/EditorTest.plist
    cp macosApp/Info.plist "$plist"
    plutil -replace CFBundleIdentifier -string com.ifyou.axonory.test "$plist"
    compile -Xlinker -sectcreate -Xlinker __TEXT -Xlinker __info_plist -Xlinker "$plist" \
        $(ls macosApp/{,files/}*.swift | grep -v /Axonory.swift) macosApp/tests/editor/main.swift -o macosApp/build/EditorTest & jobs+=($!)
fi
for job in "${jobs[@]}"; do wait "$job"; done
codesign --force --sign - "$app"
if [[ "${1:-}" == test ]]; then
    # Tests run in a home of their own, outside the user's data. Only the settings need cleaning by name.
    clean() {
        for id in com.ifyou.axonory.test com.ifyou.axonory.test.place; do
            defaults delete "$id" 2>/dev/null || true
            rm -f "$HOME/Library/Preferences/$id.plist"
        done
    }
    clean
    home=$(mktemp -d "$PWD/macosApp/build/home.XXXXXX")
    trap 'chmod -R u+rwx "$home"; rm -rf "$home"; clean' EXIT
    CFFIXED_USER_HOME="$home" macosApp/build/FileTest
    CFFIXED_USER_HOME="$home" macosApp/build/EditorTest
fi
