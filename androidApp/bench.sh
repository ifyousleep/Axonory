#!/bin/bash
# Times the core behind the document provider: androidApp/bench.sh <serial of an emulator> [rounds] [notes...].
# WORDS=300 gives every note as many different words of its own, which is what the search index depends on.
# The vault is synthetic and lies in Documents/AxonoryBench-* until the end of the run.
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:-}" in emulator-*) ;; *) echo "Only for emulators"; exit 1;; esac
adb=("${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb" -s "$1")
rounds=${2:-3}; shift; shift || true
./gradlew -q -Pbench :androidApp:assembleDebug :androidApp:assembleDebugAndroidTest
"${adb[@]}" install -r -t androidApp/build/outputs/apk/debug/androidApp-debug.apk > /dev/null
"${adb[@]}" install -r -t androidApp/build/outputs/apk/androidTest/debug/androidApp-debug-androidTest.apk > /dev/null
# Files that the provider has made belong to it, so only the shell can remove them.
clean() { "${adb[@]}" shell "rm -rf /sdcard/Documents/AxonoryBench* /sdcard/AxonoryBench*"; }
trap clean EXIT
for notes in "${@:-1000}"; do
    clean
    "${adb[@]}" shell am instrument -w -e notes "$notes" -e rounds "$rounds" -e words "${WORDS:-0}" com.ifyou.axonory.test/com.ifyou.axonory.Benchmark
done
