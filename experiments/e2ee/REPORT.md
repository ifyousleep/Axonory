# Report — one candidate for end-to-end encryption

> **Status (2027-01-01):** historical. [ADR 0009](../../docs/adr/0009-simplified-sync-encryption.md) supersedes the device-revocation scheme of this experiment for the MVP. The text below is kept for reference and is not rewritten.

2026-12-30, second round, against `main` at `4602113`. The [proposal](../../docs/SYNC_E2EE_PROPOSAL.md) stays **Proposed** and its text is unchanged. This report decides nothing. The comparison of libraries and suites is in the [first round](https://github.com/ifyousleep/Axonory/blob/f463b03/experiments/e2ee/REPORT.md).

> **Later evidence:** [APPLE_SILICON.md](APPLE_SILICON.md) records the real CryptoKit/Tink interoperability and temporary file-keychain checks on 2026-12-31. The signed Data Protection Keychain path remains unverified. See the [proposal status update](../../docs/SYNC_E2EE_PROPOSAL.md) for the product choice about revocation and the separate Mac key-storage investigation. This report's Linux-only measurements are historical; actual Android Keystore, Drive, production Mac key protection and independent cryptographic review remain release gates.

## 1. Result

- **HPKE, Ed25519 and HKDF-SHA256 are enough.** Tink and Swift Crypto have all three ready, read each other's data and pass the published vectors. No construction outside HPKE encrypts anything. Algorithms and bytes are fixed in [FORMAT.md](FORMAT.md).
- **The four defects of the first round are fixed in the model,** and so are three more that the owner reported (section 3). The tests try every way to hide objects in a small history, and what a removed device can do with its keys.
- **The fix has a price that the owner has to accept:** only the recovery secret on paper removes a device, and all other devices are paired again afterwards.
- **Not shown:** CryptoKit, Apple Silicon, any phone, Keystore, Keychain. Everything ran on Linux x86-64. Section 5 lists what is needed there. An independent cryptographic review is still required.

## 2. Compatibility

| | Tink on Android | CryptoKit on macOS |
| --- | --- | --- |
| HPKE `0x0020`, `0x0001`, `0x0002` | Yes, `info` only. The format needs no more | [`HPKE.Ciphersuite(kem:kdf:aead:)`](https://developer.apple.com/documentation/cryptokit/hpke/ciphersuite) is public, with [`Curve25519_HKDF_SHA256`](https://developer.apple.com/documentation/cryptokit/hpke/kem), [`HKDF_SHA256`](https://developer.apple.com/documentation/cryptokit/hpke/kdf) and [`AES_GCM_256`](https://developer.apple.com/documentation/cryptokit/hpke/aead). There is no ready constant for this combination |
| Available | API 24 by Tink's documentation, our minimum is 26 | HPKE types from macOS 14.0, our minimum. X25519 and Ed25519 from 10.15, HKDF from 11.0 |
| Ed25519 | Equal signature for equal input in both backends | [Randomized by design](https://developer.apple.com/documentation/cryptokit/curve25519/signing/privatekey/signature(for:)). So no digest covers a signature |
| Shipped | tink-android 1.24.0, Apache-2.0, about 200 KB compressed after R8 (estimate of the first round, which had AES-GCM too) | Nothing, part of the system |

The bridge uses only calls that these pages show. Swift Crypto copies the interface of CryptoKit and passes calls to it on a Mac. That is a good reason to expect the same result there, and no proof.

### Vectors

**S** is Swift Crypto 5.4.0 on BoringSSL. **T** is tink-android on a desktop JVM, once with its own Java code and the AES of the JDK and once with Conscrypt 2.10.0, from which it prefers to take X25519, Ed25519 and AES on Android.

| Source | Result, the same for S and both runs of T |
| --- | --- |
| CFRG HPKE, exactly this suite, base mode | 257 messages opened. This closes a gap of the first round: Tink's public call has no associated data, so its vectors run on the class behind that call |
| Wycheproof HPKE X25519, receiver, other KDF and AEAD | 74 as expected, 9 open ones answered alike |
| Wycheproof HPKE, 17 bad public keys for a sender | Refused |
| Wycheproof HPKE sequences | S 552 steps. T differs in 12, each after a refused message in the same context. The format has one message in a context |
| Wycheproof Ed25519, X25519, HKDF-SHA256 | 210, 518 and 83, no difference |

## 3. The defects

What changed is one rule and its consequences: **the storage has no order, so equal devices cannot remove each other.** Two removals that cross look the same from both sides. Only the recovery key can decide.

| Kind of record | Who | Contradictions |
| --- | --- | --- |
| Genesis, recover | Recovery key only. Starts an epoch with **one** device | Two that do not know each other stop everybody. A third use of the paper settles both, no new incarnation is needed |
| Admit | Any member, within the epoch | None. Members of an epoch are only added |
| Change | Any member | Numbers, digests, frontiers |

| Defect | Fix | Tests |
| --- | --- | --- |
| **1. A revoked thief locks out its revoker** | Devices have no record that removes. For every other device the recover record names the last statement that counts, and nothing beyond it can stop anybody. Records of the recovery key are signed on the outside, so junk is told apart from a true record without opening it | `aRemovedDeviceCannotStopItsRemover`: 14 attacks, among them forged removals, admitted friends, lies about the remover, junk. `anActiveThiefIsRemovedWithPaper` |
| **2. Recovery on an old state revives a revoked device** | A recover record has no list of devices to keep. The one that made it is alone, the others pair again | `noHiddenHistoryRevivesADevice`: all 256 ways to hide objects of a history with two removals. `aStaleDeviceRevivesNobodyEither` for a device that does not know of a removal |
| **3. A member frames another one** | The digest covers what the author signed, never ciphertext or signature. A copy that proves nothing accuses nobody | `aMemberCannotFrameAnother`, `encryptedAgainItIsTheSameStatement` |
| **4. "Parse only after the signature" was impossible** | Keys come only from records of the recovery key, which is known beforehand. For other objects the author has a fixed place. The parser takes a type that only the check of a signature can make | `aRecordIsRefusedBeforeItIsOpened`, and the compiler |
| **5. A removal counts as done although the storage hides it** (reported by the owner) | An own envelope is done only after it was read back *and* counts. Until then the state is `UNCONFIRMED`, the same bytes stay pending and nothing else is written. The same holds for changes and admissions, and no welcome is sent before | `aRemovalThatIsConfirmedButHiddenIsNotDone`, `nothingCountsBeforeItWasReadBack`, `everyStopWithAHiddenRecord` |
| **6. Two late statements with one number block everybody** (reported by the owner) | They are put aside. A contradiction stops others only if a present member signed it | `twinsOfARemovedDeviceStopNobody` |
| **7. A repeated recovery makes a second record** (reported by the owner). When the first one appears, both stop everybody | A begun record is taken up again with the same bytes. A new one is made only when the storage shows the begun one, and then names it. The first record of a vault had the same fault | `aRepeatedRecoveryIsTheSameOne`, `aRepeatedRecoveryThatWasOvertaken`, `aRepeatedCreationIsTheSameOne` |

The two missing rules of the first round are settled too:

- **The order of arrival no longer matters.** 40 random orders with a pull after each of 560 arrivals end in one result (`everyOrderEndsTheSame`).
- **Honest work that comes too late** is not applied and stays readable. The person writes it again from the device after pairing.

The code on paper is new. After each use of the recovery secret the person writes down 16 characters, the mark. Given at the next recovery, it shows that the storage hides this use (`theCodeOnThePaperShowsAHiddenRemoval`). It is optional, and without it nobody is revived either.

Two further errors of the model were found and fixed on the way: a device could forget its own last number in an incomplete view, and a recovery with a proven gap got stuck. Now the person sees the gap and has to accept it by name.

**How far the tests carry.** 69 tests passed, the scenarios in both distributions of the libraries over the devices, and the 20 tests closest to the libraries once more with Conscrypt. A removal was stopped at each of its 12 steps, also with a lost reply (13) and with a hidden record. 34,224 damaged envelopes were refused. 29 checks of the model were removed or changed one at a time, among them those for defects 5 to 7, and each time at least one test failed. This is evidence for the cases that were tried and no proof of the protocol.

## 4. What stays possible

Each is shown by a test that expects it, unless marked.

- **The storage can stay silent.** A member from which a removal is hidden goes on under the old key, and the removed device reads along. It ends when the member is paired again, or at the first object that crosses over. So the app has to tell the person to pair all devices at once after a removal, from the one that used the paper.
- **A cold recovery without the mark** accepts an old state. A removed device that works together with the storage can have written into it.
- **A member can do damage until it is removed:** write, delete notes, stop the others. What the remover has already seen of it counts. Old versions stay in the history. Restoring them is not modelled.
- **Whoever can delete in the storage can stop sync.** Devices that knew the objects notice. No cryptography prevents this.
- **A new device that is lost in the middle of a recovery** takes the begun record with it. A recovery from paper on yet another device is then a second record. If the first one still appears, sync stops until the paper is used once more. Nobody gains access, and nothing is lost (`twoRecoveriesAtOnce`).
- **Paper is needed more often,** and a device on which it is typed learns it. If that device is compromised, everything is lost and a new vault with a new secret is needed (not tested). Without the paper a device cannot be removed at all.
- **Content rests on X25519** and not only the handing over of keys. A future quantum computer could open stored objects. There is no forward secrecy: one current key opens the whole history.
- **AES-GCM does not commit to its key.** Keys come only from signed records with a commitment. A reviewer should confirm that this is enough.

## 5. Before the scheme can be approved

### Real Android devices

At least one with API 26 and one with the newest system, because Tink takes X25519 and Ed25519 from the system only where it has them.

| Check | Passed when |
| --- | --- |
| `VectorTest`, `EnvelopeTest` and `InteropTest` without the Swift side as an instrumented test, built with R8 as for release | The same results, all four fixtures and all 19 answers |
| Which provider was used (`AndroidOpenSSL` or Tink's own code) | Written down for each device |
| Files written on the phone, read on the Mac, and back | Exact bytes, also 4 MiB, BOM and CRLF |
| First sync of a real size of vault: time, memory, battery. One key agreement for each object | A limit that the owner sets before the measurement |
| Keystore: wrapping key without export, after restart, after a changed screen lock, after restoring a backup to another phone | Sync keys never leave the device, a restored copy has none and asks for pairing |
| Process killed at any step of a removal, admission and change, with the real database | As in `InterruptionTest` |

### Real Mac, Apple Silicon, macOS 14 and the newest

| Check | Passed when |
| --- | --- |
| `./run.sh` with Xcode's Swift. Lines must say `cryptokit` | All tests pass. Above all the custom suite, the 17 bad keys, keys from HKDF used as X25519 keys without change, 4 MiB in one message |
| The 29 open Ed25519 vectors | The same answers as Tink. A difference would let a member show two histories |
| `answers.json` and fixtures | Equal and readable |
| Keys in the data protection keychain from a **signed** build with the right entitlements, not synchronized | Readable after restart, absent on another Mac. An ad hoc build must refuse sync |
| The Swift adapter behind Kotlin/Native instead of a pipe | The same vectors through the real interface |

### Both, and people

- The real Drive adapter: read-back after an unclear reply, delayed listings, two devices at once. The rule for defect 5 depends on it. A slow listing must not look like an attack.
- The QR code, comparing 16 characters, typing the recovery secret and mark. Can people do it, and do they pair the others again?
- Independent cryptographic review of [FORMAT.md](FORMAT.md) and section 3, with these questions: HPKE to a key pair derived from a shared secret as object encryption, the outer signature over sealed bytes, the commitment, the fixed slot for one device, the 80-bit codes, small-order Ed25519 keys (both libraries accept them, which harms only their owner as far as we see).

### Decisions of the owner

1. Is it acceptable that removing a device needs the paper and that the others pair again?
2. Junk does not stop sync and is only shown. The proposal wanted to stop at each failed object. Is this change right?
3. Compaction of the history is still open. Until then everything is verified in full.
4. If all this passes, the proposal has to be rewritten: suite and quota (3), envelope and order of checks (4), keys, chain and trust (5), pairing and revocation. An ADR comes after the review.

**Not modelled:** attachments, merging of edits, paging and checkpoints of a feed, change of incarnation, printed form of the secret.
