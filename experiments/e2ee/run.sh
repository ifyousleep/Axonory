#!/bin/bash
# Everything from nothing: vectors, the Swift side, then all tests. Network is needed once.
set -euo pipefail
cd "$(dirname "$0")"
./fetch-vectors.sh
./build-bridge.sh
../../gradlew -p . jvmTest --console=plain "$@"
