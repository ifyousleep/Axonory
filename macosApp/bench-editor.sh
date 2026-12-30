#!/bin/bash
# Times the macOS Live Preview editor on a long note: macosApp/bench-editor.sh [rounds] [blocks].
# BUILD=Debug measures a debug framework and unoptimized Swift.
set -euo pipefail
cd "$(dirname "$0")/.."
rounds=${1:-15}
blocks=${2:-2000}
kind=${BUILD:-Release}
fast=(-O)
if [[ "$kind" == Debug ]]; then fast=(); fi
./gradlew -q ":shared:link${kind}FrameworkMacosArm64"
mkdir -p macosApp/build
lower=$(tr '[:upper:]' '[:lower:]' <<< "$kind")
sources=()
while IFS= read -r file; do
    [[ "$file" == */Axonory.swift ]] || sources+=("$file")
done < <(find macosApp/Sources/Axonory -name '*.swift' | sort)
xcrun swiftc -swift-version 6 -warnings-as-errors "${fast[@]+"${fast[@]}"}" -target arm64-apple-macos14.0 \
    -F "shared/build/bin/macosArm64/${lower}Framework" -framework VaultCore \
    "${sources[@]}" macosApp/Tests/EditorBench/main.swift -o macosApp/build/EditorBench
if [[ "$rounds" == 0 ]]; then exit; fi
macosApp/build/EditorBench "$rounds" "$blocks"
