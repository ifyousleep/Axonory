#!/bin/bash
set -eu
cd "$(dirname "$0")"
for role in app helper; do
    for build in 1 2; do
        file="$1/$role$build"
        clang -Wall -Werror -fobjc-arc -framework Foundation -framework Security \
            -DAXONORY_SYNTHETIC_LAB=1 -DAPP=$([[ $role == app ]] && echo 1 || echo 0) -DBUILD=$build peer.m -o "$file"
        codesign --force --options runtime --sign - -i dev.axonory.lab.$role "$file"
        codesign -dvvv "$file" 2>&1 | grep -E '^(Identifier=|CodeDirectory |CDHash=|Signature=|TeamIdentifier=)'
        codesign -d -r- "$file"
    done
done
