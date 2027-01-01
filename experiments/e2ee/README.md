# E2EE experiment

> **Status (2027-01-01):** historical. [ADR 0009](../../docs/adr/0009-simplified-sync-encryption.md) supersedes the device-revocation scheme of this experiment for the MVP. The text below is kept for reference and is not rewritten.

An executable check of [SYNC_E2EE_PROPOSAL](../../docs/SYNC_E2EE_PROPOSAL.md), which stays **Proposed**. Nothing here is part of the app. The root build does not include this directory, no module depends on it, and its keys and notes are synthetic.

- [REPORT.md](REPORT.md): the candidate, how the defects were fixed, what ran, what a phone and a Mac still have to show.
- [FORMAT.md](FORMAT.md): the exact algorithms and bytes.

## Run

Needs JDK 21, network for the first run, and either Swift 6.2 or Docker on Linux.

```sh
./run.sh                                    # vectors, Swift side, all tests, about two minutes after the first build
../../gradlew -p . jvmTest --tests '*RemovalTest'   # one class, after ./run.sh
```

Every test prints `RAN …` with what it did and by which library. The Swift program and the vectors are required. If they are missing, the tests fail and are not skipped.

On a Mac the same command builds the bridge against **CryptoKit** instead of Swift Crypto, and the lines say `cryptokit`. See [the Apple Silicon run](APPLE_SILICON.md) for native results and Keychain limits.

## What is where

| Path | Content |
| --- | --- |
| `src/jvmMain` | Port `Crypto` with one library call for each function, `TinkCrypto`, `SwiftCrypto`, the envelope, the chain of recovery records (`Chain`), the statements of devices (`History`), a device, pairing, removal and recovery (`Vault`), and a hostile storage |
| `src/jvmTest` | Vectors, interoperability, damage, scenarios |
| `swift` | A small program that offers Swift Crypto or CryptoKit over a pipe |
| `fixtures` | Envelopes written once by each library and known answers. `-Precord` writes them again |

The storage implements the real `SyncTransport`. Its source is compiled from `core/application` in place and is not changed.

## What is pinned

| What | Version | Where |
| --- | --- | --- |
| tink-android | 1.24.0 | `gradle.lockfile`, checksums in `gradle/verification-metadata.xml` |
| conscrypt-openjdk-uber | 2.10.0 | The same, tests only |
| swift-crypto | 5.4.0, `df01f95` | `swift/Package.resolved` |
| Swift | 6.2.4 as an image digest | `build-bridge.sh` |
| Vectors of CFRG and Wycheproof | `b1f7cb0`, `cb2308f` | `fetch-vectors.sh`, `vectors.sha256` |
