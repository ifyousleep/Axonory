#!/bin/bash
# Times the core on synthetic vaults: macosApp/bench.sh [rounds] [notes...]. BUILD=Debug measures a debug framework.
# WORDS=300 gives every note as many different words of its own, which is what the search index depends on.
set -euo pipefail
cd "$(dirname "$0")/.."
rounds=${1:-3}; shift || true
kind=${BUILD:-Release}
./gradlew -q ":core:contract:link${kind}FrameworkMacosArm64"
mkdir -p macosApp/build
lower=$(tr '[:upper:]' '[:lower:]' <<< "$kind")
xcrun swiftc -swift-version 6 -warnings-as-errors -O -target arm64-apple-macos14.0 \
    -F "core/contract/build/bin/macosArm64/${lower}Framework" -framework VaultCore \
    macosApp/Sources/Axonory/files/{DemoFile,LocalVault,PrivateFiles,FolderFiles}.swift macosApp/Sources/Axonory/ui/{Localize,Place}.swift macosApp/Tests/Bench/main.swift -o macosApp/build/Bench
if [[ "$rounds" == 0 ]]; then exit; fi
for notes in "${@:-1000}"; do macosApp/build/Bench "$notes" "$rounds" "${WORDS:-0}"; done
