#!/bin/bash
# CI runs the same two halves separately. A requested native run must never silently skip.
set -euo pipefail
cd "$(dirname "$0")/.."
mode=${1:-all}
case "$mode" in
    all|android|mac) ;;
    *) echo "Usage: $0 [android|mac]" >&2; exit 2 ;;
esac
if [[ "$mode" != mac ]]; then
    python3 scripts/format.py
    ./gradlew --continue -Pcoverage verifyCoreCoverage spotlessCheck checkBoundaries :detekt :detektTyped :shared:jvmTest \
        :android:storage:testDebugUnitTest :android:designsystem:testDebugUnitTest \
        :androidApp:testDebugUnitTest :android:designsystem:lintDebug :android:storage:lintDebug \
        :androidApp:lintDebug :androidApp:assembleRelease
    for module in core/{domain,application,data,crypto,presentation} feature/{editor,inbox} shared; do
        report="$module/build/reports/jacoco/coreCoverage/coreCoverage.xml"
        if ! grep -q 'counter type="LINE"' "$report"; then
            echo "Missing line coverage in $report" >&2
            exit 1
        fi
    done
fi
if [[ "$mode" == android ]]; then exit 0; fi
if [[ "$(uname -s)" != Darwin || "$(uname -m)" != arm64 ]]; then
    echo "Native checks require Apple Silicon and Xcode." >&2
    if [[ "$mode" == mac ]]; then exit 1; fi
    exit 0
fi
# Native performance tests measure time; avoid competing Gradle tasks on the same runner.
./gradlew --max-workers=1 :core:domain:checkKotlinAbi :feature:editor:checkKotlinAbi :feature:inbox:checkKotlinAbi :shared:macosArm64Test
# The pictures of the Android pages are compared on the system where they were recorded.
./gradlew :androidApp:testDebugScreenshotTestDefaultTestSuite
swift package --package-path macosApp dump-package > /dev/null
plutil -lint macosApp/Sources/Axonory/Resources/{en,ru}.lproj/Localizable.strings
swift format lint --strict --configuration .swift-format -r macosApp/Sources macosApp/Tests tools/ios-smoke/Probe.swift
./macosApp/build.sh test
./scripts/sync-exchange.sh
swift test --package-path macosApp
