#!/bin/bash
# One synthetic store seen by both libraries: Tink creates it, CryptoKit reads and answers, Tink reads the answer.
# Everything is made anew on each run and deleted at its end. Needs ./macosApp/build.sh test first.
set -euo pipefail
cd "$(dirname "$0")/.."
mac=macosApp/build/ExchangeTest
if [[ ! -x "$mac" ]]; then echo "Run ./macosApp/build.sh test first" >&2; exit 1; fi
folder=$(mktemp -d "${TMPDIR:-/tmp}/axonory-exchange.XXXXXX")
trap 'rm -rf "$folder"' EXIT
android() {
    ./gradlew -q "-PsyncExchange=$folder" :androidApp:testDebugUnitTest --rerun --tests '*SyncCryptoTest.exchangesWithTheMac'
}
android
"$mac" "$folder"
test -s "$folder/macos.txt"
android
echo "Tink and CryptoKit opened each other's objects"
