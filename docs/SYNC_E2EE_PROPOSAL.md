# Proposal — End-to-end encryption for sync

**Status: Proposed** (2026-12-30, against `main` at `b5d1018`). This is not an accepted decision and has no ADR number. Nothing here is implemented. No format, dependency, backup or UI changes with it. It answers the E2EE item of "Remaining work before release" in [SYNC_DESIGN](SYNC_DESIGN.md) and needs an independent cryptographic review before it can become an ADR.

## 1. Summary

- Every object is encrypted and signed on the device before it reaches [`SyncTransport`](../core/application/src/commonMain/kotlin/com/ifyou/axonory/sync/SyncTransport.kt). The transport keeps moving opaque bytes. No provider can read, forge or rename an object without detection.
- Each device has its own signing and encryption keys. A random **epoch key** encrypts the content. It is handed to each device and to a recovery key with HPKE (RFC 9180).
- A signed chain of **control records** says which devices belong to the vault. Google, or any other account, has no say in it.
- A second device joins through a QR code with a one-time 256-bit secret, and the user compares an 80-bit code on both screens.
- A **recovery key** (256 random bits, kept offline) restores access and overrules a stolen device.
- Recommended libraries: **CryptoKit** on macOS and **Google Tink** on Android, both behind one small port. The fallback is libsodium on both.

Markdown and YAML in the vault remain the source of truth. Encrypted objects are a replica. They can be thrown away and published again from any device that has the files.

## 2. What it protects against

| Adversary | Protected | Not protected |
| --- | --- | --- |
| Storage operator, or anyone in the Google account | Content, paths, note IDs, kinds, times and device names are unreadable. Changed, swapped, renamed or invented objects are refused | Deleting or withholding everything. Seeing sizes, counts, times and network addresses |
| Operator who replays or rolls back | Detected by a device that has already seen newer state (section 7) | A fresh device recovered with the recovery key alone cannot prove that it sees the newest state |
| Thief with a locked phone | Keys are wrapped by hardware-backed storage where the device has it | Weakness of the device or its lock |
| Thief with an unlocked phone, malware in the app's process | After revocation: writes made under the new epoch | Everything that the device could read until then. No scheme takes back a copy |
| Someone with the recovery key **and** the storage account | — | Everything, future epochs included. The recovery key is as sensitive as the vault |

Out of scope: encryption of the vault on disk (a visible folder stays readable to other programs), sharing with other people, and hiding that Axonory is used.

A [2024 study](https://eprint.iacr.org/2024/1616) of five products broke several in exactly this model. Two of them did not authenticate key material, so a malicious server could substitute its own key. Therefore this proposal treats every key that arrives through storage as hostile until a signature chain or the user has confirmed it.

## 3. Choice of protocol and libraries

### Protocols

| Candidate | Fits | Why it is or is not chosen |
| --- | --- | --- |
| **HPKE (RFC 9180), Ed25519 (RFC 8032), AES-256-GCM, HKDF-SHA256** | Yes, **recommended** | Published standards with public test vectors on both platforms. HPKE gives no sender authentication in base mode, no replay protection, no length hiding and no forward secrecy against a compromised recipient ([sections 9.1 and 9.7](https://github.com/cfrg/draft-irtf-cfrg-hpke/blob/master/draft-irtf-cfrg-hpke.md)). Signatures, chains and padding below cover the first three. The last is accepted |
| MLS (RFC 9420) | No | A group must agree on one Commit per epoch, and most services order them ([architecture, delivery service](https://github.com/mlswg/mls-architecture/blob/main/draft-ietf-mls-architecture.md)). Drive has no order and no conditional write. Its forward secrecy relies on deleting old keys, while a new device here has to read old history. Reconsider for sharing between people |
| Signal (Double Ratchet, Sesame) | No | Made for messages in transit. A long-lived replica must stay readable, which gives up what the ratchet is for |
| [age](https://github.com/C2SP/C2SP/blob/main/age.md) | Partly | A good file format with a Kotlin library ([kage](https://github.com/android-password-store/kage)). It does not say who wrote a file, so signatures, membership and replay would still be ours. Good model for recipients |
| [Syncthing untrusted devices](https://github.com/syncthing/docs/blob/main/specs/untrusted.rst) | Partly | One shared password, no revocation, and still marked beta by its authors |
| PAKE: SPAKE2 (RFC 9382), [CPace](https://datatracker.ietf.org/doc/draft-irtf-cfrg-cpace/) | Not now | Needed only for short typed codes. A QR code carries a full-strength secret. CPace was still a draft when checked |
| Noise | No | Needs a live exchange. [noise-java](https://github.com/rweather/noise-java) calls itself a reference implementation |

Two patterns are borrowed. [Keybase](https://book.keybase.io/docs/teams/puk) makes a new per-user key at every revocation and keeps [the previous generation encrypted under the new one](https://github.com/keybase/client/blob/master/go/libkb/per_user_key.go). [Matrix](https://github.com/matrix-org/matrix-spec/blob/main/content/client-server-api/modules/end_to_end_encryption.md) verifies both sides with one scan of a QR code that holds keys and a random secret.

### Libraries

| Library | Android (min SDK 26) | macOS (14, arm64) | Assessment |
| --- | --- | --- | --- |
| **[CryptoKit](https://developer.apple.com/documentation/cryptokit/hpke)** | — | [HPKE since 14.0](https://developer.apple.com/documentation/cryptokit/hpke), our minimum | **Recommended.** Part of the system, nothing to ship. Swift only, so it needs an adapter |
| **[Tink](https://github.com/tink-crypto/tink-java) 1.24.0** | [Fully supported from API 24](https://developers.google.com/tink/setup/java) | [Tink Obj-C is minimally maintained](https://github.com/tink-crypto/tink-objc), not usable | **Recommended for Android.** HPKE, Ed25519 and AES-GCM with a raw output variant (`NO_PREFIX`). Also runs on the JVM, so common tests can use it |
| [libsodium](https://github.com/jedisct1/libsodium/blob/master/ChangeLog) | Through [lazysodium](https://github.com/terl/lazysodium-android) (JNA) or our own JNI | C interop from Kotlin/Native | **Fallback.** One implementation everywhere, [audited](https://github.com/jedisct1/libsodium-doc/blob/master/README.md), large random nonces. Costs a native binary and a wrapper to maintain. Has X25519 [sealed boxes](https://github.com/jedisct1/libsodium-doc/blob/master/public-key_cryptography/sealed_boxes.md), not HPKE |
| [Kotlin Multiplatform libsodium](https://github.com/ionspin/kotlin-multiplatform-libsodium) | Yes | Yes | Its README says experimental and not for production before a review |
| [cryptography-kotlin](https://github.com/whyoleg/cryptography-kotlin) 0.6.0 | Yes | Yes | Wraps the platforms well, but lists no HPKE. We would have to assemble it |
| [`android.crypto.hpke`](https://developer.android.com/reference/android/crypto/hpke/Hpke) | API 37 only | — | Too new |
| [OpenMLS](https://github.com/openmls/openmls) | Built in its CI, not tested there | Tested | Rust toolchain, and MLS does not fit |

**Why two implementations and not one.** The format is then defined by standards and not by a library. macOS gets no dependency, Android gets one, and either can be replaced. The price is an interoperability burden, which section 11 makes a release gate. If the spike there fails, choose libsodium for both and write a new suite. Do not mix the two.

**A constraint found while checking.** Tink's HPKE API takes `info` and always seals with empty associated data ([`HpkeEncrypt`](https://github.com/tink-crypto/tink-java/blob/main/src/main/java/com/google/crypto/tink/hybrid/internal/HpkeEncrypt.java)), and it offers no PSK mode. CryptoKit offers both. So this design puts all context into `info`, leaves associated data empty and uses base mode only.

### Suite 1

One suite is fixed for the whole life of an incarnation. There is no negotiation and so no downgrade. An unknown suite is refused.

| Purpose | Algorithm |
| --- | --- |
| Objects | AES-256-GCM, random 96-bit nonce, 128-bit tag |
| Handing over keys | HPKE base mode, single shot: DHKEM(X25519, HKDF-SHA256), HKDF-SHA256, AES-256-GCM |
| Signatures | Ed25519 |
| Derivation, digests | HKDF-SHA256, SHA-256 |

[SP 800-38D](https://csrc.nist.gov/pubs/sp/800/38/d/final) allows at most 2³² encryptions per key with random nonces. We rotate at 2²⁰ objects, where the chance of a repeated nonce is about 2⁻⁵⁷. That limit is far lower on purpose, because [random nonces in GCM are criticized](https://eprint.iacr.org/2024/1111). AES-GCM does not commit to its key, so a key is always chosen by an authenticated epoch and never by trying several.

**Post-quantum.** Content is protected by symmetric keys. The key packages of section 5 are not: someone who stores them today could open them with a future quantum computer. Suite 2 would replace X25519 with X-Wing. CryptoKit has it [since macOS 26](https://developer.apple.com/documentation/cryptokit/xwingmlkem768x25519), and Tink has it where a recent enough Conscrypt is present. Neither covers our minimum versions yet (question 2).

## 4. Objects

### Envelope

```
"AXE1" | suite (1) | form (1) | epoch ID (16) | sealed bytes
```

- `form` 1 is an object under the epoch key: `nonce (12) | ciphertext | tag (16)`, which is what Tink and CryptoKit both produce.
- `form` 2 is a key package: `enc (32) | ciphertext | tag (16)` from HPKE.
- The **context** is a fixed label with the form, the header, vault alias, incarnation alias and object ID, each with its length. It is the associated data of form 1 and the `info` of form 2. An object under another name, in another vault or in another incarnation does not open.
- Provider and account are **not** in the context. The same bytes can be copied from Drive to a VPS. SYNC_DESIGN asks to authenticate the binding. This proposal reads that as vault and incarnation, and leaves provider and account to the local check of `SyncBinding`, which still separates checkpoints and receipts. The reviewer should confirm this reading.

Inside the encryption:

```
length (4) | body | Ed25519 signature (64) | zeros
```

The signature covers the context and the exact body bytes. It is inside, so the provider cannot see which device wrote something. The body is parsed only after the signature has been verified, so no canonical re-encoding is needed. Zeros fill the plaintext up to a [Padmé](https://petsymposium.org/popets/2019/popets-2019-0056.php) size, at least 4 KiB. Padmé adds at most 12%, about 3% at 4 MiB, so a 4 MiB file still fits the 5 MiB limit of the Drive adapter. Nonzero padding is refused. Nothing is compressed, because compressed size tells about content.

### Bodies

Every body names its kind, the writing device, that device's sequence number, the digest of its previous object, the digest of the control record it was written under, and the **frontier**: the last sequence number and digest that it has seen from every other device. Digests are SHA-256 over the whole envelope.

| Kind | Further contents |
| --- | --- |
| Change | Parent changes, note ID, `LIVE`, `TRASHED` or `PURGED`, path, revision, content hash, exact file bytes with BOM and line ends, references to blobs |
| Blob | Exact bytes of an attachment. Its reference has object ID, digest, size, row ID and path |
| Control | Genesis, admit, revoke, rotate, recover (section 5) |

- The publication ID of `SyncObject` is 128 random bits in base64url. It carries no note ID, hash or time. Equal attachments are not merged across notes, because equality would be visible.
- Blobs are uploaded before the change that refers to them.
- The hash of an attachment in `SBV3` is taken from its Base64 and may be stale ([ADR 0006](adr/0006-vault-backup.md), section 1). Sync computes its own SHA-256 over the bytes and never trusts that row.
- Attachments above 4 MiB stay out of version 1, as in the storage ports. Later they need a streaming format from the chosen library, not one of ours.

### Order of checks

1. Size, magic, suite and form. 2. For form 1 a known epoch. A key package is tried only with the device's own HPKE key. 3. Decryption with the context. 4. Length and padding. 5. The device exists under the named control record and its signature is right. 6. Sequence, previous digest and frontier. 7. Only then the body: limits, path rules, parents, blobs and their digests.

A missing dependency waits. Any other failure puts the object in quarantine, stops the checkpoint and is shown to the user. A failed object is never "skipped".

## 5. Keys

| Key | Made | Kept | Handed over |
| --- | --- | --- | --- |
| Device signing key (Ed25519) and device HPKE key (X25519) | On the device when it joins | On that device only | Never. Public halves are in the admit record |
| Epoch key, 256 bits | By the device that starts the epoch | On every active device | In a key package for each device and one for recovery |
| Recovery secret `R`, 256 bits | With the vault's first sync | On paper or in a password manager, never on a device afterwards | Never |

From an epoch key HKDF derives the object key and a separate 32-byte commitment. The signed control record holds the commitment, so all devices can tell that they were given the same key.

From `R` HKDF derives the recovery signing key, the recovery HPKE key and the two aliases of vault and incarnation. So `R` alone is enough to find the replica and to authenticate its genesis, with nothing else to write down. Devices keep only the public halves. The aliases say nothing about `R` or the vault's UUID.

### Device storage

- **Android:** an AES-256-GCM key in Android Keystore that cannot be exported wraps the sync keys. The wrapped file lies in `noBackupFilesDir`, like the current preferences. Keystore [has AES-GCM from API 23, but key agreement only from API 31](https://developer.android.com/reference/android/security/keystore/KeyProperties), so our X25519 and Ed25519 keys are software keys in its wrapping. Do not use Jetpack `security-crypto`: [all its APIs are deprecated](https://developer.android.com/privacy-and-security/cryptography).
- **macOS:** generic password items in the [data protection keychain](https://developer.apple.com/documentation/technotes/tn3137-on-mac-keychains), not synchronizable, with [`AfterFirstUnlockThisDeviceOnly`](https://developer.apple.com/documentation/security/ksecattraccessibleafterfirstunlockthisdeviceonly), which does not move to another device. The Secure Enclave [offers only P-256 among elliptic curves](https://developer.apple.com/documentation/cryptokit/secureenclave), so it cannot hold these keys.
- **Release blocker on macOS:** that keychain takes its access groups from entitlements authorized by a provisioning profile. `macosApp/build.sh` signs ad hoc, so such a build has no access. E2EE needs a real signing identity first. A build without it must leave sync off and must not fall back to a file.
- Do not bind the keys to biometrics: enrolling a finger can [invalidate a Keystore key for good](https://developer.android.com/reference/android/security/keystore/KeyPermanentlyInvalidatedException). Ask for device authentication before pairing, revocation and recovery instead.
- Keys never enter the vault, `SBV3`, `AXB1`, logs, crash reports or the clipboard. Managed memory on Android cannot be wiped reliably, so a compromised process is out of scope.

### Control chain

1. **Genesis** names suite, SBV3 vault UUID, recovery public keys, the first device and the first commitment. The recovery key signs it. `R` leaves the device after the user has confirmed the copy by typing or scanning it back.
2. Every later record names its one parent by digest. Any active device may **admit**, **revoke** or **rotate**.
3. A new epoch puts its control record under the *new* epoch key, together with the previous epoch key. One current key therefore opens the whole history, and a revoked device cannot read the new record. Each remaining device and the recovery key get a signed key package with the epoch key and the digest of that control record.
4. Storage cannot order two concurrent control records. Two valid children of one parent **freeze publication** on every device that sees them. Local work goes on. A sibling from a device whose revocation was already accepted is only quarantined.
5. A **recover** record, signed by the recovery key, overrules all device records that are not its ancestors. This settles a fork, and also a thief who has revoked the owner's Mac. Two conflicting recover records, or a lost `R`, need a new incarnation.

This is deliberately strict. With two or three devices of one person a fork is rare, and guessing a winner would decide about access.

## 6. Pairing, revocation and recovery

### Second device

Requirements: any pair of Android and macOS works, a Mac needs no camera, and Google is not trusted. The exchange runs through the same `SyncTransport` in a separate namespace with random aliases from the QR code. No local network or own server is needed.

1. One device shows a QR code, valid for five minutes and one attempt. It holds a version, the kind of provider, the two random aliases and a random 256-bit secret `s`. An existing device adds the digest of genesis. A new device adds its two public keys. OAuth tokens and vault keys are never in it.
2. The other device scans it. The parties exchange what the code did not contain, encrypted under a key derived from `s`: public keys signed by the new device, or genesis digest and real aliases signed by the existing one.
3. Both show a **check code**: the first 80 bits of SHA-256 over a label, the session, the genesis digest and the new public keys, as 16 base32 characters in groups of four. The user compares it and confirms on the existing device after device authentication.
4. The existing device publishes the admit record and a key package for the new HPKE key. It also sends its control head and frontier.
5. The new device checks the chain from the confirmed genesis to its own admission, asks the user to confirm the code, opens the package and requires at least that frontier in the inventory.

`s` proves who has seen the screen. The check code covers someone who photographed it. Matrix can use short codes because the parties first commit to their keys. Without that extra round a short code could be matched by trying keys, so ours is long enough that no commitment is needed. A second valid request in one session aborts it. `s` never protects vault keys: they are sealed only to the confirmed key. Two Macs without cameras can pass the same payload as text over a channel that the user trusts.

### Revocation

1. On any active device: choose the device, authenticate, confirm.
2. The revoke record names the last accepted sequence number and digest of the revoked device, and starts a new epoch in the same step.
3. Anything later from that device is quarantined, whatever epoch it claims. The user can look at it and take it over by hand, because an offline edit made before the theft may be among it.
4. The app then says plainly: remove Axonory's access in the Google account, and check whether other devices must sign in again. Cryptographic revocation does not stop a thief who still holds a grant from deleting objects.

A device that was offline may still write under the old epoch until it has pulled. Such records are valid, but a revoked device with storage access could read them. Pull therefore always comes before push.

For a device that was really compromised, offer a **new incarnation**: new `R`, new keys, current state published again, all devices paired again. Rotate without revocation at 2²⁰ objects or on request. Adding a device does not rotate.

### Recovery

1. Enter `R`, sign in to the provider, derive the aliases and read the whole inventory.
2. Verify genesis with the key from `R`, open the recovery key packages and follow the control chain.
3. Show the devices, the number of changes and the latest claimed time. Say that storage might be withholding newer data. The user compares with what they remember.
4. Publish a recover record that admits this device, revokes the ones the user selects and starts a new epoch.

`R` is shown once as grouped text with a checksum and as a QR code for printing. It is random, so no password hashing is involved. A user-chosen password is not offered as a substitute.

### What is lost when

| Lost | Consequence | Way back |
| --- | --- | --- |
| Phone, another device remains | Old content readable to a thief who gets in | Revoke, rotate, remove the grant |
| Phone, no other device, `R` exists | Unsynced edits and drafts are gone | Recovery on a new device |
| `R`, a device remains | No working recovery | New incarnation with a new `R`, soon. A device cannot replace `R` in place, otherwise a thief could |
| `R` became known to someone | Readable to them as soon as they reach the storage | New incarnation |
| All devices and `R` | The replica cannot be read by anyone, including us and Google | Only a folder copy or a backup |
| Google account | Sync stops, nothing leaks | Publish to another account or provider |

## 7. Tampering, replay, rollback and conflicts

| Attack or accident | What happens |
| --- | --- |
| Changed or swapped bytes, object under another name, vault or incarnation | Decryption fails. Quarantine, no checkpoint |
| Insider or revoked device forges for another device | Signature or cutoff fails |
| Same object delivered twice | Same ID and same bytes are one object. An applied change is not applied again |
| Different bytes under one ID | `COLLISION` as today. Stop |
| One device, one sequence number, two digests | Equivocation. Freeze that device and warn |
| Gap in a sequence, missing parent or blob | Incomplete. Wait, then warn. Never read as a deletion |
| Inventory older than the stored frontier | Rollback. Freeze publication and keep everything local |
| Storage shows two devices different histories | Undetectable while they are kept apart. Detected as soon as either sees one later object of the other. This is the *fork consistency* of [SUNDR](https://www.usenix.org/legacy/event/osdi04/tech/li_j.html). A manual comparison of an 80-bit code over control head and frontier detects it at once |
| Storage withholds the newest objects | Looks like silence. Show the last time each device was seen, as a hint and not as proof |
| Two devices publish at the same time | Both are kept. No shared head is overwritten. `Comparison.decide` gives `MERGE`. Neither time nor arrival chooses a winner |
| Timeout after an upload | The retained bytes are sent again. An envelope is never encrypted twice under one ID |
| The device's own state was rolled back (disk image, copied profile) | Before publishing it reads its own chain. Unknown newer objects of its own mean that it must join again as a new device |

**What the provider still learns:** the account, addresses and times, how many objects there are and roughly how large, which of them share an incarnation or an epoch, and the number of recipients at a rotation. Key packages have one size and name no recipient. Pairing is visible as a separate namespace. Delays, dummy objects and batching could hide more. They cost quota and battery and are not proposed.

## 8. Providers

The cryptographic core needs only what `SyncTransport` already promises: immutable objects, opaque IDs, exact read-back and complete inventory. Authentication failures are decided above it and need no new `SyncFailure`.

- **Drive.** `appDataFolder` is [deleted when the user removes the app from My Drive](https://developers.google.com/workspace/drive/api/guides/appdata), so it can never be the only copy of keys or notes.
- **Known interaction.** The current adapter answers `RESET` when a change belongs to an unknown namespace (`foreignChangeWithoutPriorMembershipRequiresInventory`). Pairing, a second vault or a new incarnation in one account therefore forces the others into a full inventory. This is safe but expensive. It needs a decision in the adapter before release, not in this scheme.
- **Limits of the experiment.** 512 objects and 32 MiB for a scan are soon reached with one object per change. A signed snapshot that replaces old history is needed later (question 4).
- **VPS.** The server may add order, quotas and real revocation of a device token. That improves availability only. Clients verify the same envelopes and trust nothing more. Server login must use a separate key, not the vault's signing key.
- **WebDAV and others** qualify through the transport contract alone. A move copies the exact envelopes and starts with a full inventory under a new binding.

## 9. Backup, ORIGINAL and FORK

`AXB1` stays unchanged. It is not encrypted, contains no keys and refuses unknown names.

| Case | Rule |
| --- | --- |
| **ORIGINAL** | Same vault UUID, therefore the same replica. Sync state of that UUID on the device is dropped, its old device identity is retired, and the device joins again by pairing or with `R`. It starts with `agreed = null` and a full reconciliation. A missing or older note is never a deletion |
| ORIGINAL is older than the replica | Equal notes agree, different ones become `MERGE`. The authenticated parents can show that the local text is an ancestor. Offer "take the newer versions" or "keep what I restored" for all notes at once, because the user may have restored on purpose |
| **FORK** | Another UUID, therefore a new genesis, new `R` and new keys. Note IDs stay equal, but the context differs, so no object passes from one to the other. Nothing is inherited, not even the pairing |
| UUID in genesis differs from the local vault | Refuse to connect. Offer a FORK |
| Backup exists, `R` and devices are gone | Restore, then make a new incarnation. The old replica stays unreadable |

`PURGED` removes a note from the vaults. Its old ciphertext stays in storage until a separate retention decision. Only a new incarnation and deletion of the old objects removes it there, as far as the provider really deletes.

Key changes, applying objects and checkpoints run through the single owner of [ADR 0007](adr/0007-vault-owner.md). Where the pending envelopes, frontier and quarantine are stored needs its own compatibility decision, as SYNC_DESIGN already says.

## 10. Risks and open questions

**Risks**

- The primitives and HPKE are standard. **Their composition here is ours**: envelope, control chain, pairing exchange and recovery rules. This is the main risk and the reason for an external review. Known patterns do not replace it.
- Two implementations can differ at the edges, for example in accepting unusual Ed25519 signatures or X25519 points.
- People lose `R`. The UI must check the copy at setup and remind later, without ever storing it.
- Freezing on doubt is safe and annoying. A thief with a grant can cause it on purpose.
- The app itself is trusted. A malicious update defeats all of this.

**Questions for the owner or the reviewers**

1. Who reviews the scheme, and is there a budget? Without a review this should not leave Proposed.
2. Is suite 1 acceptable for a first release, or should E2EE wait for X-Wing on both platforms? Suite 1 leaves recorded key packages open to a future quantum computer.
3. When will macOS have a Developer ID and a provisioning profile?
4. How is history compacted without losing rollback detection for devices that were offline for long?
5. Should device keys be P-256 in hardware instead (Secure Enclave, Keystore)? They could not be copied, but epoch keys would still be in memory, and key agreement needs API 31.
6. Is strict freezing on a control fork right, or may two simple admissions merge automatically?
7. How is a vault noticed that was rolled back outside the app, for example a folder with `.axonory` from Time Machine? Old text could look like a new edit and be pushed. Sync state probably has to remember the last seen registry.
8. Should keys be readable only while the device is unlocked? That is stricter and rules out background sync.
9. Does removing the grant for one phone also sign out the Mac? Google's behaviour with two clients in one project has to be tested.
10. Fixed binary fields or deterministic CBOR (RFC 8949) for bodies? COSE (RFC 9052) would replace the envelope, if maintained libraries for both platforms are found.

## 11. Tests

Synthetic vaults and keys only. **V** published vectors, **C** common tests on the JVM and Kotlin/Native with a test implementation, **X** both real implementations against each other, **P** on a device, **L** two clients with test accounts, only after approval.

| # | Scenario | Expected | Where |
| --- | --- | --- | --- |
| 1 | [CFRG HPKE vectors](https://github.com/cfrg/draft-irtf-cfrg-hpke/blob/master/test-vectors.json) for suite 1 (`0x0020`, `0x0001`, `0x0002`). Their messages use associated data, so CryptoKit runs them in full. Tink opens and seals messages of an independent third implementation with empty associated data | Equal, both directions | V |
| 2 | [Wycheproof](https://github.com/C2SP/wycheproof) for AES-GCM, Ed25519, X25519, HKDF-SHA256 | Same verdict on both platforms. Any difference blocks the suite | V, X |
| 3 | Fixed envelopes of every kind written by Android and opened by macOS, and back. The files are stored in `fixtures` | Same bytes and digests | X |
| 4 | Empty note, BOM, CRLF, broken YAML, NFC and NFD paths, 4 MiB file | Exact bytes return, under 5 MiB sealed | C, X |
| 5 | One changed bit at every position, a cut at every length | Always refused, checkpoint unmoved | C, X |
| 6 | Object moved to another ID, vault, incarnation, epoch or form | Refused | C |
| 7 | Valid encryption with a wrong, unknown or later device signature. Nonzero padding, wrong lengths, unknown suite | Refused before parsing | C |
| 8 | Replay, duplicates, permuted and repeated pages, child before parent, missing blob | One application or waiting. No loss | C |
| 9 | Older inventory, a missing tail, a fork between two devices, equivocation | As in section 7, including the case that cannot be detected | C |
| 10 | Concurrent edits, edit against trash and purge, lost reply, stop before and after every step | Both sides kept, same envelope sent again | C |
| 11 | Two control records at once, revoke against revoke, late record of a revoked device, recover over both | Freeze, quarantine, recovery wins | C |
| 12 | Rotation with one device offline for several epochs | It catches up. The revoked device opens nothing new | C, X |
| 13 | A substituted epoch key or commitment | Refused | C |
| 14 | Pairing both ways, Android and macOS in all four combinations. Expired and reused code, second request, other keys, other genesis, transport swaps messages | Only the confirmed device joins. All others abort | C, X, P |
| 15 | Recovery from `R` alone, one wrong letter, stale inventory, thief has revoked the owner | Works, checksum refuses, warning shown, owner regains control | C, X |
| 16 | ORIGINAL older and newer than the replica, FORK beside it, wrong UUID, restore on the device that still has sync state | Section 9. No deletion, no reused identity | C, P |
| 17 | Android: reinstall, device transfer, changed lock screen and fingerprint, SDK 26 and 37, with and without StrongBox | Keys do not leave. Loss leads to pairing, not to a crash | P |
| 18 | macOS: signed build, ad-hoc build, restored user on another Mac, locked keychain | Second case refuses sync. Keys do not migrate | P |
| 19 | Search for markers of synthetic notes, paths and keys in requests, names, logs, crash reports, preferences and `AXB1` | Not found | C, P |
| 20 | The same objects copied from a Drive double to an ordered server double and back | Same state, separate checkpoints | C |
| 21 | Fuzzing of envelope and body readers, large counts and lengths | Bounded memory and time | C |
| 22 | Second account, removed grant, deleted app data, two vaults in one account | Freeze with a clear reason, local work goes on | L |

**Order of work:** independent review of this text, then a throwaway spike for tests 1 to 3, then the ADR, then the port and envelope with tests 4 to 13. Pairing, recovery and UI follow. No real vault before every gate in SYNC_DESIGN is passed.

## 12. Evidence and what was not checked

- Read in this repository at `b5d1018`: SYNC_DESIGN, ADR 0005 to 0007, `SyncTransport`, `Reconciliation`, the Drive adapter and its tests.
- Read directly: the source of the HPKE specification and of the MLS architecture, the Matrix, age and Syncthing specifications, READMEs, changelogs and code of the libraries, and the Android and Apple reference pages linked above.
- Tried outside the repository with synthetic data: `tink-android` 1.24.0 on a desktop JVM and the HPKE of Python's `cryptography` 51.0.1 opened each other's suite 1 messages with context in `info`. A changed `info` was refused.
- **Not tried:** CryptoKit, any Android device, Keystore, Keychain, X-Wing, Drive. CryptoKit's ability to combine X25519 with AES-256-GCM was read in the API of [Swift Crypto](https://github.com/apple/swift-crypto), which mirrors it.
- **Not read in full:** the sites of the RFC Editor, NIST, USENIX, PoPETs, ePrint, Keybase and Google Developers were not reachable from the environment in which this was written. Statements about SP 800-38D, SUNDR, Padmé, the 2024 study, Tink's API levels, `appDataFolder`, CPace's status and Keybase's book rest on search excerpts. The reviewer should check them against the originals.
