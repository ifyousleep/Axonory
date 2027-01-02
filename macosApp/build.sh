#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
# The app gets an optimized core, which is several times faster in a large vault. Tests build sooner without it.
kind=Release; fast=(-O)
if [[ "${1:-}" == test ]]; then kind=Debug; fast=(); fi
tasks=(checkBoundaries ":shared:link${kind}FrameworkMacosArm64")
if [[ "${1:-}" == test ]]; then tasks+=(:core:contract:linkDebugFrameworkMacosArm64); fi
./gradlew --parallel "${tasks[@]}"
app=macosApp/build/Axonory.app
# Nothing of an earlier build may stay in the bundle, such as a renamed note of the demo.
rm -rf "$app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources/Demo"
cp fixtures/*.md "$app/Contents/Resources/Demo/"
mkdir -p "$app/Contents/Resources/en.lproj" "$app/Contents/Resources/ru.lproj"
if [[ -f macosApp/Sources/Axonory/Resources/en.lproj/Localizable.strings ]]; then cp macosApp/Sources/Axonory/Resources/en.lproj/Localizable.strings "$app/Contents/Resources/en.lproj/"; fi
if [[ -f macosApp/Sources/Axonory/Resources/ru.lproj/Localizable.strings ]]; then cp macosApp/Sources/Axonory/Resources/ru.lproj/Localizable.strings "$app/Contents/Resources/ru.lproj/"; fi
cp macosApp/Info.plist "$app/Contents/"
macos_client="${AXONORY_MACOS_OAUTH_CLIENT_ID-}"
if [[ -z "${AXONORY_MACOS_OAUTH_CLIENT_ID+x}" && -f oauth.properties ]]; then
    macos_client=$(awk -F= '/^[[:space:]]*macos.clientId=/{sub(/^[^=]*=/,""); print; exit}' oauth.properties | tr -d '[:space:]')
fi
if [[ -z "${AXONORY_MACOS_OAUTH_CLIENT_ID+x}" && -z "$macos_client" ]]; then
    macos_client="763644984812-0m1ersqnq9tc4mdijmtl64viefsir9c5.apps.googleusercontent.com"
fi
macos_client=$(printf '%s' "$macos_client" | tr -d '[:space:]')
plutil -replace AXONORYMacOSOAuthClientID -string "$macos_client" "$app/Contents/Info.plist"
if [[ -n "$macos_client" && "$macos_client" == *.apps.googleusercontent.com ]]; then
    macos_scheme="com.googleusercontent.apps.${macos_client%.apps.googleusercontent.com}"
    plutil -replace CFBundleURLTypes -json "[{\"CFBundleURLName\":\"com.ifyou.axonory.oauth\",\"CFBundleURLSchemes\":[\"$macos_scheme\"]}]" "$app/Contents/Info.plist"
else
    plutil -remove CFBundleURLTypes "$app/Contents/Info.plist" 2>/dev/null || true
fi
cp macosApp/icon/Axonory.icns "$app/Contents/Resources/"
# Both apps name things in the same letters, so there is one file of them.
cp android/designsystem/src/main/res/font/heading.ttf android/designsystem/src/main/assets/licenses/RobotoFlex-OFL.txt "$app/Contents/Resources/"
core=shared
compile() {
    local fw_kind
    fw_kind=$(tr '[:upper:]' '[:lower:]' <<< "$kind")
    xcrun swiftc -swift-version 6 -warnings-as-errors -target arm64-apple-macos14.0 ${fast[@]+"${fast[@]}"} \
        -F "$core/build/bin/macosArm64/${fw_kind}Framework" -framework VaultCore \
        -framework Security -framework AuthenticationServices -Xlinker -dead_strip "$@"
}
# Everything under Sources/Axonory, whatever folder it lies in.
sources=()
while IFS= read -r file; do sources+=("$file"); done < <(find macosApp/Sources/Axonory -name '*.swift' | sort)
compile -parse-as-library "${sources[@]}" -o "$app/Contents/MacOS/Axonory" & jobs=($!)
if [[ "${1:-}" == test ]]; then
    # Independent programs, so they compile at the same time. They also need the contracts, which the app does not have.
    core=core/contract
    compile macosApp/Sources/Axonory/files/{DemoFile,LocalVault,PrivateFiles,FolderFiles}.swift macosApp/Sources/Axonory/ui/{Place,Localize}.swift macosApp/Tests/Files/main.swift \
        -o macosApp/build/FilesTest & jobs+=($!)
    compile macosApp/Sources/Axonory/files/CryptoKitPrimitives.swift macosApp/Tests/Exchange/main.swift \
        -o macosApp/build/ExchangeTest & jobs+=($!)
    model=()
    for file in "${sources[@]}"; do [[ "$file" == */Axonory.swift ]] || model+=("$file"); done
    test_id="com.ifyou.axonory.test.$(uuidgen)"
    plist=macosApp/build/WindowTest.plist
    cp macosApp/Info.plist "$plist"
    plutil -replace CFBundleIdentifier -string "$test_id" "$plist"
    compile -Xlinker -sectcreate -Xlinker __TEXT -Xlinker __info_plist -Xlinker "$plist" \
        "${model[@]}" macosApp/Tests/Window/*.swift -o macosApp/build/WindowTest & jobs+=($!)
fi
for job in "${jobs[@]}"; do wait "$job"; done
# The hardened runtime needs no key. A signature for other Macs and notarization do.
codesign --force --options runtime --sign - "$app"
if [[ "${1:-}" == test ]]; then
    # Tests run in a home of their own, outside the user's data. Only the settings need cleaning by name.
    clean() {
        for id in "$test_id" "$test_id.place"; do
            defaults delete "$id" 2>/dev/null || true
            rm -f "$HOME/Library/Preferences/$id.plist"
        done
    }
    # The refusal contract creates a mode-000 directory. Keep it outside Gradle's source scan.
    # Foundation shortens /private/var to /var, a symlink rejected by the vault adapter.
    home=$(mktemp -d "$HOME/Library/Caches/axonory-test.XXXXXX")
    home=$(cd "$home" && pwd -P)
    trap 'chflags -R nouchg "$home" 2>/dev/null || true; chmod -R u+rwx "$home"; rm -rf "$home"; clean' EXIT
    AXONORY_TEST_SUITE="$test_id.place" CFFIXED_USER_HOME="$home" macosApp/build/FilesTest
    CFFIXED_USER_HOME="$home" macosApp/build/WindowTest
fi
