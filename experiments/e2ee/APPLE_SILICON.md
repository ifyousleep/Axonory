# Candidate 2 on Apple Silicon

2026-12-31 · [PR 40](https://github.com/ifyousleep/Axonory/pull/40) · base `10932a20eccdb45205d90acb15f8d991d2cd7dd1`

**The system CryptoKit implementation interoperated with Tink on this Mac. The signed
Data Protection Keychain requirement remains open.** This is a feasibility check of
[FORMAT.md](FORMAT.md). The [original report](REPORT.md#5-before-the-scheme-can-be-approved)
still applies, including the need for independent review.

## Reproduce

Run from `experiments/e2ee` in a macOS user session. All material is synthetic.
No app, Drive, vault, signing identity or provisioning profile is needed. The first
build downloads dependencies and the seven pinned vector files.

```sh
set -eu
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
unset E2EE_BRIDGE
uname -m
sw_vers
xcodebuild -version
xcrun swift --version
"$JAVA_HOME/bin/java" -version
mkdir -p build
./run.sh > build/native.log 2>&1
grep -E 'BUILD SUCCESSFUL|RAN .*cryptokit|RAN .*stopped' build/native.log
file build/swift/release/bridge
otool -L build/swift/release/bridge | grep CryptoKit
xcrun swiftc -module-cache-path build/modules KeychainProbe.swift -o build/probe
codesign -dv build/probe
build/probe
```

The second Gradle invocation replaces the first XML reports. To count the full suite
again, run `../../gradlew -p . jvmTest --offline --console=plain` and sum the
`testsuite` attributes in `build/test-results/jvmTest/TEST-*.xml`.

Host was arm64, macOS 27.3 (26C62), Xcode 27.3 (27C47), Apple Swift 6.4.4,
Android Studio JBR 25.0.3 (the experiment README suggests JDK 21).
The release bridge was Mach-O arm64 linked to the system CryptoKit framework,
reported `cryptokit` and used the locked Swift Crypto 5.4.0 package.
All seven SHA-256 checks passed.

## Measurements

Both runs succeeded with tink-android 1.24.0 on the desktop JVM. The full run
had 69 tests, the repeat with Conscrypt 2.10.0 had 20 (Vector, Interop, Envelope).
JUnit reported zero errors, failures or skips in each. The repeat exercises the
provider configuration. Some vectors call Tink internals directly in both runs.

| Check | Observed in both configurations |
| --- | --- |
| CFRG HPKE base, 0020 / 0001 / 0002 | 257 messages opened by each library. Tink's internal context handles the vector AAD. |
| Public HPKE API | Eight sizes each way, 0 to 70,000 bytes. Changed info, wrong key and modified ciphertext refused. |
| Wycheproof HPKE | Receiver 19 valid, 55 invalid, 9 acceptable. Sender refused all 17 invalid keys. No disagreement on acceptable cases. |
| Ed25519 | 117 valid, 64 invalid, 29 acceptable. All verdicts agreed. Each verified the other's signatures. Signing twice gave different bytes on CryptoKit and identical bytes on Tink. |
| X25519 and HKDF-SHA256 | 518 X25519 cases agreed. 83 valid HKDF vectors passed. Three overlength requests excluded by the existing test. |
| Format | Both read all four checked-in envelopes and reproduced 19 answers. Fresh envelopes preserved exact bytes including BOM/CRLF and a 4 MiB payload. This exercises the HKDF-derived X25519 key. 34,224 damaged envelopes refused. |

**Two test findings.** The original Ed25519 test only logged differences on
acceptable cases. This PR makes disagreement fail the test and leaves the vector
files unchanged. The previously reported HPKE sequence discrepancy reproduced
at 12 of 552 steps after refusals. CryptoKit matched the expected sequence.
Zero of these steps used the candidate suite. The format uses one message per
context, so the sequence result cannot establish behaviour on reuse of that suite.

The full run also exercised both model fleets. Removal resumed at 12 interruption
points, 13 with a lost reply and 12 with a hidden record. Change interrupted while
the epoch advanced gave six each of nothing pending, dropped and LEFT_OUT per
fleet. The repeated creation and recovery tests passed. These use simulated disk
and transport failures in the JVM.

## Keychain and process loss

The linker signed the probe ad hoc, without a Team ID. A generic password add
with a random service, Data Protection enabled, synchronization disabled and
`WhenUnlockedThisDeviceOnly` returned `-34018` (missing entitlement).
The probe requires this refusal. A sandboxed attempt returned `-25291`
(unavailable), which does not demonstrate the entitlement check.

For the positive path the probe explicitly creates a **temporary file keychain**
with a random password, UI disabled and a separate process per step. The deprecated
file APIs permit selecting just that keychain. The test stores one 64-byte item
with fresh Ed25519 and X25519 private representations. Only a digest is written
alongside the keychain. Two complete runs gave the same results.

| Operation | Observation |
| --- | --- |
| Initial lookup, add, SIGKILL, retry with fresh bytes | Absent, add succeeded, duplicate refused (-25299). |
| Reopen and read, SIGKILL | Digest matched. Both keys imported and signing/verification succeeded. |
| Lock and request data without UI | No bytes, -25293 (authentication failed). The initial probe expected only -25308 (interaction disallowed). It now accepts either specific denial. |
| Reopen, unlock and read, SIGKILL | Original digest and key checks passed again. |
| Delete, SIGKILL, reopen | Item absent (-25300). Parent deleted the test keychain and temporary directory. |

The child terminates **after** a successful call, before reporting success.
This tests lost acknowledgements and process restart. It does not cover killing
securityd, a kill inside a call, reboot, a crash of the cleanup parent, or a
transaction with an application database.

A provisioned build with the intended access group is still needed for positive
Data Protection tests, including restart and absence on another Mac. No fallback
to file storage is proposed. App refusal to sync was not exercised. macOS 14,
Kotlin/Native integration, physical Android devices, Keystore and real Drive
remain untested here.
