# Report — executable E2EE prototype

2026-12-30, against `main` at `4602113`. The [proposal](../../docs/SYNC_E2EE_PROPOSAL.md) stays **Proposed**. This report decides nothing. It says what was run on synthetic data, what broke, and what a reviewer has to decide.

## 1. Result

- The transport, the key slots, the control chain, pairing, revocation and recovery work as an executable model over the real `SyncTransport` port, with members on two independent libraries.
- **Suite 1 of the proposal cannot be built from ready libraries.** CryptoKit and Swift Crypto have no XAES-256-GCM, and libsodium has neither that nor HPKE. The proposal wanted a small derivation of its own on macOS. This experiment did not write one.
- The parts that both Tink and Swift Crypto offer are enough: HPKE, Ed25519, HKDF-SHA256. Section 6 suggests a suite with nothing else.
- Running the rules showed **four defects in the proposal** and two rules that are missing (section 4). One lets a revoked thief stop its owner's devices. Another lets a rolled back storage give a revoked device the new key after a recovery.
- **CryptoKit, Apple Silicon, Android, Conscrypt, Keystore and Keychain were not touched.** Everything ran on Linux x86-64.

## 2. Libraries

| | Tink | CryptoKit | Swift Crypto | libsodium |
| --- | --- | --- | --- | --- |
| Role | Android candidate | macOS candidate | Stand-in for CryptoKit on Linux | Candidate for both |
| Version looked at | 1.24.0 (2026-10) | Part of the system | 5.4.0 (2026-12) | 1.0.23 (2026-12), 1.0.20 in lazysodium |
| HPKE X25519, HKDF-SHA256, AES-256-GCM | Yes, `info` only, no associated data | Yes from macOS 14, not run | Yes | **No.** X25519 sealed box without a context |
| Object AEAD with a long nonce | XAES-256-GCM, XChaCha20-Poly1305 | **None** | **None** | XChaCha20-Poly1305 |
| AES-256-GCM, 96-bit nonce | Yes | Yes | Yes | Only with hardware AES |
| Ed25519, HKDF-SHA256, SHA-256 | Yes, HKDF only in `subtle` | Yes | Yes | Yes. lazysodium has no HKDF call |
| X-Wing for a later suite | With a recent Conscrypt | From macOS 26 | Yes | Key encapsulation since 1.0.22, no HPKE |
| License | Apache-2.0 | Apple SDK | Apache-2.0 | ISC. lazysodium MPL-2.0, JNA Apache-2.0 or LGPL-2.1+ |
| Platforms | Android API 24 and later, JVM | macOS 14 for HPKE | Linux, Android, Windows. On Darwin it passes calls to CryptoKit | Android API 21 (lazysodium), macOS through [swift-sodium](https://github.com/jedisct1/swift-sodium) or C interop |
| Size | jar 3.5 MB. After R8 for the calls used here 454 KB dex, about 200 KB compressed | None | Not shipped | Android arm64: 333 KB `libsodium.so`, 177 KB JNA library, 316 KB of class jars before R8. macOS: 2.5 MB static archive for three architectures before linking |
| Integration | One dependency and an adapter of about 100 lines | A Swift adapter behind the Kotlin port | — | A native library and a wrapper on Android, an XCFramework or C interop on macOS |

How this was found: the HPKE and AEAD sources of Tink 1.24.0, Swift Crypto 5.4.0 and libsodium 1.0.23 at their tags, the published artifacts, and the vectors below. The R8 figure comes from R8 of build-tools 36.0.0 with `--min-api 26`, keeping only `TinkCrypto`. It contains the parts of the Kotlin library that it uses, and is an estimate and not a measurement of the app. macOS availability comes from [Apple's HPKE page](https://developer.apple.com/documentation/cryptokit/hpke). Apple's documentation shows no XAES, and [the specification](https://github.com/C2SP/C2SP/blob/main/XAES-256-GCM.md) names no Apple implementation.

Other points:

- **Tink** needs `InsecureSecretKeyAccess` to read and write raw keys, and the package `subtle` for HKDF and for a public key from a private one. Both are public, but Tink advises against relying on them. The reviewer should look at this adapter.
- **lazysodium** had its last release in May 2025 and brings libsodium 1.0.20. The change log of libsodium 1.0.21 names a security fix in `crypto_core_ed25519_is_valid_point()`, which this scheme does not call. Its libraries for 64-bit ABIs are aligned to 16 KB.
- **Tink Obj-C** is minimally maintained by its own README. [Kotlin Multiplatform libsodium](https://github.com/ionspin/kotlin-multiplatform-libsodium) calls itself experimental.
- libsodium 1.0.12 and 1.0.13 had [an external review](https://www.privateinternetaccess.com/blog/libsodium-audit-results/). A public one for Tink was not found.

### Two libraries or one

| | Tink and CryptoKit | libsodium on both |
| --- | --- | --- |
| Own composition | HPKE is one published construction for slots and, with suite `0xE1`, for objects | Sealed boxes take no context. Name, vault and incarnation would have to go inside and be compared by us, or we build a KEM and KDF around `crypto_kx` |
| Shipped code | Android only | Both platforms, with a native wrapper to update |
| Differences between platforms | Possible. Every one is a bug in the field | None in the primitives |
| Way to post-quantum | The KEM changes, HPKE stays | X-Wing exists, the rest is ours |

## 3. What ran

Command `./run.sh`: 66 tests, all passed. **S** is Swift Crypto on BoringSSL, **T** is tink-android on a desktop JVM with the JDK's AES, **N** is libsodium 1.0.20.

### Vectors

| Source | Result |
| --- | --- |
| CFRG HPKE `0x0020`, `0x0001`, `0x0002`, base mode | S opened all 257 messages. T derived the public key only: its API takes no associated data and these vectors need it |
| Wycheproof HPKE X25519, receiver | S 74 as expected, 9 leave the answer open. T the single one that fits its API, with AES-128-GCM |
| Wycheproof HPKE X25519, sender with bad public keys | S and T refuse all 17 |
| Wycheproof HPKE sequences | S 552 steps, refusals included |
| Wycheproof Ed25519 | S, T and N 181 as expected. 29 leave the answer open: **N refuses the 8 public keys of small order, S and T accept them** |
| Wycheproof X25519 | S and T 518, no difference |
| Wycheproof AES-256-GCM, 96-bit nonce | S and T 66 |
| Wycheproof HKDF-SHA256 | S and T 83 |
| Wycheproof XChaCha20-Poly1305 | T and N 306 |
| C2SP XAES-256-GCM | T opened both vectors. No second library, accumulated vectors not run |

So Tink's HPKE with AES-256-GCM is checked against S, which passed the published vectors, and not against published vectors directly.

### Envelope, each way between S and T

Exact bytes up to 4 MiB with BOM and CRLF. 76,992 damaged copies refused: one flipped bit in every byte and a cut at every length, for both suites and forms, written by one library and read by the other. Refused as well: another object, vault, incarnation, epoch or key, slots of another record, a foreign signature inside correct encryption, another suite or form, nonzero padding, wrong lengths. 200,000 random bodies went through the parser. Eight fixtures are stored for a later run on a Mac and a phone.

### Scenarios

Each ran four times: suites `0xE1` and `0xE2`, each with T, S, T and with S, T, S as first, second, and third or recovering device.

| Scenario | Result |
| --- | --- |
| Genesis, three devices, everyone reads everyone | Passed |
| Pairing with the code on either device | Passed |
| Photographed code, foreign vault, late or reused code, second request, welcome removed, damaged or replaced, admission withheld | No access. The foreign device or vault shows another check code |
| Revocation | New record and new note stay closed to the revoked device. Old notes stay readable to it |
| Late change of a revoked device | Quarantined, the vault goes on |
| Four epochs missed | Caught up from the newest slot alone |
| Two rotations at once | All freeze, a recover record settles it |
| Eight forged or invalid control records | Ignored. A valid one made the same way is accepted |
| Genesis and slots by the operator, replaced slots | Opened and not trusted, or refused |
| Revocation stopped before and after each of its durable steps and requests, 18 stops, and 19 with a lost reply | Old or new epoch for everyone, never a mix, never a second envelope |
| The same with another record arriving in between | Dropped before sending, taken up, or a visible fork if it had begun |
| Dropped upload, truncated record, interrupted recovery | The same bytes again after a restart, refused, one record |
| Reordered and repeated delivery | Same state |
| Every single object withheld from a device that knew it | Noticed each time |
| Gap in changes or control records, swapped objects, two statements with one number, old image of a device, junk | Stopped with a reason, nothing shown |
| Recovery from the secret alone, wrong secret, thief who revoked the owner | Passed |

Twelve checks of the model were removed one at a time to see whether a test notices. Each time at least one did. Two of them survived at first, which led to the tests for changes and control records signed by somebody else.

### Limits, shown by tests that expect them

- A cold recovery accepts a consistent old state. Nothing indicates the cut.
- A withheld tail looks like silence until another device names it. Two views that are kept apart stay unnoticed.
- A change that was prepared before its writer learned of a revocation is readable to the revoked device.
- Whoever can write to the storage can stop publication with junk.

### Not run

Attachments, parent changes and merging, paging and checkpoints of a feed, ORIGINAL and FORK, incarnation change, history compaction, the quota of section 3, the printed form of the recovery secret, a real QR code, secure storage of keys, time and battery on a phone, a real provider.

## 4. What the proposal has to change

**Defects**

1. **A revoked thief can lock out the device that revoked it.** Section 5 puts a late sibling from a revoked device in quarantine. If that sibling revokes the victim, it has no slot for the victim, who therefore cannot read who made it. The victim sees an epoch without a slot and must wait. Test `aRevokedDeviceCanStillLockOutItsRevoker`. Only recovery ends this. Possible answers are a part of the record that former members can still read, or accepting this denial of service in writing. The first tells a thief that it was removed.
2. **Recovery on an old state revives a revoked device.** The storage hides a revocation, the recovering user keeps the devices on the screen, and the new record gives the thief a slot. Test `anOldStateIsAcceptedAndRevivesARevokedDevice`. If recovery keeps no other device and all pair again, the thief gets nothing (`recoveryThatKeepsNobodyRevivesNobody`). The notes can still be old.
3. **Digests over the envelope let a member frame another one.** The signature does not cover the ciphertext. Any holder of the epoch key can encrypt a signed statement again: same name, valid signature, other digest. By section 7 that is equivocation of an innocent device. The model digests the signed content instead.
4. **"The body is parsed only after the signature" cannot be followed.** The body names the writer whose key is needed. The model puts author and control record in front. On the way back to genesis keys are read from records that cannot be verified yet, so that parser must take hostile input.

**Rules that are missing**

5. **The result depends on what a device saw first.** With a late sibling that everyone can read, the device that knew of the revocation goes on and the others freeze. Two recoveries that do not know each other cannot read each other's record. The text does not say how these views come together again.
6. **Honest work on an overruled branch.** After a recovery the model quarantines these changes and stops a device whose accepted records were overruled (`OVERRULED`). What the user can do then is not defined.

**To write down**

- The check code has 80 bits. That is enough only because one side's value comes from the QR code. If both values came through the storage, an attacker could choose both and needed about 2⁴⁰ steps for a match. An implementation must never take from the channel what the code contains.
- Signatures need not be equal for equal input. Nothing here compares them.
- Admission should refuse public keys of small order, on which libraries differ. The model does not check this.
- A device that revokes itself would know the new key. The model refuses it.

## 5. Blockers

| Blocker | Who or what can clear it |
| --- | --- |
| Composition of envelope, chain, pairing and recovery is ours | Independent cryptographic review |
| Items 1, 2, 5 and 6 above | Owner and reviewer. The model shows the effects and does not choose |
| Suite: `0xE1`, `0xE2` or a different one | Reviewer |
| History grows and is verified in full. No compaction that keeps rollback detection | Design, question 4 of the proposal |
| CryptoKit: custom HPKE suite with X25519 and AES-256-GCM, all vectors, the fixtures | Apple Silicon with macOS 14. `./run.sh` is written for it and has not been run there |
| Tink with Conscrypt, SDK 26 and 37, R8, time for a first sync | A real phone |
| Keystore wrapping, data protection keychain, signing identity | A real phone, a signed build |

## 6. Suggestion for a first version

Not a decision. The simplest compatible set that needs no cryptographic construction outside a published one for encryption:

- **Libraries:** Tink on Android, CryptoKit on macOS, behind the port in `Crypto.kt`.
- **One suite, `0xE1` here:** HPKE (X25519, HKDF-SHA256, AES-256-GCM) for slots *and* objects, Ed25519, HKDF-SHA256. An object is one HPKE message to a key pair derived from the epoch secret. [Keybase](https://github.com/keybase/client/blob/master/go/libkb/per_user_key.go) also derives a shared key pair from a seed that all devices of a person hold.
- **Rules:** a recovery keeps no other device. The digest covers the signed content. A fork, a lockout or a gap stops publication, and local work goes on.

| Gain | Price |
| --- | --- |
| No own AES calls on macOS, no second AEAD | One X25519 key generation and agreement for each object. Not measured on a phone |
| Each message has a fresh key, so the nonce limit and the durable quota of 2³² disappear | 32 bytes more than AES-GCM with a nonce, lost in the padding |
| Both libraries have it and read each other's envelopes here | Tink's part has no published vector for exactly this suite without associated data |
| A later suite replaces one KEM | Content rests on X25519 too, and not only the slots. Someone who stores everything could already attack the slots, but the reviewer should confirm that nothing is lost |
| | HPKE base mode names no sender. The signature inside remains necessary |

Alternatives:

- **`0xE2`, HKDF-SHA256 with a random salt and AES-256-GCM.** Runs on both as well. Content stays purely symmetric. The combination is common, but as a format it is ours.
- **libsodium on both.** Same primitives everywhere. No HPKE, so the slots need a construction of ours, plus a native library and wrapper on Android. Take it if CryptoKit fails the vectors.
- **XAES-256-GCM.** The best documented symmetric choice. Wait until Apple offers it, or accept and review own code.

**Next:** run `./run.sh` on Apple Silicon and the fixtures on a phone, give this and the proposal to a reviewer, then change the proposal. An ADR comes after that.
