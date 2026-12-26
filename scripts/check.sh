#!/bin/bash
# Run from any directory. The macOS checks require Xcode on Apple Silicon.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 scripts/format.py
./gradlew --continue -Pcoverage coreCoverage spotlessCheck checkBoundaries :detekt :shared:jvmTest \
    :androidApp:testDebugUnitTest :android:designsystem:lintDebug :android:storage:lintDebug \
    :androidApp:lintDebug :androidApp:assembleRelease
if [[ "$(uname -s)" == Darwin && "$(uname -m)" == arm64 ]]; then
    ./gradlew :core:domain:checkKotlinAbi :shared:macosArm64Test
    plutil -lint macosApp/Sources/Axonory/Resources/{en,ru}.lproj/Localizable.strings
    swift format lint --strict --configuration .swift-format -r macosApp/Sources macosApp/Tests
    ./macosApp/build.sh test
    swift test --package-path macosApp
else
    echo "Skipped native checks (require Apple Silicon and Xcode)."
fi
