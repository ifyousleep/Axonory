# ADR 0009 — Simplified sync encryption for the MVP

Proposed on 2027-01-01 against `main` at `c6038c8`. This record is not
accepted. It does not authorize implementation. Independent cryptographic
review of this ADR and of the object format is required before any real
user data is synced. Until that review passes, sync stays behind a
development flag on test accounts only.

This decision supersedes, for the MVP, the device-revocation scheme of
[SYNC_E2EE_PROPOSAL](../SYNC_E2EE_PROPOSAL.md) and of the isolated
[E2EE experiment](../../experiments/e2ee/REPORT.md). Those documents stay
in the tree as historical reference. They are not rewritten. The
[Drive transport](../SYNC_DESIGN.md) (`appDataFolder`, immutable objects,
pre-generated IDs, resumable bounded scanning, fail-closed) is unchanged.

## Context

Optional Google Drive sync is planned as replication of a local-first
vault. Markdown and YAML remain the source of truth. Sync is never a
backup.

The earlier proposal and experiment used per-device signing and
encryption keys, QR pairing, a signed control chain, and revocation that
needed a paper recovery secret and then re-pairing of every remaining
device. That scheme can offer device attribution and cryptographic
exclusion of one device. It is also a large protocol: two libraries,
pairing UX, recovery UX, control-chain forks, and a review of a
composition that is ours.

The owner judged that complexity too high for the MVP. This ADR records
a smaller model and names the guarantees that the smaller model gives
up. The simplification is a conscious renunciation. It is not an
accidental weakening of the earlier scheme.

## Decision

One vault has one random 256-bit vault key. Every sync object is
encrypted on the device with an AEAD. AES-256-GCM is available in both
Google Tink and Apple CryptoKit and is the intended primitive; the
reviewer still has to confirm the construction, nonce rule and limits.

Associated data binds at least the vault ID, the incarnation, the
logical publication ID and the parent references of that object. An
object moved to another vault, another incarnation, another publication
ID, or presented with different parents, must fail to open.

The vault key is wrapped by a key derived from a user secret. The
wrapped key is stored in Drive as a separate object. Each device caches
the unwrapped vault key only in Android Keystore or the macOS Keychain.
Those items are not synchronized to other devices. The unwrapped key
never enters the vault, `SBV3`, `AXB1`, logs or crash reports.

Changing the user secret rewraps the same vault key. It does not rotate
the vault key and does not rewrite existing objects.

Disconnecting a device revokes that device's Google access. It does not
cryptographically exclude the device. A copy of the vault key that the
device already cached remains usable for anyone who can still read that
cache.

Full revocation of a compromised or lost device is vault-key rotation:
a new incarnation, a new vault key, and re-upload of the current state
under the new key. Old ciphertext in the previous incarnation stays
readable to anyone who still holds the old key, until the provider
actually deletes those objects.

The transport still treats content as opaque bytes. Encryption,
verification, binding of associated data and key wrapping sit above
[`DriveTransport`](../../core/drive), not inside it.

## Kept guarantees

| Guarantee | What the MVP still claims |
| --- | --- |
| Confidentiality against the storage provider and against stolen OAuth tokens | Drive, and anyone who obtains a grant without the user secret, sees ciphertext. This holds only if the user secret is strong enough that wrapping-key derivation resists offline search. |
| Detection of substitution, corruption and cross-vault moves | AEAD plus the associated data above refuses a changed object, a truncated object, and an object replayed under another vault, incarnation, publication ID or parent set. |
| Plaintext never leaves the device | Markdown, YAML, paths and attachments are encrypted before upload. The apps keep working from local files. |
| Local-first is unchanged | Opening, editing and saving a vault still need no account and no network. |
| Sync is replication, never backup | Encrypted Drive objects can be thrown away. A separate backup remains required. Losing Drive data, or losing the secret and every cached key, is not recovered from sync. |

## Consciously dropped guarantees

Each row is a guarantee the earlier scheme aimed at. The MVP gives it
up on purpose. The last column names what would be required to restore
it later. Restoring any of these is a new decision, not a silent
upgrade of this ADR.

| Dropped guarantee | Why the MVP drops it | What would bring it back |
| --- | --- | --- |
| Protection against a compromised authorized device | Every authorized device holds the same vault key. A compromised device can read and write every object of the current incarnation. The earlier scheme limited a thief after revocation; even that scheme could not take back copies already downloaded. | Per-device keys, a membership protocol, and a review of that protocol. Until then the honest statement is: authorize only devices you trust with the whole vault. |
| Cryptographic revocation of a device without key rotation | Disconnecting a device only revokes Google access. The cached vault key still opens every object of the current incarnation. Rotation needs a new incarnation and a re-upload. | The earlier control chain, or another membership scheme that can exclude one device and rewrap a new epoch key to the remaining devices. |
| Per-device authorship and attribution | A shared vault key proves only that someone who held the key wrote the object. It does not name the device. | Per-device signing keys and a rule for which signatures count. |
| Freshness and rollback protection | Storage can withhold new objects or serve an old but still authentic state. Parent chains reveal gaps in a history the device already knows. They do not prove that the device sees the newest state, and they do not detect a whole-vault rollback on a fresh install. | Retained authenticated heads, a freshness protocol, or an independent channel. Even the earlier scheme could not stop withholding. |
| Metadata hiding | Object sizes, counts, timing, and the grouping implied by file names remain visible to the provider. | Padding, dummy traffic, and a naming scheme that does not group objects. The current `ax1.<vault>.<incarnation>.<id>` names already leak grouping. |
| Strength independent of the user secret | Anyone with Drive access can fetch the wrapped vault key and try secrets offline. A weak secret yields the vault key. Google account access alone must not be treated as recovery. | A high-entropy generated recovery key, a memory-hard KDF with reviewed parameters, rate limits that storage cannot bypass (it cannot), or a wrapping scheme that never puts a guessable secret in front of the vault key. |

## Open decisions

This ADR does not decide the following. They stay open until the owner
and the cryptographic review settle them. Implementation of Stage 2
must not invent answers in code.

1. **KDF choice and parameters.** PBKDF2-SHA256 is available natively
   on Android and macOS. Argon2id would need libsodium or another
   reviewed library on both platforms. Iteration counts, memory cost
   and salt handling are unset.
2. **User passphrase, generated recovery key, or both.** A passphrase
   is easier to lose in the other direction: people choose weak ones.
   A generated key is stronger and easier to lose entirely. Offering
   both needs a wrapping story for each.
3. **Minimum secret strength policy.** The confidentiality claim in
   the kept-guarantees table is conditional on this policy. The policy
   is not written yet.

Nonce construction, associated-data encoding, the exact wrapped-key
object, and the Keystore/Keychain access flags are also unspecified
here. They belong to the object format that the review must see.

## Hard gate

Independent cryptographic review of this ADR and of the object format
is required before any real user data is synced. Until that review
passes:

- sync stays behind a development flag;
- only test accounts and synthetic or otherwise disposable vaults are
  used;
- Stage 1 may exercise Drive with unencrypted test objects, still on
  test accounts and still behind the flag;
- Stage 2 may add the simplified encryption, still on test data only.

A passed review of the earlier experiment does not satisfy this gate.
The constructions differ.

## Consequences

- [SYNC_DESIGN](../SYNC_DESIGN.md) re-plans the stages around this
  model. Stage 0 is this decision and the historical marking of the
  E2EE experiment. Later stages add a test-account Drive slice,
  simplified encryption, encrypted AXB1 snapshots, opt-in keep-both
  sync, compaction, and only then three-way merge.
- Pairing, per-device signatures, paper-only revocation and re-pairing
  of remaining devices are out of the MVP. A second device joins by
  obtaining the user secret and unwrapping the vault key, after its
  own Google authorization.
- Losing the user secret and every device cache loses the encrypted
  replica. Local Markdown remains. An independent backup remains
  required.
- `AXB1` stays unencrypted on disk, as [ADR 0006](0006-vault-backup.md)
  already says. Stage 3 encrypts a snapshot for Drive with the same
  vault key; restore still goes through the existing restore path
  after decryption on the device.
- Writes of wrapped keys, publications and checkpoints still go
  through the single owner of [ADR 0007](0007-vault-owner.md).

## Alternatives

- **Keep the device-revocation scheme for the MVP.** Stronger
  attribution and exclusion, at the cost of pairing, recovery UX, a
  control chain, and a review of a larger composition. Rejected for
  the MVP by the owner. The historical documents remain if a later
  decision restores those guarantees.
- **Sync without encryption.** Rejected. Drive and a stolen grant
  would then see note contents. TLS and OAuth do not protect
  plaintext from storage.
- **Encrypt with a key that never leaves one device.** Other devices
  could not read the replica. Rejected for a multi-device vault.

## Status of this record

Proposed. Agreement of this ADR is a documentation decision. GitHub
issues for the stages are created only after that agreement.
Implementation is out of scope for the change that introduces this
record.
