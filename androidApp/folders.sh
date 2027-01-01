#!/bin/bash
# Checks new folders on the document provider of the system: androidApp/folders.sh <serial of an emulator>.
# The vault is synthetic and lies in AxonoryBench-*, mostly in Documents, until the end of the run.
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:-}" in emulator-*) ;; *) echo "Only for emulators"; exit 1;; esac
adb=("${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb" -s "$1")
./gradlew -q -Pbench :androidApp:assembleDebug :androidApp:assembleDebugAndroidTest
"${adb[@]}" install -r -t androidApp/build/outputs/apk/debug/androidApp-debug.apk > /dev/null
"${adb[@]}" install -r -t androidApp/build/outputs/apk/androidTest/debug/androidApp-debug-androidTest.apk > /dev/null
trap '"${adb[@]}" shell "rm -rf /sdcard/Documents/AxonoryBench* /sdcard/AxonoryBench*"' EXIT
result=$("${adb[@]}" shell am instrument -w -e check folders com.ifyou.axonory.test/com.ifyou.axonory.Benchmark)
echo "$result"
grep -q "Folder contract OK" <<< "$result"
