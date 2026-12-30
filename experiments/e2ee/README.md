# E2EE experiment

An executable check of [SYNC_E2EE_PROPOSAL](../../docs/SYNC_E2EE_PROPOSAL.md), which stays **Proposed**. Nothing here is part of the app. The root build does not include this directory, no module depends on it, and its keys and notes are synthetic.

- [REPORT.md](REPORT.md): what ran, what it showed, what is open, and a suggestion for the first version.
- [FORMAT.md](FORMAT.md): the exact bytes.

## Run

Needs JDK 21, network for the first run, and either Swift 6.2 or Docker on Linux.

```sh
./run.sh                                    # vectors, Swift side, all tests, about two minutes
../../gradlew -p . jvmTest --tests '*ControlTest'   # one class, after ./run.sh
```

Every test prints `RAN …` with what it did and by which library. The Swift program and the vectors are required. If they are missing, the tests fail and are not skipped.

On a Mac the same command builds the bridge against **CryptoKit** instead of Swift Crypto, and the lines say `cryptokit`. This has not been done yet.

## What is where

| Path | Content |
| --- | --- |
| `src/jvmMain` | Port `Crypto` with one library call for each function, `TinkCrypto`, `SwiftCrypto`, the envelope, the control chain, a device, pairing, recovery and a hostile storage |
| `src/jvmTest` | Vectors, interoperability, damage, scenarios |
| `swift` | A small program that offers Swift Crypto or CryptoKit over a pipe |
| `fixtures` | Envelopes written once by each library, `-Precord` writes them again |

The storage implements the real `SyncTransport`. Its source is compiled from `core/application` in place and is not changed.

## What is pinned

| What | Version | Where |
| --- | --- | --- |
| tink-android | 1.24.0 | `gradle.lockfile`, checksums in `gradle/verification-metadata.xml` |
| lazysodium-java with libsodium 1.0.20, JNA | 5.2.0, 5.17.0 | The same, tests only |
| swift-crypto | 5.4.0, `df01f95` | `swift/Package.resolved` |
| Swift | 6.2.4 as an image digest | `build-bridge.sh` |
| Vectors of CFRG and Wycheproof | `b1f7cb0`, `cb2308f` | `fetch-vectors.sh`, `vectors.sha256` |
| Vectors of C2SP for XAES-256-GCM | `0364964` | `VectorTest.kt` |
