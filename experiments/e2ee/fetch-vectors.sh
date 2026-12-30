#!/bin/bash
# Published vectors, unchanged, from fixed commits. vectors.sha256 decides whether they are the right ones.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build/vectors
raw=https://raw.githubusercontent.com
wycheproof=$raw/C2SP/wycheproof/cb2308fa39a7451e03405ef4796d62dc9924d82d/testvectors_v1
hpke=$raw/cfrg/draft-irtf-cfrg-hpke/b1f7cb0cdeab6906c61b3d6574e8bdfdbe1cd3fb
get() { [[ -s "build/vectors/$1" ]] || curl -fsSL --retry 3 -o "build/vectors/$1" "$2"; }
get cfrg-hpke.json "$hpke/test-vectors.json"
for name in aes_gcm ed25519 hkdf_sha256 hpke_x25519_decrypt hpke_x25519_encap hpke_x25519_sequence x25519 xchacha20_poly1305; do
    get "$name.json" "$wycheproof/${name}_test.json"
done
if command -v sha256sum > /dev/null; then sum=(sha256sum); else sum=(shasum -a 256); fi
(cd build/vectors && "${sum[@]}" -c ../../vectors.sha256)
