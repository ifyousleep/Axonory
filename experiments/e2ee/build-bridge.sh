#!/bin/bash
# Builds the Swift side. With a Swift toolchain on the host it is used directly, otherwise a pinned container on Linux.
set -euo pipefail
cd "$(dirname "$0")"
image=swift:6.2-noble@sha256:0c3cb5ee1d26d362bed002529027e9eda5389bd67319a2bb0734ede78be6e122
mkdir -p build
if command -v swift > /dev/null; then
    swift build -c release --package-path swift --scratch-path build/swift --force-resolved-versions
else
    options=(--rm --network host -u "$(id -u):$(id -g)" -e HOME=/tmp -v "$PWD:$PWD" -w "$PWD" -e HTTPS_PROXY)
    if [[ -n "${GIT_SSL_CAINFO:-}" ]]; then options+=(-e GIT_SSL_CAINFO -v "$GIT_SSL_CAINFO:$GIT_SSL_CAINFO:ro"); fi
    docker run "${options[@]}" "$image" \
        swift build -c release --static-swift-stdlib --package-path swift --scratch-path build/swift ${RESOLVE:---force-resolved-versions}
fi
echo backend | build/swift/release/bridge
