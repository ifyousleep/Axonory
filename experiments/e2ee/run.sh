#!/bin/bash
# Everything from nothing: vectors, the Swift side, then all tests. Network is needed once.
# The second run repeats what touches the library with Conscrypt, from which Tink takes X25519, Ed25519 and AES on Android.
set -euo pipefail
cd "$(dirname "$0")"
./fetch-vectors.sh
./build-bridge.sh
../../gradlew -p . jvmTest --console=plain "$@"
../../gradlew -p . jvmTest --console=plain -Pconscrypt --tests '*VectorTest' --tests '*InteropTest' --tests '*EnvelopeTest'
