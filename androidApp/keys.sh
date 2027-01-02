#!/bin/bash
# Checks Tink and the key cache in Android Keystore on a device image: androidApp/keys.sh <serial of an emulator>.
# The bytes are synthetic. An emulator has no hardware of its own, so a phone is checked by hand, see docs/SYNC_DESIGN.md.
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:-}" in emulator-*) ;; *) echo "Only for emulators"; exit 1;; esac
adb=("${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb" -s "$1")
./gradlew -q -Pbench :androidApp:assembleDebug :androidApp:assembleDebugAndroidTest
"${adb[@]}" install -r -t androidApp/build/outputs/apk/debug/androidApp-debug.apk > /dev/null
"${adb[@]}" install -r -t androidApp/build/outputs/apk/androidTest/debug/androidApp-debug-androidTest.apk > /dev/null
result=$("${adb[@]}" shell am instrument -w -e check keys com.ifyou.axonory.test/com.ifyou.axonory.Benchmark)
echo "$result"
grep -q "Keys OK" <<< "$result"
