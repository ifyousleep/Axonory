# ADR 0009 — Simplified sync encryption for the MVP

Proposed on 2027-01-01 against `main` at `c6038c8`. This record is not
accepted. Independent cryptographic review of this ADR and of the
object format is required before any real user data is synced, and
before any public release enables encryption. Implementation and
experiments on synthetic data and test accounts are allowed before
that review.

[ADR 0010](0010-mvp-sync-cryptographic-scheme.md) proposes one
recommended scheme for the open decisions below. That proposal is not
cryptographic approval. No real note is encrypted or synced before
independent review of ADR 0009, ADR 0010 and the object format.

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
Google Tink and Apple CryptoKit. Whether that primitive is used
directly, with per-object subkeys, or replaced, is an open decision
below: one long-lived AES-256-GCM key with random 96-bit nonces is not
acceptable without a recorded mitigation.

Associated data binds at least the format version, the object kind, the
vault ID and the incarnation. Envelope objects also bind the logical
publication ID and the parent references. Blob objects bind the blob
ID. Snapshot objects and wrapped-key objects have no parents and no
publication ID in the envelope sense; they bind their own object ID
instead. A wrapped-key object also binds the KDF identifier, the KDF
parameters and the salt. An object moved to another vault, another
incarnation, another kind, another ID, presented with different
parents, or opened with substituted KDF parameters or salt, must fail
to open.

Object kinds are `envelope`, `blob`, `snapshot` and `wrapped-key`.

The vault key is wrapped by a key derived from a user secret. Each
wrapped-key object is immutable and carries a generation number and a
unique object ID. Drive may hold more than one wrapped-key object for
an incarnation while a secret change is in flight.

How a device holds the unwrapped vault key is an open decision below.
The proposed macOS MVP default keeps the key in memory for the session
and asks for the secret again; it does not depend on a signed build.
Android Keystore holds keys, and exportable secret bytes live outside
it. The Android cache construction is also still open. The unwrapped
key never enters the vault, `SBV3`, `AXB1`, logs or crash reports.

### Changing the user secret

Changing the user secret does not rotate the vault key and does not
rewrite existing envelopes, blobs or snapshots. Because objects are
immutable, a rewrap publishes a **new** wrapped-key object with
generation `n+1` under the new secret. The previous wrapped-key object
stays in Drive until the new object is confirmed by exact read-back.
Only then is the old wrapped-key object deleted. A crash between those
steps leaves both objects; selection below still finds the current
generation.

**Changing the secret does not help after a secret leak.** Anyone who
learned the old secret can still unwrap a leftover old object, and
anyone who already unwrapped the vault key still holds that key.
Repair after a leak replaces both the vault key and the secret used
to unwrap it. Rotating only the vault key while keeping a leaked
secret is insufficient: the leaked secret still unwraps the new key.

### Selecting the current wrapped-key object

Generation numbers are visible without the secret, so a device can see
a newer wrap it cannot open. After a complete inventory of wrapped-key
objects for the binding and incarnation:

1. Ignore objects whose format version, kind, vault ID or incarnation
   is wrong, once an open is attempted.
2. Let `Gmax` be the highest generation present.
3. Derive wrapping keys with the KDF parameters and salt bound to each
   candidate, using the secret the user entered.
4. If the entered secret does not open every remaining object of
   generation `Gmax`, fail closed. A newer wrap that this secret
   cannot open means another secret change raced or storage is
   incomplete. Do not fall back to a lower generation.
5. If the objects of generation `Gmax` open to more than one vault
   key, freeze. Do not pick by name, size or time.
6. If they open to one vault key, that key is current. Duplicate
   copies of the same generation and the same vault key coalesce.
7. A lower generation that still opens is a leftover, not current.
   After `Gmax` is confirmed, leftovers are deleted.

A device that already holds the vault key still inventories wrapped-key
objects. If `Gmax` is higher than the generation it last confirmed, it
asks for the current secret or freezes. It does not keep writing under
a superseded wrap.

### Losing or retiring a device

The MVP cannot revoke one device. Revoking access for one Google Cloud
project affects all of its OAuth clients, including both the Android
and macOS clients
([OAuth 2.0 for Desktop Apps](https://developers.google.com/identity/protocols/oauth2/native-app)).
It is never per device. A device that already holds the vault key
still holds that key after any grant is removed.

The honest options are:

- If the device is still in hand, sign out of sync on that device and
  clear its local vault key.
- If the device is lost, stolen, or otherwise untrusted, rotate both
  the vault key and the secret used to unwrap or recover it
  (passphrase or recovery key): a new incarnation, a new vault key, a
  new secret, and re-upload of the current state. Every remaining
  device then re-enters the new secret. Rotating only the vault key
  while keeping a leaked secret is insufficient.

Data already copied by a compromised device or an attacker cannot be
revoked. Rotation protects only objects written after it. Old
ciphertext in the previous incarnation stays readable to anyone who
still holds the old key, until the provider actually deletes those
objects.

The transport still treats content as opaque bytes. Encryption,
verification, binding of associated data and key wrapping sit above
[`DriveTransport`](../../core/drive), not inside it.

## Nonce and key-use limits

NIST [SP 800-38D](https://csrc.nist.gov/pubs/sp/800/38/d/final) limits
AES-GCM with random 96-bit IVs to 2^32 invocations of the authenticated
encryption function for one key. Several devices write offline with one
vault key and share no counter, so counting objects in Drive cannot
enforce a tighter bound. Using that construction unchanged on one
long-lived vault key is not acceptable.

Before review, the direction is one of the following. This ADR does
not choose among them:

- per-object subkeys, for example HKDF of the vault key with a random
  salt or with the object ID, then AES-256-GCM under the subkey;
- a different AEAD with a larger nonce or misuse resistance, such as
  XChaCha20-Poly1305 or AES-GCM-SIV;
- at minimum, a hard per-key object limit and rotation through a new
  incarnation when the limit is reached. Stage 5 compaction already
  starts a new incarnation and can carry that rotation.

The chosen construction, nonce rule and limit belong to the object
format the reviewer must see.

## Kept guarantees

| Guarantee | What the MVP still claims |
| --- | --- |
| Confidentiality against the storage provider and against stolen OAuth tokens | Drive, and anyone who obtains a grant without the user secret, sees ciphertext. This holds only if the user secret is strong enough that wrapping-key derivation resists offline search. |
| Detection of substitution, corruption and cross-vault moves | AEAD plus the associated data above refuses a changed object, a truncated object, and an object replayed under another vault, incarnation, kind, ID, parent set, or substituted KDF parameters or salt. |
| Plaintext never leaves the device | Markdown, YAML, paths and attachments are encrypted before upload. The apps keep working from local files. |
| Local-first is unchanged | Opening, editing and saving a vault still need no account and no network. |
| Sync is replication, never backup | Encrypted Drive objects can be thrown away. A Drive object cannot be restored without the user secret. The user can wipe `appDataFolder` with Drive's hidden-app-data deletion. A separate local backup remains required. Losing Drive data, or losing the secret and every cached key, is not recovered from sync. |

## Consciously dropped guarantees

Each row is a guarantee the earlier scheme aimed at. The MVP gives it
up on purpose. The last column names what would be required to restore
it later. Restoring any of these is a new decision, not a silent
upgrade of this ADR.

| Dropped guarantee | Why the MVP drops it | What would bring it back |
| --- | --- | --- |
| Protection against a compromised authorized device | Every authorized device holds the same vault key. A compromised device can read and write every object of the current incarnation. The earlier scheme limited a thief after revocation; even that scheme could not take back copies already downloaded. | Per-device keys, a membership protocol, and a review of that protocol. Until then the honest statement is: authorize only devices you trust with the whole vault. |
| Per-device revocation | Revoking access for one Google Cloud project affects all of its OAuth clients, including both the Android and macOS clients. It is never per device. A device that lost its grant still holds its vault key. The MVP can only clear the key on a device that is still in hand, or rotate the vault key and the wrapping secret for everyone. | Per-device Google grants, or a membership protocol that can exclude one device. Until then, a lost device is handled by a new incarnation. |
| Cryptographic revocation of a device without key rotation | Even a successful access cut would leave the held vault key able to open every object of the current incarnation. Excluding one device from future ciphertext needs a new key and a new wrapping secret. Data already copied cannot be revoked. | The earlier control chain, or another membership scheme that can exclude one device and rewrap a new epoch key to the remaining devices. |
| Per-device authorship and attribution | A shared vault key proves only that someone who held the key wrote the object. It does not name the device. | Per-device signing keys and a rule for which signatures count. |
| Freshness and rollback protection | Storage can withhold new objects or serve an old but still authentic state. Parent chains reveal gaps in a history the device already knows. They do not prove that the device sees the newest state, and they do not detect a whole-vault rollback on a fresh install. | Retained authenticated heads, a freshness protocol, or an independent channel. Even the earlier scheme could not stop withholding. |
| Metadata hiding | Object sizes, counts, timing, and the grouping implied by file names remain visible to the provider. | Padding, dummy traffic, and a naming scheme that does not group objects. The current `ax1.<vault>.<incarnation>.<id>` names already leak grouping. |
| Strength independent of the user secret | Anyone with Drive access can fetch a wrapped vault key and try secrets offline. A weak secret yields the vault key. Google account access alone must not be treated as recovery. | A high-entropy generated recovery key, a memory-hard KDF with reviewed parameters, rate limits that storage cannot bypass (it cannot), or a wrapping scheme that never puts a guessable secret in front of the vault key. |

## Open decisions

This ADR does not decide the following. They stay open until the owner
and the cryptographic review settle them. Implementation of Stage 2
must not invent answers in code.

[ADR 0010](0010-mvp-sync-cryptographic-scheme.md) proposes one
recommended resolution of each item: a generated 128-bit recovery key,
HKDF-SHA256, AES-256-GCM with per-object subkeys, an Android
Keystore-wrapped cache with a hardware-backing check, and a macOS
in-memory vault key. That proposal is not accepted and is not
cryptographic approval. The original questions remain listed here so
the review can see what was open.

1. **KDF choice and parameters.** PBKDF2-SHA256 is available natively
   on Android and macOS. Argon2id would need libsodium or another
   reviewed library on both platforms. Iteration counts, memory cost
   and salt handling are unset. Whatever is chosen is bound into the
   wrapped-key AAD.
2. **User passphrase, generated recovery key, or both.** A passphrase
   is easier to lose in the other direction: people choose weak ones.
   A generated key is stronger and easier to lose entirely. Offering
   both needs a wrapping story for each. **This decision is a gate
   for Stage 3.** A Drive snapshot cannot be restored without the
   secret, and `appDataFolder` can be wiped. Stage 3 must not ship
   until the owner decides how a person recovers the wrapping secret.
3. **Minimum secret strength policy.** The confidentiality claim in
   the kept-guarantees table is conditional on this policy. The policy
   is not written yet.
4. **AEAD construction and nonce rule.** Per-object subkeys, a
   different AEAD, or a per-key object limit with incarnation
   rotation, as listed above. Raw AES-256-GCM with random 96-bit
   nonces on one long-lived vault key is not an acceptable default.
5. **Android cache of the vault key.** Either import a non-exportable
   AES key into Android Keystore and perform every AEAD operation
   through Keystore, in which case Keystore generates IVs and Tink is
   not used directly for those operations; or store the vault key
   encrypted by a Keystore wrapping key in an app-private file, and
   use Tink or another reviewed library for object AEAD. Keystore
   does not hold the exportable vault key itself.
6. **macOS cache of the vault key.** Three options:
   - Data Protection Keychain, not synchronizable, `*ThisDeviceOnly`.
     That accessibility class applies only to the Data Protection
     Keychain, which needs a signed build with entitlements. The path
     is unverified ([APPLE_SILICON.md](../../experiments/e2ee/APPLE_SILICON.md)),
     and current release builds are ad-hoc signed. This option is
     allowed only after Developer ID signing and the required
     entitlements are verified.
   - File-based login Keychain, not synchronized.
   - No persistent cache: hold the vault key in memory for the
     session and re-enter the secret.

   **Proposed MVP default: the third option**, because it does not
   depend on signing. Choosing the first or second option is a later
   decision, after the signing gate for the Data Protection Keychain.

Associated-data encoding and the exact wrapped-key object layout are
also unspecified here. They belong to the object format that the
review must see. ADR 0010 sketches that encoding and layout as a
proposal for the same review.

## Hard gate

Independent cryptographic review of this ADR, of
[ADR 0010](0010-mvp-sync-cryptographic-scheme.md) and of the object
format is required before any real user data is synced, and before
any public release enables encryption. Until that review passes:

- implementation and experiments on synthetic data and test accounts
  are allowed;
- only test accounts and synthetic or otherwise disposable vaults are
  used for live Drive work;
- Stage 1 may exercise Drive with unencrypted test objects on test
  accounts only;
- Stage 2 may add the simplified encryption on synthetic data and
  test accounts only;
- real user notes are not encrypted or synced;
- a public release does not enable encryption, and does not ship or
  enable the unencrypted `ax1p.` test path or Stage 1 test-note
  controls.

A passed review of the earlier experiment does not satisfy this gate.
The constructions differ.

Stage 3 has a further gate: open decision 2, the recovery-key choice,
must be settled first. ADR 0010 proposes a generated recovery key.
Stage 3 must not ship on that proposal alone.

## Consequences

- [SYNC_DESIGN](../SYNC_DESIGN.md) re-plans the stages around this
  model. Stage 0 is this decision and the historical marking of the
  E2EE experiment. Later stages add a test-account Drive slice,
  simplified encryption, optional encrypted AXB1 copies on Drive,
  opt-in keep-both sync, compaction, and only then three-way merge.
- Pairing, per-device signatures, paper-only revocation and re-pairing
  of remaining devices are out of the MVP. A second device joins by
  obtaining the user secret and unwrapping the vault key, after its
  own Google authorization. Per-device revocation is also out of the
  MVP.
- Losing the user secret and every in-memory or stored copy of the
  vault key loses the encrypted replica. Local Markdown remains. An
  independent backup remains required.
- `AXB1` stays unencrypted on disk, as [ADR 0006](0006-vault-backup.md)
  already says. Stage 3 may upload an encrypted copy of a snapshot to
  Drive. That copy is not a backup: restore needs the secret, and
  Drive can delete hidden app data. Snapshots larger than the current
  5 MiB object limit need chunked or resumable transfer. Restore
  starts only after an integrity check of the whole snapshot, then
  the existing restore path.
- Writes of wrapped keys, publications and checkpoints still go
  through the single owner of [ADR 0007](0007-vault-owner.md).
- Stage 1 plaintext test objects use a distinct name prefix so they
  never mix with later encrypted `ax1.` objects.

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
- **Treat a Drive AXB1 object as the backup.** Rejected. Restore
  needs the secret, and the user can wipe `appDataFolder`.

## Status of this record

Proposed. Agreement of this ADR is a documentation decision. GitHub
issues for the stages are created only after that agreement.
Implementation is out of scope for the change that introduces this
record.
